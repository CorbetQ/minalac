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
    record Features(List<Feature> transport, List<Building> buildings, List<Water> water) {}
    private record Way(long id, List<Long> nodes, Map<String, String> tags) {}
    private record Member(long id, String role) {}
    private record Relation(long id, List<Member> members, Map<String, String> tags) {}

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
            return read(input, area);
        }
    }

    static Features read(InputStream input, Area area) throws IOException {
        var factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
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
                            nodes.put(id(reader, "id"), area.project(latitude, longitude));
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
                            if ("multipolygon".equals(tags.get("type")) && (isBuilding(tags) || isWater(tags))) {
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
        Set<Long> relationWays = new HashSet<>();
        for (Relation relation : relations) {
            var outer = rings(relation, ways, nodes, "outer");
            var inner = rings(relation, ways, nodes, "inner");
            for (List<Point> ring : outer) {
                List<List<Point>> holes = inner.stream()
                    .filter(hole -> Raster.inside(ring, hole.getFirst().x(), hole.getFirst().z())).toList();
                var feature = new Feature(-relation.id(), relation.tags(), ring);
                if (isBuilding(relation.tags())) {
                    buildings.add(new Building(feature, holes));
                } else {
                    water.add(new Water(feature, true, holes));
                }
            }
            if (!outer.isEmpty()) {
                relation.members().stream().map(Member::id).forEach(relationWays::add);
            }
        }

        List<Feature> transport = new ArrayList<>();
        for (Way way : ways.values()) {
            List<Point> line = resolve(way.nodes(), nodes);
            if (line.size() < 2) {
                continue;
            }
            Feature feature = new Feature(way.id(), way.tags(), line);
            boolean closed = closed(way.nodes()) && line.size() >= 4;
            if (closed && isBuilding(way.tags()) && !relationWays.contains(way.id())) {
                buildings.add(new Building(feature, List.of()));
            }
            if (!"yes".equals(feature.tag("area"))
                && (ROADS.contains(feature.tag("highway")) || RAIL.contains(feature.tag("railway")))) {
                transport.add(feature);
            }
            boolean waterPolygon = closed && isWater(way.tags());
            if (!relationWays.contains(way.id()) && (waterPolygon || Set.of("river", "stream", "canal").contains(feature.tag("waterway")))) {
                water.add(new Water(feature, waterPolygon, List.of()));
            }
        }
        return new Features(transport, buildings, water);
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

    private static boolean isBuilding(Map<String, String> tags) {
        return tags.containsKey("building") && !"no".equals(tags.get("building"));
    }

    private static List<List<Point>> rings(Relation relation, Map<Long, Way> ways, Map<Long, Point> nodes, String role) {
        List<List<Long>> fragments = new ArrayList<>();
        for (Member member : relation.members()) {
            Way way = ways.get(member.id());
            if (role.equals(member.role()) && way != null && way.nodes().size() >= 2) {
                fragments.add(way.nodes());
            }
        }
        List<List<Point>> rings = new ArrayList<>();
        while (!fragments.isEmpty()) {
            List<Long> chain = new ArrayList<>(fragments.removeLast());
            while (!closed(chain)) {
                long first = chain.getFirst();
                long last = chain.getLast();
                int index = 0;
                for (; index < fragments.size(); index++) {
                    List<Long> fragment = fragments.get(index);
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
                fragments.remove(index);
            }
            if (closed(chain)) {
                List<Point> ring = resolve(chain, nodes);
                if (ring.size() >= 4) {
                    rings.add(ring);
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
