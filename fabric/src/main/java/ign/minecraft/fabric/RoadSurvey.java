package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** BD TOPO supplies separate, directed 3-D centrelines for stacked carriageways. */
final class RoadSurvey {
    private static final double MAX_OFFSET = 7.0;
    private static final double MIN_ALIGNMENT = Math.cos(Math.toRadians(28));
    private static final Set<String> VEHICLE_ROADS = Set.of("Type autoroutier", "Bretelle", "Route à 1 chaussée",
        "Route à 2 chaussées", "Rond-point", "Quasi-autoroute");
    private record Edge(Point a, double za, double dx, double dz, double zb, double length) {
        double projection(Point p) {
            return Math.clamp(((p.x() - a.x()) * dx + (p.z() - a.z()) * dz) / (length * length), 0.0, 1.0);
        }

        double squaredOffset(Point p, double t) {
            double x = p.x() - a.x() - t * dx, z = p.z() - a.z() - t * dz;
            return x * x + z * z;
        }
    }

    private record Section(String id, int level, String number, int direction, double width, List<Edge> edges) {}
    private final List<Section> sections;
    private final double width;

    private RoadSurvey(List<Section> sections, double width) {
        this.sections = sections;
        this.width = width;
    }

    double width() {
        return width;
    }

    List<String> sourceIds() {
        return sections.stream().map(Section::id).distinct().toList();
    }

    double elevationAt(Point point) {
        double best = MAX_OFFSET * MAX_OFFSET;
        double height = Double.NaN;
        for (Section section : sections) {
            for (Edge edge : section.edges()) {
                double t = edge.projection(point);
                double squared = edge.squaredOffset(point, t);
                if (squared < best) {
                    best = squared;
                    height = lerp(t, edge.za(), edge.zb());
                }
            }
        }
        return height;
    }

    static List<Feature> fetch(Area area, List<Feature> transport) throws InterruptedException {
        if (!RegionalStyle.inFrenchCoverage(area.latitude(), area.longitude()) || transport.stream().noneMatch(RoadSurvey::eligible)) {
            return transport;
        }
        return download(area,transport,false);
    }

    static List<Feature> download(Area area, List<Feature> transport, boolean tramways) throws InterruptedException {
        String dataset = tramways ? "troncon_de_voie_ferree" : "troncon_de_route";
        int extent = area.radius() + 16;
        String bbox = String.format(Locale.ROOT, "%.7f,%.7f,%.7f,%.7f,CRS:84", area.lon(-extent), area.lat(extent),
            area.lon(extent), area.lat(-extent));
        URI uri = URI.create("https://data.geopf.fr/wfs?service=WFS&version=2.0.0&request=GetFeature"
            + "&typeNames=BDTOPO_V3:" + dataset + "&srsName=CRS:84&outputFormat=application/json"
            + "&count=2000&bbox=" + bbox);
        try {
            String json = new String(GeoHttp.get(uri, 12 * 1024 * 1024), StandardCharsets.UTF_8);
            return attach(area, transport, json, tramways);
        } catch (IOException | RuntimeException failure) {
            MinalacMod.LOGGER.warn("Couche IGN {} indisponible, utilisation des profils de repli", dataset, failure);
            return transport;
        }
    }

    static List<Feature> attach(Area area, List<Feature> transport, String json) throws IOException {
        return attach(area, transport, json, false);
    }

    static List<Feature> attach(Area area, List<Feature> transport, String json, boolean tramways) throws IOException {
        var collection = JsonParser.parseString(json).getAsJsonObject();
        var features = collection.getAsJsonArray("features");
        if (!"FeatureCollection".equals(value(collection, "type")) || features == null
            || collection.has("numberMatched") && collection.get("numberMatched").getAsJsonPrimitive().isNumber()
                && collection.get("numberMatched").getAsInt() > features.size()) {
            throw new IOException("Réponse routière IGN incomplète");
        }
        List<Section> sections = new ArrayList<>();
        for (var item : features) {
            var object = item.getAsJsonObject();
            var attributes = object.getAsJsonObject("properties");
            var geometry = object.getAsJsonObject("geometry");
            if (attributes == null || geometry == null || !(tramways ? value(attributes,"nature").equals("Tramway") : VEHICLE_ROADS.contains(value(attributes,"nature")))
                || !"En service".equals(value(attributes, "etat_de_l_objet"))) continue;
            String level = value(attributes, "position_par_rapport_au_sol");
            if (!level.matches("-?[0-9]+")) continue;
            List<Edge> edges = new ArrayList<>();
            JsonArray coords = geometry.getAsJsonArray("coordinates");
            switch (value(geometry, "type")) {
                case "LineString" -> edges(area, coords, edges);
                case "MultiLineString" -> coords.forEach(line -> edges(area, line.getAsJsonArray(), edges));
            }
            if (edges.isEmpty()) continue;
            int direction = switch (value(attributes, "sens_de_circulation")) {
                case "Sens direct" -> 1;
                case "Sens inverse" -> -1;
                default -> 0;
            };
            double width = attributes.has("largeur_de_chaussee") && !attributes.get("largeur_de_chaussee").isJsonNull()
                ? attributes.get("largeur_de_chaussee").getAsDouble() : Double.NaN;
            sections.add(new Section(value(attributes, "cleabs"), Integer.signum(Integer.parseInt(level)),
                normalize(value(attributes, "cpx_numero")), direction, width >= 2 && width <= 30 ? width : Double.NaN, edges));
        }
        return transport.stream().map(f -> (tramways ? RailSurvey.tram(f) : eligible(f)) ? match(f, sections, area.radius(), tramways) : f).toList();
    }

    private static boolean eligible(Feature f) {
        String road = f.tag("highway");
        return f.line().size() >= 2 && !road.isEmpty() && !TransportSurfaces.isPavedArea(f)
            && (f.tagged("bridge") || f.tagged("tunnel") || road.startsWith("motorway") || road.startsWith("trunk"));
    }

    private static Feature match(Feature way, List<Section> sections, int radius, boolean tramways) {
        int level = way.tagged("tunnel") ? -1 : way.tagged("bridge") ? 1 : Integer.signum(way.numeric("layer", 0, -9, 9));
        String number = tramways ? "" : normalize(way.tag("ref"));
        int flow = way.tag("oneway").equals("-1") ? -1 : way.tag("oneway").equals("yes") || way.tag("highway").equals("motorway") ? 1 : 0;
        var candidates = sections.stream().filter(s -> (s.level() == level || tramways && level > 0 && s.level() == 0)
            && (number.isEmpty() || s.number().isEmpty() || Arrays.stream(number.split(";")).anyMatch(s.number()::equals))).toList();
        if (candidates.isEmpty()) return way;
        Set<Section> matched = new LinkedHashSet<>();
        List<Double> widths = new ArrayList<>();
        int count = 0, observations = 0;
        for (var osm : Raster.segments(way.line(), radius + 8)) {
            double ux = (osm.b().x() - osm.a().x()) / osm.length();
            double uz = (osm.b().z() - osm.a().z()) / osm.length();
            int samples = Math.max(1, (int) Math.ceil((osm.clipEnd() - osm.clipStart()) * osm.length() / 4));
            for (int i = 0; i < samples; i++) {
                Point p = osm.at(lerp((i + 0.5) / samples, osm.clipStart(), osm.clipEnd()));
                count++;
                Section best = nearest(candidates, p, ux, uz, flow, level);
                if (best == null) continue;
                observations++;
                matched.add(best);
                if (Double.isFinite(best.width())) widths.add(best.width());
            }
        }
        if (observations == 0 || observations * 2 < count) return way;
        widths.sort(Double::compare);
        double width = widths.isEmpty() ? Double.NaN : widths.get(widths.size() / 2);
        return new Feature(way.id(), way.tags(), way.line(), way.holes(), new RoadSurvey(List.copyOf(matched), width));
    }

    private static Section nearest(List<Section> candidates, Point p, double ux, double uz, int flow, int level) {
        Section found = null;
        double best = MAX_OFFSET * MAX_OFFSET;
        for (Section section : candidates) {
            for (Edge edge : section.edges()) {
                double cos = (ux * edge.dx() + uz * edge.dz()) / edge.length();
                double alignment = flow != 0 && section.direction() != 0 ? cos * flow * section.direction() : Math.abs(cos);
                if (alignment < MIN_ALIGNMENT) continue;
                double d = edge.squaredOffset(p, edge.projection(p));
                if (d >= MAX_OFFSET * MAX_OFFSET) continue;
                // Prefer a separately surveyed track on the requested storey over a shared tram centreline.
                boolean exact = section.level() == level;
                if (found == null || exact && found.level() != level || (exact == (found.level() == level) && d < best)) {
                    best = d;
                    found = section;
                }
            }
        }
        return found;
    }

    private static void edges(Area area, JsonArray points, List<Edge> edges) {
        Point previous = null;
        double previousZ = Double.NaN;
        for (var vertex : points) {
            var xyz = vertex.getAsJsonArray();
            Point p = area.project(xyz.get(1).getAsDouble(), xyz.get(0).getAsDouble());
            double z = xyz.size() > 2 && !xyz.get(2).isJsonNull() ? xyz.get(2).getAsDouble() : Double.NaN;
            if (!(z > -999 && z < 9000)) z = Double.NaN;
            if (previous != null && previous.distance(p) > 0.001) {
                edges.add(new Edge(previous, previousZ, p.x()-previous.x(), p.z()-previous.z(), z, previous.distance(p)));
            }
            previous = p;
            previousZ = z;
        }
    }

    private static String value(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : "";
    }

    private static String normalize(String number) {
        return number.replace(" ", "").toUpperCase(Locale.ROOT);
    }
}
