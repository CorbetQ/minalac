package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

final class OpenStreetMap {
    record Features(List<Feature> transport, List<Building> buildings, List<Water> water, Landscape landscape) {}
    private record Way(long id, List<Long> nodes, Map<String, String> tags) {}
    private record Member(long id, String role) {}
    private record Relation(long id, List<Member> members, Map<String, String> tags) {}
    private record Ring(List<Point> points, Set<Long> ways) {}

    private static final Set<String> ROADS = Set.of("motorway", "trunk", "primary", "secondary", "tertiary",
        "motorway_link", "trunk_link", "primary_link", "secondary_link", "tertiary_link", "unclassified",
        "residential", "living_street", "service", "pedestrian", "track", "footway", "path", "steps",
        "cycleway", "bridleway", "road");
    private static final Set<String> RAIL = Set.of("rail", "light_rail", "tram", "subway", "narrow_gauge", "monorail");

    static Features download(Area area) throws IOException, InterruptedException {
        int extent = area.radius() + 12;
        String bbox = String.format(Locale.ROOT, "%.7f,%.7f,%.7f,%.7f",
            area.lon(-extent), area.lat(extent), area.lon(extent), area.lat(-extent));
        URI url = URI.create("https://api.openstreetmap.org/api/0.6/map?bbox=" + bbox);
        byte[] response;
        try {
            response = GeoHttp.get(url, 20 * 1024 * 1024);
        } catch (IOException failure) {
            throw new IOException("OpenStreetMap est indisponible ou la zone renvoie trop de données. Réessaie avec un rayon plus petit.", failure);
        }
        try (var input = new java.io.ByteArrayInputStream(response)) {
            List<Long> incompleteWater = new ArrayList<>();
            var features = read(input, area, incompleteWater);
            var water = WaterSurfaces.supplement(area, features.water());
            if (!incompleteWater.isEmpty() && water.stream().noneMatch(shape -> "IGN BD TOPO".equals(shape.feature().tag("source")))) {
                water = completeWaterRelations(area, water, incompleteWater);
            }
            return new Features(features.transport(), features.buildings(), water, features.landscape());
        }
    }

    private static List<Water> completeWaterRelations(Area area, List<Water> current, List<Long> relationIds)
        throws InterruptedException {
        var result = new ArrayList<>(current);
        // Keep the number of requests and the size of a single complete water body bounded.
        for (long id : relationIds.stream().limit(2).toList()) {
            try {
                byte[] xml = GeoHttp.get(URI.create("https://api.openstreetmap.org/api/0.6/relation/" + id + "/full"), 8 * 1024 * 1024);
                var complete = read(new java.io.ByteArrayInputStream(xml), area).water().stream()
                    .filter(shape -> shape.polygon() && shape.feature().id() == -id).toList();
                if (!complete.isEmpty()) {
                    result.removeIf(shape -> shape.feature().id() == -id);
                    result.addAll(complete);
                }
            } catch (IOException failure) {
                MinalacMod.LOGGER.debug("Relation hydrographique OSM {} inaccessible", id, failure);
            }
        }
        return result;
    }

    static Features read(InputStream input, Area area) throws IOException {
        return read(input, area, new ArrayList<>());
    }

    private static Features read(InputStream input, Area area, List<Long> incompleteWater) throws IOException {
        var factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        var landscape = new Landscape.Builder();
        List<Feature> transport = new ArrayList<>();
        Map<Long, Point> nodes = new HashMap<>();
        Map<Long, Way> ways = new LinkedHashMap<>();
        List<Relation> relations = new ArrayList<>();
        try {
            XMLStreamReader reader = factory.createXMLStreamReader(input);
            try {
                while (reader.hasNext()) {
                    if (reader.next() != XMLStreamConstants.START_ELEMENT) {
                        continue;
                    }
                    switch (reader.getLocalName()) {
                        case "node" -> {
                            double latitude = Double.parseDouble(attr(reader, "lat"));
                            double longitude = Double.parseDouble(attr(reader, "lon"));
                            long id = id(reader, "id");
                            Point point = area.project(latitude, longitude);
                            nodes.put(id, point);
                            var tags = readChildren(reader, "node", null, null);
                            landscape.node(id, point, tags);
                            if (transitNode(tags) || MetroStations.acceptsNode(tags)
                                    || Set.of("street_lamp", "crossing").contains(tags.getOrDefault("highway", ""))) {
                                transport.add(new Feature(id, tags, List.of(point)));
                            }
                        }
                        case "way" -> {
                            long id = id(reader, "id");
                            List<Long> refs = new ArrayList<>();
                            Map<String, String> tags = readChildren(reader, "way", refs, null);
                            ways.put(id, new Way(id, refs, tags));
                        }
                        case "relation" -> {
                            long id = id(reader, "id");
                            List<Member> members = new ArrayList<>();
                            Map<String, String> tags = readChildren(reader, "relation", null, members);
                            if ("multipolygon".equals(tags.get("type")) && (isBuilding(tags) || isWater(tags) || isTransportArea(tags) || Landscape.accepts(tags))) {
                                relations.add(new Relation(id, members, tags));
                            }
                        }
                    }
                }
            } finally {
                reader.close();
            }
        } catch (XMLStreamException | IllegalArgumentException e) {
            throw new IOException("Réponse OpenStreetMap illisible.", e);
        }

        List<Building> buildings = new ArrayList<>();
        List<Water> water = new ArrayList<>();
        Set<Long> buildingWays = new HashSet<>();
        Set<Long> buildingPartWays = new HashSet<>();
        Set<Long> waterWays = new HashSet<>();
        Set<Long> transportWays = new HashSet<>();
        Set<Long> landscapeWays = new HashSet<>();
        for (Relation relation : relations) {
            var outer = rings(relation, ways, nodes, "outer");
            var inner = rings(relation, ways, nodes, "inner");
            if (isWater(relation.tags()) && relation.members().stream().anyMatch(member -> !ways.containsKey(member.id()))) {
                incompleteWater.add(relation.id());
            }
            for (Ring ring : outer) {
                List<List<Point>> holes = inner.stream().map(Ring::points)
                    .filter(hole -> Raster.inside(ring.points(), hole.getFirst().x(), hole.getFirst().z())).toList();
                var feature = new Feature(-relation.id(), relation.tags(), ring.points(), holes);
                if (Landscape.accepts(relation.tags())) {
                    landscape.polygon(feature, holes);
                    landscapeWays.addAll(ring.ways());
                }
                if (isBuilding(relation.tags())) {
                    buildings.add(new Building(feature, holes));
                    if (feature.tagged("building:part")) {
                        buildingPartWays.addAll(ring.ways());
                    } else {
                        buildingWays.addAll(ring.ways());
                    }
                }
                if (isWater(relation.tags())) {
                    water.add(new Water(feature, true, holes));
                    waterWays.addAll(ring.ways());
                }
                if (isTransportArea(relation.tags())) {
                    transport.add(feature);
                    transportWays.addAll(ring.ways());
                }
            }
        }

        for (Way way : ways.values()) {
            List<Point> line = resolve(way.nodes(), nodes);
            if (line.size() < 2) {
                continue;
            }
            Feature feature = new Feature(way.id(), way.tags(), line);
            boolean closed = closed(way.nodes()) && line.size() >= 4;
            landscape.line(feature);
            if (closed && !landscapeWays.contains(way.id())) landscape.polygon(feature, List.of());
            boolean coveredBuilding = feature.tagged("building:part") ? buildingPartWays.contains(way.id()) : buildingWays.contains(way.id());
            if (closed && isBuilding(way.tags()) && !coveredBuilding) {
                buildings.add(new Building(feature, List.of()));
            }
            boolean transportLine = !"yes".equals(feature.tag("area"))
                && (ROADS.contains(feature.tag("highway")) || RAIL.contains(feature.tag("railway")));
            if (transportLine || RoadFurniture.accepts(feature) || MetroStations.acceptsWay(way.tags())
                || !transportWays.contains(way.id()) && (isPlatform(way.tags())
                || closed && isTransportArea(way.tags()))) {
                transport.add(feature);
            }
            boolean waterPolygon = closed && isWater(way.tags());
            if (!waterWays.contains(way.id()) && (waterPolygon || Set.of("river", "stream", "canal").contains(feature.tag("waterway")))) {
                water.add(new Water(feature, waterPolygon, List.of()));
            }
        }
        return new Features(transport, buildings, water, landscape.build());
    }

    private static Map<String, String> readChildren(XMLStreamReader reader, String element, List<Long> refs,
                                                    List<Member> members) throws XMLStreamException {
        Map<String, String> tags = new HashMap<>();
        while (reader.hasNext()) {
            int event = reader.next();
            if (event == XMLStreamConstants.END_ELEMENT && element.equals(reader.getLocalName())) {
                break;
            }
            if (event != XMLStreamConstants.START_ELEMENT) {
                continue;
            }
            if ("tag".equals(reader.getLocalName())) {
                tags.put(attr(reader, "k"), attr(reader, "v"));
            } else if (refs != null && "nd".equals(reader.getLocalName())) {
                refs.add(id(reader, "ref"));
            } else if (members != null && "member".equals(reader.getLocalName()) && "way".equals(attr(reader, "type"))) {
                String role = attr(reader, "role");
                members.add(new Member(id(reader, "ref"), role.isEmpty() ? "outer" : role));
            }
        }
        return Map.copyOf(tags);
    }

    private static boolean isWater(Map<String, String> tags) {
        return "water".equals(tags.get("natural")) || "riverbank".equals(tags.get("waterway")) || "reservoir".equals(tags.get("landuse"));
    }

    private static boolean isPlatform(Map<String, String> tags) {
        return "platform".equals(tags.get("railway")) || "platform".equals(tags.get("public_transport"));
    }

    private static boolean transitNode(Map<String, String> tags) {
        return tags.containsKey("entrance") || tags.containsKey("door") || "door".equals(tags.get("indoor"))
            || Set.of("platform", "station", "stop_position").contains(tags.getOrDefault("public_transport", ""))
            || Set.of("station", "halt", "tram_stop", "train_station_entrance").contains(tags.getOrDefault("railway", ""))
            || Set.of("bench", "shelter", "piano", "vending_machine", "clock").contains(tags.getOrDefault("amenity", ""))
            || "defibrillator".equals(tags.get("emergency"));
    }

    private static boolean isTransportArea(Map<String, String> tags) {
        return "bridge".equals(tags.get("man_made")) || tags.containsKey("area:highway") || isPlatform(tags)
            || "roof".equals(tags.get("building")) || "roof".equals(tags.get("building:part"))
            || Set.of("corridor", "room", "area").contains(tags.getOrDefault("indoor", ""))
            || "shelter".equals(tags.get("amenity"))
            || "yes".equals(tags.get("area")) && ROADS.contains(tags.getOrDefault("highway", ""));
    }

    private static boolean isBuilding(Map<String, String> tags) {
        return tags.containsKey("building") && !"no".equals(tags.get("building"))
            || tags.containsKey("building:part") && !"no".equals(tags.get("building:part"));
    }

    private static List<Ring> rings(Relation relation, Map<Long, Way> ways, Map<Long, Point> nodes, String role) {
        List<Way> fragments = new ArrayList<>();
        for (Member member : relation.members()) {
            Way way = ways.get(member.id());
            if (role.equals(member.role()) && way != null && way.nodes().size() >= 2) {
                fragments.add(way);
            }
        }
        List<Ring> rings = new ArrayList<>();
        while (!fragments.isEmpty()) {
            Way firstWay = fragments.removeLast();
            Set<Long> used = new HashSet<>();
            used.add(firstWay.id());
            List<Long> chain = new ArrayList<>(firstWay.nodes());
            while (!closed(chain)) {
                long first = chain.getFirst();
                long last = chain.getLast();
                int index = 0;
                for (; index < fragments.size(); index++) {
                    List<Long> fragment = fragments.get(index).nodes();
                    if (fragment.getFirst() == last || fragment.getLast() == last) {
                        if (fragment.getLast() == last) {
                            fragment = fragment.reversed();
                        }
                        chain.addAll(fragment.subList(1, fragment.size()));
                        break;
                    }
                    if (fragment.getFirst() == first || fragment.getLast() == first) {
                        if (fragment.getFirst() == first) {
                            fragment = fragment.reversed();
                        }
                        chain.addAll(0, fragment.subList(0, fragment.size() - 1));
                        break;
                    }
                }
                if (index == fragments.size()) {
                    break;
                }
                used.add(fragments.remove(index).id());
            }
            if (closed(chain)) {
                List<Point> ring = resolve(chain, nodes);
                if (ring.size() >= 4) {
                    rings.add(new Ring(ring, used));
                }
            }
        }
        return rings;
    }

    private static boolean closed(List<Long> refs) {
        return refs.size() >= 4 && refs.getFirst().equals(refs.getLast());
    }

    private static List<Point> resolve(List<Long> refs, Map<Long, Point> nodes) {
        List<Point> points = new ArrayList<>(refs.size());
        for (long ref : refs) {
            Point node = nodes.get(ref);
            if (node == null) {
                return List.of();
            }
            points.add(node);
        }
        return List.copyOf(points);
    }

    private static long id(XMLStreamReader reader, String name) {
        return Long.parseLong(attr(reader, name));
    }

    private static String attr(XMLStreamReader reader, String name) {
        String value = reader.getAttributeValue(null, name);
        return value == null ? "" : value;
    }

    private OpenStreetMap() {}
}
