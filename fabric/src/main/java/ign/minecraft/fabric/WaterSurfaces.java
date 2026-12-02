package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class WaterSurfaces {
    // Successful queries only. A 15-minute window keeps repeated previews off the public WFS.
    private record Entry(long time, List<Water> areas) {}
    private static final Map<Area, Entry> cache = new LinkedHashMap<>(16, .75f, true);
    private static final long TTL = 15 * 60 * 1_000_000_000L;

    static List<Water> supplement(Area area, List<Water> osm) throws InterruptedException {
        if (!RegionalStyle.inFrenchCoverage(area.latitude(), area.longitude())) {
            return osm;
        }
        try {
            var surveyed = download(area);
            if (surveyed.isEmpty()) {
                return osm;
            }
            var result = new ArrayList<>(surveyed);
            // BD TOPO supplies the shore and islands. OSM still supplies narrow streams
            // and closed ponds. Surveyed footprints take precedence during rasterisation.
            result.addAll(osm);
            return result;
        } catch (IOException e) {
            MinalacMod.LOGGER.warn("Surfaces hydrographiques IGN indisponibles, utilisation d’OpenStreetMap : {}", e.getMessage());
            return osm;
        }
    }

    private static List<Water> download(Area area) throws IOException, InterruptedException {
        synchronized (cache) {
            Entry old = cache.get(area);
            if (old != null && System.nanoTime() - old.time() < TTL) {
                return old.areas();
            }
        }
        int radius = area.radius() + 2;
        String bbox = String.format(Locale.ROOT, "%.7f,%.7f,%.7f,%.7f,CRS:84",
            area.lon(-radius), area.lat(radius), area.lon(radius), area.lat(-radius));
        var uri = URI.create("https://data.geopf.fr/wfs?service=WFS&version=2.0.0&request=GetFeature"
            + "&typeNames=BDTOPO_V3:surface_hydrographique&srsName=CRS:84&outputFormat=application/json"
            + "&count=1000&bbox=" + bbox);
        byte[] response = GeoHttp.get(uri, 12 * 1024 * 1024);
        var polygons = parse(new String(response, StandardCharsets.UTF_8), area);
        synchronized (cache) {
            cache.put(area, new Entry(System.nanoTime(), polygons));
            if (cache.size() > 12) {
                cache.remove(cache.keySet().iterator().next());
            }
        }
        return polygons;
    }

    static List<Water> parse(String json, Area area) throws IOException {
        var water = new ArrayList<Water>();
        try {
            JsonObject collection = JsonParser.parseString(json).getAsJsonObject();
            if (!"FeatureCollection".equals(collection.get("type").getAsString())) {
                throw new IOException("Réponse WFS inattendue");
            }
            var features = collection.getAsJsonArray("features");
            if (collection.has("numberMatched") && collection.get("numberMatched").getAsJsonPrimitive().isNumber()
                && collection.get("numberMatched").getAsInt() > features.size()) {
                throw new IOException("Réponse WFS partielle");
            }
            for (var entry : features) {
                var record = entry.getAsJsonObject();
                var attributes = record.getAsJsonObject("properties");
                // Underground aqueducts, seasonal dry beds and planned works do not represent visible water.
                if (attributes != null && ("-1".equals(value(attributes, "position_par_rapport_au_sol"))
                    || "En projet".equals(value(attributes, "etat_de_l_objet"))
                    || "Intermittent".equals(value(attributes, "persistance")))) {
                    continue;
                }
                var geometry = record.getAsJsonObject("geometry");
                var coords = geometry.getAsJsonArray("coordinates");
                long id = value(record, "id").hashCode();
                switch (value(geometry, "type")) {
                    case "Polygon" -> polygon(water, id, coords, area);
                    case "MultiPolygon" -> {
                        for (var poly : coords) {
                            polygon(water, id, poly.getAsJsonArray(), area);
                        }
                    }
                }
            }
        } catch (RuntimeException e) {
            throw new IOException("Réponse WFS illisible", e);
        }
        return List.copyOf(water);
    }

    private static void polygon(List<Water> water, long id, JsonArray polygon, Area area) {
        if (polygon.isEmpty()) return;
        List<List<Point>> rings = new ArrayList<>();
        for (var ring : polygon) {
            List<Point> points = new ArrayList<>();
            for (var vertex : ring.getAsJsonArray()) {
                var ordinates = vertex.getAsJsonArray();
                double longitude = ordinates.get(0).getAsDouble();
                double latitude = ordinates.get(1).getAsDouble();
                if (!Double.isFinite(latitude) || !Double.isFinite(longitude)) return;
                points.add(area.project(latitude, longitude));
            }
            if (points.size() < 4 || !points.getFirst().equals(points.getLast())) return;
            rings.add(List.copyOf(points));
        }
        var feature = new Feature(id, Map.of("natural", "water", "source", "IGN BD TOPO"), rings.getFirst());
        water.add(new Water(feature, true, List.copyOf(rings.subList(1, rings.size()))));
    }

    private static String value(JsonObject object, String key) {
        return object.has(key) && !object.get(key).isJsonNull() ? object.get(key).getAsString() : "";
    }

    private WaterSurfaces() {}
}
