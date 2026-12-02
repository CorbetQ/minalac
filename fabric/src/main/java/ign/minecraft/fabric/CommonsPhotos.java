package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Resolve only photos explicitly associated with the mapped object (OSM File tag or Wikidata P18). */
final class CommonsPhotos {
    private static final int MAX_OBJECTS = 6;
    record Observation(int rgb, String credit) {}

    static Map<Long, Observation> fetch(List<Building> buildings, List<Feature> transport, int radius)
            throws InterruptedException {
        var candidates = Stream.concat(buildings.stream().map(Building::feature),
                transport.stream().filter(f -> f.tagged("bridge")))
            .filter(f -> !fileTitle(f.tag("wikimedia_commons")).isEmpty() || f.tag("wikidata").matches("Q[1-9][0-9]{0,15}"))
            .filter(f -> {
                var bounds = Raster.bounds(f.line(), radius);
                return bounds.minX() <= bounds.maxX() && bounds.minZ() <= bounds.maxZ();
            })
            .sorted(Comparator.comparingInt(CommonsPhotos::priority).thenComparingLong(Feature::id)).toList();
        if (candidates.isEmpty()) return Map.of();
        var representatives = new LinkedHashMap<String, Feature>();
        for (Feature feature : candidates) {
            representatives.putIfAbsent(reference(feature), feature);
            if (representatives.size() == MAX_OBJECTS) break;
        }
        List<Feature> selected = List.copyOf(representatives.values());

        var files = new LinkedHashMap<Long, String>();
        for (Feature candidate : selected) {
            String title = fileTitle(candidate.tag("wikimedia_commons"));
            if (!title.isEmpty()) files.put(candidate.id(), title);
        }
        try {
            resolveWikidata(selected, files);
        } catch (IOException | RuntimeException e) {
            Imagery.LOG.warn("Métadonnées Wikidata indisponibles : {}", e.getMessage());
        }
        if (files.isEmpty()) return Map.of();

        var observations = new HashMap<Long, Observation>();
        try {
            String titles = files.values().stream().distinct().collect(Collectors.joining("|"));
            JsonObject query = json("https://commons.wikimedia.org/w/api.php?action=query&format=json&formatversion=2"
                + "&prop=imageinfo&iiprop=url%7Cextmetadata%7Cmime&iiurlwidth=330"
                + "&iiextmetadatafilter=Artist%7CLicenseShortName%7CImageDescription"
                + "&titles=" + encode(titles)).getAsJsonObject("query");
            for (var element : query.getAsJsonArray("pages")) {
                var page = element.getAsJsonObject();
                if (!page.has("imageinfo")) continue;
                String title = page.get("title").getAsString();
                try {
                    var observation = image(title, page.getAsJsonArray("imageinfo").get(0).getAsJsonObject());
                    if (observation != null) {
                        files.forEach((id, requested) -> {
                            if (title.equalsIgnoreCase(requested)) observations.put(id, observation);
                        });
                    }
                } catch (IOException | RuntimeException e) {
                    Imagery.LOG.debug("Photographie Commons inutilisable : {}", title, e);
                }
            }
        } catch (IOException | RuntimeException e) {
            Imagery.LOG.warn("Métadonnées Wikimedia Commons indisponibles : {}", e.getMessage());
        }
        for (Feature candidate : candidates) {
            Feature representative = representatives.get(reference(candidate));
            if (representative != null && observations.containsKey(representative.id())) {
                observations.put(candidate.id(), observations.get(representative.id()));
            }
        }
        return observations;
    }

    private static String reference(Feature feature) {
        String file = fileTitle(feature.tag("wikimedia_commons"));
        return file.isEmpty() ? feature.tag("wikidata") : file;
    }

    private static int priority(Feature feature) {
        if (feature.tag("building").equals("cathedral")) return 0;
        if (feature.tagged("bridge")) return 1;
        if (feature.tagged("heritage")) return 2;
        return feature.tagged("historic") ? 3 : 4;
    }

    private static void resolveWikidata(List<Feature> candidates, Map<Long, String> files) throws IOException, InterruptedException {
        String ids = candidates.stream().filter(f -> !files.containsKey(f.id())).map(f -> f.tag("wikidata"))
            .distinct().collect(Collectors.joining("|"));
        if (ids.isEmpty()) return;
        var entities = json("https://www.wikidata.org/w/api.php?action=wbgetentities&format=json&props=claims&ids="
            + encode(ids)).getAsJsonObject("entities");
        for (Feature feature : candidates) {
            if (files.containsKey(feature.id()) || !entities.has(feature.tag("wikidata"))) continue;
            JsonObject claims = entities.getAsJsonObject(feature.tag("wikidata")).getAsJsonObject("claims");
            if (claims == null || !claims.has("P18")) continue;
            for (JsonElement claim : claims.getAsJsonArray("P18")) {
                var property = claim.getAsJsonObject();
                if ("deprecated".equals(string(property, "rank"))) continue;
                var value = property.getAsJsonObject("mainsnak").getAsJsonObject("datavalue");
                if (value == null) continue;
                String file = fileTitle("File:" + string(value, "value"));
                if (!file.isEmpty() && !excluded(file)) {
                    files.put(feature.id(), file);
                    break;
                }
            }
        }
    }

    private static Observation image(String file, JsonObject info) throws IOException, InterruptedException {
        if (!"image/jpeg".equals(string(info, "mime")) || excluded(file)) return null;
        var metadata = info.getAsJsonObject("extmetadata");
        if (metadata == null || excluded(field(metadata, "ImageDescription"))) return null;
        String artist = field(metadata, "Artist");
        String licence = field(metadata, "LicenseShortName");
        if (artist.isEmpty() || licence.isEmpty()) return null;

        var uri = URI.create(string(info, "thumburl"));
        if (!"https".equals(uri.getScheme()) || uri.getRawUserInfo() != null || uri.getPort() != -1
            || !("upload.wikimedia.org".equals(uri.getHost()) || "thumb.wikimedia.org".equals(uri.getHost()))) return null;
        var photo = Imagery.decode(GeoHttp.get(uri, 1024 * 1024), 2_000_000);
        int rgb = masonryColour(photo);
        if (rgb < 0) return null;
        String credit = file + " — " + artist + " (" + licence + ") https://commons.wikimedia.org/wiki/"
            + encode(file.replace(' ', '_'));
        return new Observation(rgb, credit);
    }

    // Sample the central subject. Reject sky, foliage, highlights and strong shadows. The colour is
    // a facade/structure palette hint, not a reconstruction of windows, ornaments or geometry.
    static int masonryColour(BufferedImage photo) {
        var samples = new Imagery.Colours();
        int inspected = 0;
        for (int y = photo.getHeight() / 4; y < photo.getHeight() * 3 / 4; y += 2) {
            for (int x = photo.getWidth() / 4; x < photo.getWidth() * 3 / 4; x += 2) {
                int rgb = photo.getRGB(x, y) & 0xFFFFFF;
                int red = rgb >>> 16;
                int green = rgb >>> 8 & 255;
                int blue = rgb & 255;
                inspected++;
                if (red < 45 || red > 246 || blue > red * 1.08 || green > red * 1.08
                    || Math.max(green, blue) < red * 0.30) continue;
                samples.add(rgb);
            }
        }
        return samples.dominant(Math.max(8, inspected / 7));
    }

    private static boolean excluded(String text) {
        String normalized = text.toLowerCase(Locale.ROOT);
        return Stream.of("interior", "intérieur", "interieur", "stained glass", "vitrail", "vitraux", "aerial",
            "aérienne", "vue du ciel", "night view", "de nuit", "engraving", "gravure", "drawing", "dessin")
            .anyMatch(normalized::contains);
    }

    private static String fileTitle(String tag) {
        if (!tag.regionMatches(true, 0, "File:", 0, 5) || tag.length() < 7 || tag.length() > 250
            || tag.codePoints().anyMatch(c -> c < 32 || "[]{}#|".indexOf(c) >= 0)) return "";
        return "File:" + tag.substring(5).replace('_', ' ').strip();
    }

    private static String field(JsonObject metadata, String key) {
        if (!metadata.has(key)) return "";
        String value = string(metadata.getAsJsonObject(key), "value").replaceAll("<[^>]+>", "")
            .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
            .replaceAll("[\\p{Cntrl}\\s]+", " ").strip();
        return value.substring(0, Math.min(350, value.length()));
    }

    private static JsonObject json(String url) throws IOException, InterruptedException {
        var data = GeoHttp.get(URI.create(url), 4 * 1024 * 1024);
        return JsonParser.parseString(new String(data, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static String string(JsonObject object, String key) {
        return object.has(key) && object.get(key).isJsonPrimitive() ? object.get(key).getAsString() : "";
    }

    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private CommonsPhotos() {}
}
