package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RailBlock;
import net.minecraft.world.level.block.PoweredRailBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.WallSide;

final class Transport {
    private static final Set<String> PATHS = Set.of("track", "footway", "path", "steps", "bridleway", "cycleway", "pedestrian");
    private static final Set<String> PAVED = Set.of("asphalt", "concrete", "paved");
    private static final Set<String> URBAN = Set.of("residential", "living_street", "tertiary", "unclassified");
    private static final int EMPTY = Integer.MIN_VALUE;

    private record Road(Block surface, double halfWidth, boolean leftWalk, boolean rightWalk,
                        boolean marks, boolean motorway, int priority, int lanes) {
        boolean divider(double distance) {
            double travel = Math.min(halfWidth * 2, lanes * 3.5);
            for (int lane = 1; lane < lanes; lane++) {
                double offset = travel * Math.abs(2 * lane - lanes) / (2 * lanes);
                double delta = distance - offset;
                if (delta > -0.5 && delta <= 0.5) return true;
            }
            return false;
        }
    }
    private record Route(Feature feature, int level, boolean viaduct, boolean rail, Road road, double length,
                         int startY, int endY, BridgeProfile profile, Feature outline, Block masonry) {}
    private record Cell(Route route, int y, double distance, double progress, boolean walk, boolean edge,
                        boolean portal, double angle) {}
    private record Step(int x, int z, double progress) {}
    private record RailSpan(Route route, List<Step> path) {}
    private record RailLayout(RailSpan span, int[] heights) {}

    private final GenerationPlan plan;
    private final List<Feature> features;
    private final SurfacePlatforms passengerPlatforms;
    private final Map<Integer, Cell[]> layers = new java.util.TreeMap<>();
    private record GeoEnd(Point point, String mode, int x, int z) {}
    private record TrackCell(int x, int z, boolean tram, int layer) {}
    private final List<Point> tramStops;
    private final int[] lowestRail;
    private final Map<TrackCell,Integer> railBeds = new HashMap<>();
    private final RailNetwork network = new RailNetwork();
    private final List<RailSpan> railSpans = new ArrayList<>();
    private final boolean[] railCorridor;
    private final boolean[] crossings;
    private final boolean[] junctions;
    private final boolean[] fittings;
    private final TransportSurfaces surfaces;
    private final TunnelProfiles tunnels;
    private final List<Feature> streetFurniture = new ArrayList<>();

    private Transport(GenerationPlan plan, List<Feature> features) {
        this.plan = plan;
        this.features = features;
        tramStops = features.stream().filter(f -> f.line().size() == 1 && (f.tag("railway").equals("tram_stop")
            || f.tag("tram").equals("yes") && f.tag("public_transport").equals("stop_position"))).map(f -> f.line().getFirst()).toList();
        lowestRail = new int[plan.ground.length];
        java.util.Arrays.fill(lowestRail, Integer.MAX_VALUE);
        passengerPlatforms = new SurfacePlatforms(plan, features);
        railCorridor = new boolean[plan.ground.length];
        crossings = new boolean[plan.ground.length];
        junctions = new boolean[plan.ground.length];
        fittings = new boolean[plan.ground.length];
        surfaces = new TransportSurfaces(plan, features);
        tunnels = new TunnelProfiles(plan, features);
    }

    static Transport prepare(GenerationPlan plan, List<Feature> features) {
        var transport = new Transport(plan, features);
        for (Feature feature : features.stream().sorted(Comparator.comparingLong(Feature::id)).toList()) {
            if (RoadFurniture.accepts(feature) || plan.metro.owns(feature)) continue;
            if (feature.line().size() == 1) {
                transport.streetFurniture.add(feature);
                continue;
            }
            if (feature.line().isEmpty() || SurfacePlatforms.metadata(feature) || TransportSurfaces.isBridgeOutline(feature)
                || TransportSurfaces.isPlatform(feature) || TransportSurfaces.isPavedArea(feature)) continue;
            int layer = feature.numeric("layer", 0, -3, 3);
            boolean rail = feature.tagged("railway");
            boolean bridge = feature.tagged("bridge");
            boolean subway = feature.tag("railway").equals("subway");
            boolean tunnel = subway ? MetroStations.buriedRail(feature) : !feature.tag("tunnel").equals("culvert")
                && (feature.tagged("tunnel") || feature.tag("location").equals("underground"));
            if (tunnel) {
                layer = Math.min(-1, layer);
            } else if (bridge) {
                layer = Math.max(1, layer);
            } else if (subway && layer < 0) {
                // A cutting is open to the sky even when it passes below the street network.
                layer = 0;
            }
            boolean viaduct = feature.tag("bridge").equals("viaduct") || layer > 1;
            var line = feature.line();
            Point start = line.getFirst();
            Point end = line.getLast();
            int startY = plan.groundAt(start.x(), start.z());
            int endY = plan.groundAt(end.x(), end.z());
            double length = Raster.length(line);
            if (length <= 0) continue;
            BridgeProfile profile = layer > 0 ? BridgeProfile.sample(plan, feature, layer, viaduct) : null;
            Feature outline = layer > 0 && !rail ? transport.surfaces.deckFor(feature, layer) : null;
            var route = new Route(feature, layer, viaduct, rail, rail ? null : transport.road(feature), length,
                startY, endY, profile, outline, layer > 0 ? transport.masonry(feature, outline) : Blocks.STONE_BRICKS);
            if (rail) {
                transport.layers.computeIfAbsent(layer, key -> new Cell[plan.ground.length]);
                if (ParallelTracks.representedByOneWay(feature,features,plan.radius)) {
                    transport.prepareRail(route,ParallelTracks.offset(line,-2));
                    transport.prepareRail(route,ParallelTracks.offset(line,2));
                } else transport.prepareRail(route,line);
            } else {
                transport.prepareRoad(route);
            }
        }
        transport.surfaces.prepareGround(transport.railCorridor);
        transport.passengerPlatforms.reserveRoofs(transport.surfaces);
        transport.closeTwinBores();
        transport.markCrossings();
        return transport;
    }

    List<Feature> features() { return features; }

    boolean hasPlatformRoof(Feature f) { return passengerPlatforms.hasShelter(f); }

    void renderPlatforms() { passengerPlatforms.render(this, surfaces); }

    void connectStationDoors() { passengerPlatforms.connectStationDoors(this); }

    int railBed(int x, int z, boolean tram, int layer) {
        return railBeds.getOrDefault(new TrackCell(x, z, tram, layer), EMPTY);
    }

    private static boolean tram(Route route) {
        String mode = route.feature().tag("railway");
        return mode.equals("tram") || mode.equals("light_rail");
    }

    boolean atSurface(int index) {
        return plan.roadDeck[index] != EMPTY || railCorridor[index];
    }

    boolean reservedForTrees(int index) {
        return atSurface(index) || surfaces.reserved(index) || fittings[index];
    }

    private Block masonry(Feature feature, Feature outline) {
        String material = feature.tag("bridge:material");
        if (material.isEmpty() && outline != null) material = outline.tag("material");
        if (material.equals("brick")) return Blocks.BRICKS;
        if (material.equals("wood")) return Blocks.STRIPPED_OAK_WOOD;
        if (material.equals("concrete")) return Blocks.POLISHED_ANDESITE;
        if (material.equals("steel") || material.equals("metal")) {
            return feature.tag("bridge:colour").equals("blue") ? Blocks.BLUE_CONCRETE : Blocks.GRAY_CONCRETE;
        }
        int rgb = plan.imagery.facadeRgb(feature);
        if (rgb < 0 && outline != null) rgb = plan.imagery.facadeRgb(outline);
        if (rgb < 0) return Blocks.STONE_BRICKS;
        int red = rgb >> 16;
        int green = (rgb >> 8) & 255;
        int blue = rgb & 255;
        if (red > green * 1.22 && green > blue * 1.10) return Blocks.BRICKS;
        if (red > blue * 1.18 && green > blue * 1.08 && red > 120) return Blocks.CUT_SANDSTONE;
        return red + green + blue < 245 ? Blocks.POLISHED_TUFF : Blocks.STONE_BRICKS;
    }

    private Road road(Feature feature) {
        String highway = feature.tag("highway");
        String surface = feature.tag("surface");
        boolean motorway = highway.startsWith("motorway") || highway.startsWith("trunk");
        boolean path = PATHS.contains(highway) || feature.tag("footway").equals("crossing");
        int fallback = switch (highway) {
            case "motorway", "trunk" -> 11;
            case "primary", "secondary" -> 9;
            case "tertiary" -> 7;
            case "residential", "living_street", "unclassified" -> 6;
            case "cycleway", "pedestrian" -> 3;
            case "track" -> 4;
            case "footway", "path", "steps", "bridleway" -> 2;
            default -> 4;
        };
        int lanes = feature.numeric("lanes", 0, 0, 8);
        double surveyWidth = feature.roadSurvey() == null ? Double.NaN : feature.roadSurvey().width();
        double width = Double.isFinite(surveyWidth) && surveyWidth >= 1 && surveyWidth <= 30 ? surveyWidth
            : feature.numeric("width", lanes == 0 ? fallback : Math.min(lanes * 3, 22), 1, 22);
        if (motorway && Double.isFinite(surveyWidth)) width = Math.max(width, 3 * lanes);
        boolean implicitWalk = URBAN.contains(highway) && feature.tag("sidewalk").isEmpty();
        String sidewalk = feature.tag("sidewalk");
        boolean left = !motorway && !path && (implicitWalk || sidewalk.equals("left") || sidewalk.equals("both")
            || sidewalk.equals("yes") || feature.tag("sidewalk:left").equals("yes") || feature.tag("sidewalk:both").equals("yes"))
            && !Set.of("no", "separate").contains(feature.tag("sidewalk:left"));
        boolean right = !motorway && !path && (implicitWalk || sidewalk.equals("right") || sidewalk.equals("both")
            || sidewalk.equals("yes") || feature.tag("sidewalk:right").equals("yes") || feature.tag("sidewalk:both").equals("yes"))
            && !Set.of("no", "separate").contains(feature.tag("sidewalk:right"));
        Block material = switch (surface) {
            case "cobblestone", "sett" -> Blocks.COBBLESTONE;
            case "paving_stones" -> Blocks.STONE_BRICKS;
            case "gravel", "fine_gravel", "compacted" -> Blocks.GRAVEL;
            case "unpaved", "ground", "dirt", "earth", "grass" -> Blocks.COARSE_DIRT;
            case "wood" -> Blocks.OAK_PLANKS;
            case "sand" -> Blocks.SANDSTONE;
            default -> switch (highway) {
                case "track", "path", "bridleway" -> Blocks.COARSE_DIRT;
                case "cycleway" -> Blocks.GRAY_CONCRETE;
                case "footway", "pedestrian", "steps" -> Blocks.SMOOTH_STONE;
                default -> PAVED.contains(surface) || !path ? Blocks.GRAY_CONCRETE : Blocks.GRAVEL;
            };
        };
        boolean marks = material == Blocks.GRAY_CONCRETE && width >= 6 && !Set.of("residential", "living_street", "service").contains(highway)
            && (lanes >= 2 || !feature.tag("oneway").equals("yes")) && !feature.tag("lane_markings").equals("no");
        if (material == Blocks.GRAY_CONCRETE || (path && surface.isEmpty())) {
            // The orthophoto sees the cover rather than the pavement below it.
            int rgb = tunnels.profile(feature) == null ? plan.imagery.roadRgb(feature) : -1;
            if (rgb >= 0) {
                int r = rgb >> 16 & 255;
                int g = rgb >> 8 & 255;
                int b = rgb & 255;
                if (highway.equals("cycleway") && r > g * 1.22 && r > b * 1.22) material = Blocks.RED_TERRACOTTA;
                else if (material == Blocks.GRAY_CONCRETE && (r + 2 * g + b) / 4 >= 106) material = Blocks.GRAY_CONCRETE_POWDER;
                else if (path && surface.isEmpty() && r > b * 1.22 && r > 115) material = Blocks.PACKED_MUD;
            }
        }
        return new Road(material, width / 2, left, right, marks, motorway, path ? 1 : fallback, Math.max(lanes, 2));
    }

    private void prepareRoad(Route route) {
        Road road = route.road();
        double edge = road.halfWidth() + (road.leftWalk() || road.rightWalk() ? 2 : 0);
        Cell[] layer = layers.computeIfAbsent(route.level(), key -> new Cell[plan.ground.length]);
        var tunnel = route.level() < 0 ? tunnels.profile(route.feature()) : null;
        // Outside the carriageway, reserve the service kerbs and concrete shell of a bore.
        double searchWidth = edge + (tunnel != null || tunnels.hasApproach(route.feature()) ? 4 : 1);
        for (var segment : Raster.segments(route.feature().line(), plan.radius + searchWidth)) {
            var bounds = segment.bounds(plan.radius, searchWidth);
            double dx = segment.b().x() - segment.a().x();
            double dz = segment.b().z() - segment.a().z();
            double angle = Math.atan2(dz, dx);
            for (int z = bounds.minZ(); z <= bounds.maxZ(); z++) {
                for (int x = bounds.minX(); x <= bounds.maxX(); x++) {
                    double fraction = segment.projection(x, z);
                    Point point = segment.at(fraction);
                    double distance = Math.hypot(x - point.x(), z - point.z());
                    boolean left = dx * (z - point.z()) - dz * (x - point.x()) < 0;
                    boolean walk = distance > road.halfWidth() && (left ? road.leftWalk() : road.rightWalk());
                    double progress = segment.offset() + fraction * segment.length();
                    var approach = route.level() == 0 ? tunnels.approach(route.feature(), progress) : null;
                    boolean portalSection = tunnel != null || approach != null;
                    double width = road.halfWidth() + (walk ? 2 : 0);
                    if (portalSection) {
                        // Sidewalls lie outside both traffic lanes. Closing a way's rounded cap would seal the mouth.
                        width = road.halfWidth() + 2.4;
                        if (progress < 0.001 && TunnelProfiles.outsideEnd(segment, fraction, x, z, true)
                                || progress > route.length() - 0.001 && TunnelProfiles.outsideEnd(segment, fraction, x, z, false)) continue;
                        walk = distance > road.halfWidth();
                    }
                    if (distance > width || !portalSection && distance == width && left) continue;
                    int y = deck(route, point, progress);
                    int index = plan.index(x, z);
                    if (route.level() == 0 && route.feature().tag("footway").equals("crossing") && progress % 3 < 1.5) {
                        crossings[index] = true;
                    }
                    Cell old = layer[index];
                    if (route.level() == 0 && old != null && !walk && !old.walk()
                        && road.priority() > 1 && old.route().road().priority() > 1
                        && old.route() != route && Math.abs(Math.sin(old.angle() - angle)) > 0.4) {
                        junctions[index] = true;
                    }
                    if (old != null && !takesPrecedence(road, walk, distance, old)) {
                        continue;
                    }
                    boolean guard = distance >= width - (portalSection ? 1.4 : 0.9);
                    boolean portal = Math.min(progress, route.length() - progress) < 2;
                    layer[index] = new Cell(route, y, distance, progress, walk, guard, portal, angle);
                    if (tunnel != null && tunnels.fromHead(tunnel, progress) < 3) fittings[index] = true;
                    if (route.level() == 0) {
                        plan.roadDeck[index] = y;
                    } else if (route.level() > 0) {
                        surfaces.mark(index);
                    }
                }
            }
        }
        if (route.outline() != null && road.priority() > 1) extendDeck(route, layer);
    }

    private void extendDeck(Route route, Cell[] cells) {
        Feature outline = route.outline();
        var segments = Raster.segments(route.feature().line(), plan.radius + 32);
        surfaces.paint(outline, (x,z) -> {
            int index = plan.index(x,z);
            double distance = Double.POSITIVE_INFINITY;
            double progress = 0;
            double angle = 0;
            Point point = null;
            for (var s : segments) {
                double t = s.projection(x,z);
                Point closest = s.at(t);
                double lateral = Math.hypot(x - closest.x(), z - closest.z());
                if (lateral < distance) {
                    distance = lateral;
                    point = closest;
                    progress = s.offset() + t * s.length();
                    angle = Math.atan2(s.b().z() - s.a().z(), s.b().x() - s.a().x());
                }
            }
            if (point == null || distance > route.road().halfWidth() + 10) return;
            boolean walk = !route.road().motorway() && distance > route.road().halfWidth();
            boolean edge = false;
            for (Direction side : Direction.Plane.HORIZONTAL) {
                if (!TransportSurfaces.inside(outline, x + side.getStepX(), z + side.getStepZ())) edge = true;
            }
            boolean atEnd = Math.min(progress, route.length() - progress) < 3;
            Cell previous = cells[index];
            if (previous != null && previous.route().outline() == outline
                && (!previous.walk() && walk || previous.walk() == walk && previous.distance() < distance)) return;
            cells[index] = new Cell(route, deck(route, point, progress), distance, progress, walk, edge && !atEnd, atEnd, angle);
            surfaces.mark(index);
        });
    }

    /** Adjacent parallel bores can share one concrete wall where their service kerbs overlap. */
    private void closeTwinBores() {
        for (var entry : layers.entrySet()) {
            if (entry.getKey() >= 0) continue;
            Cell[] cells = entry.getValue();
            for (int i = 0; i < cells.length; i++) {
                if (cells[i] == null) continue;
                if (i % plan.size > 0) separateBores(cells, i - 1, i);
                if (i >= plan.size) separateBores(cells, i - plan.size, i);
            }
        }
    }

    private static void separateBores(Cell[] cells, int i, int j) {
        Cell a = cells[i], b = cells[j];
        if (a == null || b == null || a.route() == b.route() || a.edge() || b.edge()
                || Math.abs(a.y() - b.y()) > 2 || Math.cos(a.angle() - b.angle()) > -0.85) return;
        Feature first = a.route().feature(), second = b.route().feature();
        if (!first.tag("oneway").equals("yes") || !second.tag("oneway").equals("yes")
                || !first.tag("highway").equals(second.tag("highway"))
                || !first.tag("ref").equals(second.tag("ref"))) return;
        double sideA = a.distance() - a.route().road().halfWidth();
        double sideB = b.distance() - b.route().road().halfWidth();
        if (sideA < -1.5 || sideB < -1.5) return;
        int target = sideA > sideB ? i : j;
        Cell c = cells[target];
        cells[target] = new Cell(c.route(), c.y(), c.distance(), c.progress(), true, true, c.portal(), c.angle());
    }

    private void markCrossings() {
        Cell[] ground = layers.get(0);
        if (ground == null) return;
        for (Feature feature : streetFurniture) {
            if (!feature.tag("highway").equals("crossing") || feature.tag("crossing").equals("unmarked")
                    || feature.tag("crossing:markings").equals("no")) continue;
            Point node = feature.line().getFirst();
            int x = (int) Math.round(node.x());
            int z = (int) Math.round(node.z());
            if (!plan.contains(x,z)) continue;
            Cell centre = ground[plan.index(x,z)];
            if (centre == null || centre.walk()) continue;
            double cos = Math.cos(centre.angle());
            double sin = Math.sin(centre.angle());
            int extent = (int) Math.ceil(centre.route().road().halfWidth() + 2);
            for (int dz = -extent; dz <= extent; dz++) {
                for (int dx = -extent; dx <= extent; dx++) {
                    if (!plan.contains(x+dx,z+dz) || Math.abs(dx * cos + dz * sin) > 1.5) continue;
                    int i = plan.index(x+dx,z+dz);
                    if (ground[i] != null && ground[i].route() == centre.route()
                            && Math.floorMod(Math.round(-dx * sin + dz * cos), 2) == 0) crossings[i] = true;
                }
            }
        }
    }

    private static boolean takesPrecedence(Road road, boolean walk, double distance, Cell old) {
        if (walk != old.walk()) {
            return !walk;
        }
        int priority = Integer.compare(road.priority(), old.route().road().priority());
        return priority > 0 || priority == 0 && distance < old.distance();
    }

    private int deck(Route route, Point point, double progress) {
        if (route.rail() && tram(route) && route.feature().roadSurvey() != null) {
            double metres = route.feature().roadSurvey().elevationAt(point);
            if (Double.isFinite(metres)) return (int) Math.round(plan.worldElevation(metres));
        }
        if (route.rail() && route.level() < 0 && route.feature().tag("railway").equals("subway")) {
            int station = MetroStations.railY(plan, route.feature(), point);
            if (station != EMPTY) return station;
        }
        if (route.level() < 0) {
            var tunnel = tunnels.profile(route.feature());
            if (tunnel != null) return tunnels.floor(tunnel, point, progress);
        }
        var approach = route.level() == 0 ? tunnels.approach(route.feature(), progress) : null;
        if (approach != null) {
            double d = approach.distance(progress);
            double grade = approach.portal().floor() - d * approach.portal().gradient();
            return (int) Math.round(lerp(Math.clamp((d - 4) / 12, 0, 1), grade, plan.terrainY(point)));
        }
        int terrain = plan.groundAt(point.x(), point.z());
        if (route.level() == 0) {
            if (route.road() != null && route.road().motorway() && route.feature().roadSurvey() != null) {
                double metres = route.feature().roadSurvey().elevationAt(point);
                if (Double.isFinite(metres)) return (int) Math.round(Math.clamp(plan.worldElevation(metres), terrain - 3.0, terrain + 3.0));
            }
            return terrain;
        }
        double fraction = route.length() == 0 ? 0 : progress / route.length();
        double grade = lerp(fraction, route.startY(), route.endY());
        double fromEnd = Math.min(progress, route.length() - progress);
        if (route.level() > 0) {
            return route.profile().deck(progress, grade, fromEnd, route.rail());
        }
        // A negative stacking order alone supplies no vertical measurement.
        return terrain;
    }

    void render() {
        prepareRailNetwork();
        alignSharedTramDecks();
        var allTracks = new ArrayList<RailLayout>();
        for (var entry : layers.entrySet()) {
            Cell[] cells = entry.getValue();
            for (int i = 0; i < cells.length; i++) {
                if (cells[i] != null) {
                    renderRoad(i, cells[i]);
                }
            }
            int level = entry.getKey();
            var layouts = railSpans.stream().filter(span -> span.route().level() == level).map(this::railLayout).toList();
            layouts.forEach(this::renderBallast);
            allTracks.addAll(layouts);
            if (level > 0) {
                railings(cells);
                motorwayMedian(cells);
            }
        }
        // A bridge abutment and a tunnel mouth share cells with their approach. Finish all ballast
        // and road grading first so a neighbouring stacking order cannot erase previously laid rail.
        allTracks.forEach(this::renderTracks);
        allTracks.forEach(this::electrification);
        for (Feature node : streetFurniture) {
            if (!node.tag("highway").equals("street_lamp")) continue;
            Point point = node.line().getFirst();
            int x = (int) Math.round(point.x());
            int z = (int) Math.round(point.z());
            if (!plan.contains(x,z)) continue;
            int i = plan.index(x,z);
            int y = plan.ground[i];
            Cell[] roads = layers.get(0);
            if (roads != null && roads[i] != null) {
                if (!roads[i].walk() && roads[i].route().road().priority() > 1) continue;
                y = roads[i].y();
            }
            if (plan.water[i] == EMPTY && !railCorridor[i] && !solidAbove(i, y + 2)) {
                int height = node.numeric("height", 5, 3, 10);
                plan.put(i,y+1,Blocks.POLISHED_ANDESITE);
                plan.fill(i,y+2,y+height-1,Blocks.IRON_BARS);
                plan.put(i,y+height,Blocks.LANTERN);
                fittings[i] = true;
            }
        }
    }

    /** A road and a tram carried by the same bridge have one deck. Use the surveyed rail grade. */
    private void alignSharedTramDecks() {
        var distances = new HashMap<Integer, int[]>();
        for (RailSpan span : railSpans) {
            Route r = span.route();
            if (r.level() <= 0 || !tram(r) || r.feature().roadSurvey() == null) continue;
            Feature outline = surfaces.deckFor(r.feature(), r.level());
            if (outline == null) continue;
            int[] nearest = distances.computeIfAbsent(r.level(), k -> {
                int[] values = new int[plan.ground.length];
                java.util.Arrays.fill(values, Integer.MAX_VALUE);
                return values;
            });
            Cell[] cells = layers.get(r.level());
            for (Step step : span.path()) {
                if (!plan.contains(step.x(),step.z()) || !TransportSurfaces.inside(outline,step.x(),step.z())
                    || !Double.isFinite(r.feature().roadSurvey().elevationAt(new Point(step.x(),step.z())))) continue;
                int bed = railBed(step.x(),step.z(),true,r.level());
                for (int dz = -12; dz <= 12; dz++) for (int dx = -12; dx <= 12; dx++) {
                    int sq = dx * dx + dz * dz, x = step.x() + dx, z = step.z() + dz;
                    if (sq > 144 || !plan.contains(x,z)) continue;
                    int i = plan.index(x,z);
                    Cell c = cells[i];
                    if (sq >= nearest[i] || c == null || c.route().outline() != outline
                        || !TransportSurfaces.inside(outline,x,z)) continue;
                    nearest[i] = sq;
                    boolean edge = false;
                    for (Direction side : Direction.Plane.HORIZONTAL) {
                        if (!TransportSurfaces.inside(outline,x + side.getStepX(),z + side.getStepZ())) edge = true;
                    }
                    cells[i] = new Cell(c.route(),bed,c.distance(),c.progress(),c.walk(),c.edge() && edge,c.portal(),c.angle());
                }
            }
        }
    }

    /** The interface between opposite OSM carriageways on one surveyed bridge footprint. */
    private void motorwayMedian(Cell[] cells) {
        int n = plan.size;
        boolean[] median = new boolean[cells.length];
        for (int i = 0; i < cells.length; i++) {
            Cell c = cells[i];
            if (c == null || !medianCarriageway(c.route())) continue;
            int x = i % n;
            median[i] = x > 0 && oppositeCarriageway(c, cells[i - 1]) || x + 1 < n && oppositeCarriageway(c, cells[i + 1])
                || i >= n && oppositeCarriageway(c, cells[i - n]) || i + n < cells.length && oppositeCarriageway(c, cells[i + n]);
        }
        // A wall needs a shared face to connect. Turn diagonal pixel contacts into fine, continuous elbows.
        for (int i = 0; i + n + 1 < cells.length; i++) {
            if (i % n == n - 1) continue;
            int a = i, b = i + 1, c = i + n, d = c + 1;
            if (median[a] && median[d] && !median[b] && !median[c]) joinMedian(cells, median, a, b, c);
            else if (median[b] && median[c] && !median[a] && !median[d]) joinMedian(cells, median, b, a, d);
        }
        for (int i = 0; i < median.length; i++) {
            if (!median[i]) continue;
            boolean west = i % n > 0 && median[i - 1], east = i % n < n - 1 && median[i + 1];
            boolean north = i >= n && median[i - n], south = i + n < median.length && median[i + n];
            var wall = Blocks.ANDESITE_WALL.defaultBlockState()
                .setValue(BlockStateProperties.WEST_WALL, west ? WallSide.LOW : WallSide.NONE)
                .setValue(BlockStateProperties.EAST_WALL, east ? WallSide.LOW : WallSide.NONE)
                .setValue(BlockStateProperties.NORTH_WALL, north ? WallSide.LOW : WallSide.NONE)
                .setValue(BlockStateProperties.SOUTH_WALL, south ? WallSide.LOW : WallSide.NONE)
                .setValue(BlockStateProperties.UP, !west && !east && !north && !south);
            plan.put(i, cells[i].y() + 1, wall);
        }
    }

    private static void joinMedian(Cell[] cells, boolean[] median, int from, int first, int second) {
        Cell a = cells[first], b = cells[second];
        Feature outline = cells[from].route().outline();
        boolean fitsA = a != null && a.route().outline() == outline && medianCarriageway(a.route());
        boolean fitsB = b != null && b.route().outline() == outline && medianCarriageway(b.route());
        if (fitsA && (!fitsB || a.distance() >= b.distance())) median[first] = true;
        else if (fitsB) median[second] = true;
    }

    private static boolean medianCarriageway(Route route) {
        String road = route.feature().tag("highway");
        String flow = route.feature().tag("oneway");
        return route.outline() != null && (road.equals("motorway") || road.equals("trunk"))
            && (flow.equals("yes") || flow.equals("1") || flow.equals("true") || flow.equals("-1") || flow.isEmpty() && road.equals("motorway"))
            && !route.feature().tag("divider").equals("no");
    }

    private static boolean oppositeCarriageway(Cell a, Cell b) {
        if (b == null || a.route().outline() != b.route().outline() || a.route().feature().id() >= b.route().feature().id()
                || !medianCarriageway(b.route()) || Math.abs(a.y() - b.y()) > 1
                || Math.min(a.distance(), b.distance()) < 2 || Math.abs(a.distance() - b.distance()) > 2) return false;
        int direction = a.route().feature().tag("oneway").equals("-1") == b.route().feature().tag("oneway").equals("-1") ? 1 : -1;
        return Math.cos(a.angle() - b.angle()) * direction < -0.85;
    }

    private boolean exposedEdge(Cell[] cells, int index) {
        int n = plan.size, x = index % n;
        return x > 0 && cells[index - 1] == null || x + 1 < n && cells[index + 1] == null
            || index >= n && cells[index - n] == null || index + n < cells.length && cells[index + n] == null;
    }

    private void railings(Cell[] cells) {
        boolean[] edge = new boolean[cells.length];
        for (int i = 0; i < cells.length; i++) {
            Cell c = cells[i];
            edge[i] = c != null && c.edge() && !c.portal() && c.y() > plan.ground[i] + 1 && exposedEdge(cells, i);
        }
        // Diagonal pixel edges only touch at their corners. Join each pair through the outside cell.
        int n = plan.size;
        for (int z = 0; z < n - 1; z++) {
            for (int x = 1; x < n - 1; x++) {
                int i = z * n + x;
                if (!edge[i]) continue;
                for (int dx : new int[]{-1, 1}) {
                    int j = i + n + dx;
                    if (!edge[j] || cells[i].route() != cells[j].route() || edge[i+dx] || edge[i+n]) continue;
                    int join = outerOf(cells, i+dx, i+n, cells[i]);
                    if (join >= 0) edge[join] = true;
                }
            }
        }
        for (int i = 0; i < cells.length; i++) {
            if (!edge[i]) continue;
            Cell c = cells[i];
            int y = c.y() + 1;
            if (c.walk()) plan.put(i,y++,Blocks.POLISHED_ANDESITE);
            BlockState bars = Blocks.IRON_BARS.defaultBlockState()
                .setValue(BlockStateProperties.WEST, i % n != 0 && edge[i - 1])
                .setValue(BlockStateProperties.EAST, i % n < n - 1 && edge[i + 1])
                .setValue(BlockStateProperties.NORTH, i >= n && edge[i - n])
                .setValue(BlockStateProperties.SOUTH, i + n < edge.length && edge[i + n]);
            plan.put(i,y,bars);
            surfaces.mark(i);
        }
    }

    private static int outerOf(Cell[] cells, int a, int b, Cell reference) {
        Cell one = cells[a];
        Cell two = cells[b];
        if (one == null || one.route() != reference.route()) return two != null && two.route() == reference.route() ? b : -1;
        return two == null || two.route() != reference.route() || one.distance() > two.distance() ? a : b;
    }

    private void renderRoad(int index, Cell cell) {
        Route route = cell.route();
        int y = cell.y();
        var tunnel = route.level() < 0 ? tunnels.profile(route.feature()) : null;
        var approach = route.level() == 0 ? tunnels.approach(route.feature(), cell.progress()) : null;
        if (tunnel != null || approach != null) {
            double head = tunnel != null ? tunnels.fromHead(tunnel, cell.progress())
                : -approach.distance(cell.progress()) - approach.portal().coverStart();
            int clearance = tunnel != null ? tunnel.clearance() : approach.portal().clearance();
            renderPortalSection(index, cell, head, clearance);
            return;
        }
        if (route.level() < 0) {
            bore(index, y, cell.edge() && !cell.portal(), cell.edge() && ((int) cell.progress() % 9 == 0));
        } else if (route.level() > 0) {
            pier(index, route, y, cell.progress(), cell.distance());
        } else {
            gradeSurface(index, y, 4);
        }
        Road road = route.road();
        Block surface = road.surface();
        if (surface == Blocks.GRAVEL && route.level() != 0) {
            surface = Blocks.ANDESITE;
        }
        boolean zebra = route.level() == 0 && crossings[index] && road.priority() > 1;
        if (!cell.walk()) {
            boolean dashed = road.marks() && (route.level() != 0 || !junctions[index]) && cell.progress() % 12 < 3.2
                && road.divider(cell.distance());
            if (zebra || dashed) surface = Blocks.WHITE_CONCRETE;
            else if (road.motorway() && cell.edge() && exposedEdge(layers.get(route.level()), index)) {
                // A painted edge is much narrower than a metre. Keep the asphalt visible at block resolution.
                surface = Blocks.LIGHT_GRAY_CONCRETE;
            }
        }
        plan.put(index, y, cell.walk() ? Blocks.STONE_BRICKS : surface);
        if (cell.walk()) {
            plan.put(index, y + 1, Blocks.SMOOTH_STONE_SLAB);
        } else if (route.level() == 0 && tunnels.hasApproach(route.feature()) && halfStep(index, cell)) {
            plan.put(index, y + 1, rampSlab(surface));
        }
    }

    private static Block rampSlab(Block pavement) {
        if (pavement == Blocks.WHITE_CONCRETE) return Blocks.SMOOTH_QUARTZ_SLAB;
        if (pavement == Blocks.LIGHT_GRAY_CONCRETE) return Blocks.POLISHED_ANDESITE_SLAB;
        return Blocks.POLISHED_DEEPSLATE_SLAB;
    }

    private boolean halfStep(int index, Cell cell) {
        if (cell.walk() || cell.route().road().priority() <= 1) return false;
        Cell[] cells = layers.get(cell.route().level());
        int n = plan.size;
        return index % n > 0 && nextLevel(cell, cells[index - 1])
            || index % n < n - 1 && nextLevel(cell, cells[index + 1])
            || index >= n && nextLevel(cell, cells[index - n])
            || index + n < cells.length && nextLevel(cell, cells[index + n]);
    }

    private static boolean nextLevel(Cell cell, Cell neighbor) {
        return neighbor != null && !neighbor.walk() && cell.route() == neighbor.route() && neighbor.y() == cell.y() + 1;
    }

    private void pier(int index, Route route, int y, double progress, double distance) {
        int ground = plan.ground[index];
        Feature feature = route.feature();
        String structure = feature.tag("bridge:structure");
        if (structure.isEmpty() && route.outline() != null) structure = route.outline().tag("bridge:structure");
        boolean beam = structure.equals("beam");
        Block material = route.masonry();
        Block support = beam || feature.tag("bridge:support:material").equals("concrete") ? Blocks.SMOOTH_STONE : material;
        plan.put(index, y - 1, beam && distance >= 1.15 ? Blocks.SMOOTH_STONE : material);

        // BD TOPO supplies the deck grade. The underside must also leave every lower carriageway open.
        boolean lowerRoad = plan.roadDeck[index] != EMPTY || railCorridor[index] || lowestRail[index] < y;
        for (int level = 1; level < route.level(); level++) {
            Cell[] lower = layers.get(level);
            lowerRoad |= lower != null && lower[index] != null;
        }
        if (beam && distance < 1.15 && (!lowerRoad || plan.roadDeck[index] != EMPTY && y - plan.roadDeck[index] >= 7)) {
            plan.put(index, y - 2, material);
        }
        if (lowerRoad || y <= ground + 1) return;

        int typical = feature.numeric("bridge:span:length", route.viaduct() ? 20 : 26, 4, 500);
        int spans = feature.numeric("bridge:spans", Math.max(1, (int) Math.round(route.length() / typical)), 1, 200);
        int endSpan = feature.numeric("bridge:end_span:length", typical, 3, 500);
        double length = route.length();
        double edge = Math.min(progress, length - progress);
        // Equal end spans place supports consistently on opposite-direction carriageways.
        double interval = length / (Math.max(0, spans - 2) + 2.0 * endSpan / typical);
        double endLength = spans == 1 ? length : interval * endSpan / typical;
        double span = edge < endLength ? edge : (edge - endLength) % interval;
        double localLength = edge < endLength ? endLength : interval;
        boolean archDeck = structure.equals("arch") || route.viaduct() && structure.isEmpty();
        if (archDeck && y - ground > 5) {
            int rise = Math.min(7, y - ground - 3);
            double offset = 2 * span / localLength - 1;
            double arch = Math.sqrt(Math.max(0, 1 - offset * offset));
            plan.fill(index, y - 2 - (int) Math.round(rise * (1 - arch)), y - 2, material);
        }
        double pierWidth = route.rail() ? 1.2 : Math.max(1.3, route.road().halfWidth() - 0.6);
        if (distance <= pierWidth && Math.min(span, localLength - span) < 1.15) {
            int foundation = plan.water[index] == EMPTY ? ground : plan.waterFloorAt(index);
            if (beam) {
                if (distance <= pierWidth * 0.65) plan.fill(index, foundation, y - 3, support);
                plan.fill(index, y - 3, y - 2, support);
            } else {
                plan.fill(index, foundation, y - 2, support);
            }
            if (route.viaduct() && !beam) plan.put(index, y - 2, Blocks.CHISELED_STONE_BRICKS);
        }
    }

    private void renderPortalSection(int index, Cell cell, double head, int clearance) {
        Road road = cell.route().road();
        int y = cell.y();
        boolean ramp = halfStep(index, cell);
        int roof = y + clearance + 1 + (ramp ? 1 : 0);
        int ground = plan.ground[index];
        boolean covered = head >= 0;
        boolean jamb = head >= -1 && head < 2;
        plan.fill(index, ground, y - 2, Blocks.STONE);
        plan.put(index, y - 1, Blocks.POLISHED_ANDESITE);
        if (!covered) plan.fill(index, y + 1, Math.max(ground, roof), Blocks.AIR);
        if (cell.edge()) {
            int top = roof;
            if (!covered && !jamb) {
                // In the open trench, retain the actual bank outside the road. Taper only the exposed wing.
                int x = index % plan.size - plan.radius, z = index / plan.size - plan.radius;
                double nx = -Math.sin(cell.angle()), nz = Math.cos(cell.angle());
                int outside = Math.max(plan.groundAt(x + nx * 2, z + nz * 2),
                    plan.groundAt(x - nx * 2, z - nz * 2));
                int wing = road.motorway() ? Math.max(0, (int) Math.round(clearance * (1 + head / 16))) : 0;
                top = Math.clamp(Math.max(outside, y + wing), y, roof);
            }
            plan.put(index, y, Blocks.POLISHED_ANDESITE);
            plan.fill(index, y + 1, Math.min(top,y + 1), Blocks.SMOOTH_STONE);
            plan.fill(index, y + 2, top, jamb ? Blocks.POLISHED_DIORITE : Blocks.LIGHT_GRAY_CONCRETE);
        } else {
            plan.fill(index, y + 1, roof - 1, Blocks.AIR);
            boolean divider = road.marks() && road.divider(cell.distance()) && cell.progress() % 12 < 3.2;
            boolean margin = road.motorway() && Math.abs(cell.distance() - (road.halfWidth() - 0.8)) <= 0.45;
            Block pavement = cell.walk() ? Blocks.POLISHED_ANDESITE : divider ? Blocks.WHITE_CONCRETE
                : margin ? Blocks.LIGHT_GRAY_CONCRETE : road.surface();
            plan.put(index, y, pavement);
            if (cell.walk()) plan.put(index, y + 1, Blocks.SMOOTH_STONE_SLAB);
            else if (ramp) plan.put(index, y + 1, rampSlab(pavement));
        }
        if (covered) {
            boolean lamps = !cell.edge() && Math.abs(cell.distance() - road.halfWidth()) <= 0.65
                && cell.progress() % 8 < 1.5 && !cell.route().feature().tag("lit").equals("no");
            Block soffit = lamps ? head < 90 ? Blocks.OCHRE_FROGLIGHT : Blocks.SEA_LANTERN : Blocks.GRAY_CONCRETE;
            plan.put(index, roof, jamb ? Blocks.SMOOTH_STONE : soffit);
            if (jamb) {
                int crown = Math.clamp(ground, roof + 1, roof + 3);
                plan.fill(index, roof + 1, crown, Blocks.POLISHED_DIORITE);
                if (road.motorway()) plan.put(index, crown + 1, Blocks.POLISHED_ANDESITE);
            }
        }
    }

    private void bore(int index, int y, boolean wall, boolean light) {
        Block lining = Blocks.STONE_BRICKS;
        plan.put(index, y - 1, lining);
        if (wall) {
            plan.fill(index, y + 1, Math.min(y + 4, plan.ground[index] + 1), lining);
        } else {
            plan.fill(index, y + 1, y + 4, Blocks.AIR);
        }
        if (plan.ground[index] >= y + 5) {
            plan.put(index, y + 5, light ? Blocks.SEA_LANTERN : lining);
        }
    }

    private void gradeSurface(int index, int y, int clearance) {
        int ground = plan.ground[index];
        plan.fill(index, ground, y - 1, Blocks.STONE);
        plan.fill(index, y + 1, Math.max(ground, y + clearance), Blocks.AIR);
    }

    private void prepareRail(Route route, List<Point> line) {
        List<Step> path = new ArrayList<>();
        double length = Raster.length(line);
        if (length <= 0) return;
        for (var segment : Raster.segments(line, plan.radius + 3)) {
            Point a = segment.at(segment.clipStart());
            Point b = segment.at(segment.clipEnd());
            int x = (int) Math.round(a.x());
            int z = (int) Math.round(a.z());
            int endX = (int) Math.round(b.x());
            int endZ = (int) Math.round(b.z());
            int dx = Math.abs(endX - x);
            int dz = Math.abs(endZ - z);
            int stepX = Integer.signum(endX - x);
            int stepZ = Integer.signum(endZ - z);
            int i = 0;
            int j = 0;
            boolean lastX = dx >= dz;
            while (true) {
                double ratio = dx + dz == 0 ? 0 : (i + j) / (double) (dx + dz);
                double progress = segment.offset() + lerp(ratio, segment.clipStart(), segment.clipEnd()) * segment.length();
                var step = new Step(x, z, progress * route.length() / length);
                if (path.isEmpty() || separation(path.getLast(), step) != 0) {
                    if (!path.isEmpty() && separation(path.getLast(), step) > 1) {
                        saveSpan(route, path);
                        path = new ArrayList<>();
                    }
                    if (path.size() >= 2 && separation(path.get(path.size() - 2), step) == 0) {
                        path.removeLast();
                    } else {
                        path.add(step);
                    }
                }
                if (i == dx && j == dz) {
                    break;
                }
                // Keep within one metre of the vector while allowing straight rails between bends.
                // Alternating on every pixel of a diagonal would leave no room for an incline or a booster.
                double errorX = Math.abs((i + 1.0) * dz - j * (double) dx);
                double errorZ = Math.abs(i * (double) dz - (j + 1.0) * dx);
                double tolerance = Math.hypot(dx, dz) * 1.05;
                lastX = i < dx && (j == dz || (lastX ? errorX <= tolerance || errorX <= errorZ
                    : errorZ > tolerance && errorX < errorZ));
                if (lastX) { x += stepX; i++; }
                else { z += stepZ; j++; }
            }
        }
        saveSpan(route, path);
    }

    private void saveSpan(Route route, List<Step> path) {
        if (path.size() < 2) {
            return;
        }
        railSpans.add(new RailSpan(route, path));
        if (route.level() == 0) {
            for (Step step : path) {
                visitRailBed(step, index -> railCorridor[index] = true);
            }
        }
    }

    private static RailNetwork.Position railPosition(RailSpan span, int i) {
        if (i < 0 || i >= span.path().size()) return null;
        Step s = span.path().get(i);
        return new RailNetwork.Position(s.x(), s.z(), span.route().level());
    }

    private void prepareRailNetwork() {
        Map<GeoEnd,RailNetwork.Position> ends = new HashMap<>();
        for (RailSpan span : railSpans) {
            Feature f = span.route().feature();
            for (int i : new int[]{0,span.path().size()-1}) {
                Step s = span.path().get(i);
                boolean start = i == 0;
                Point geo = start ? f.line().getFirst() : f.line().getLast();
                if (Math.abs(s.progress() - (start ? 0 : span.route().length())) > 0.1) continue;
                var key = new GeoEnd(geo, f.tag("railway"), s.x(), s.z());
                var pos = railPosition(span, i);
                var other = ends.putIfAbsent(key, pos);
                if (other != null) network.joinEnd(pos, other);
            }
        }
        for (RailSpan span : railSpans) {
            Route r = span.route();
            int priority = r.feature().tagged("service") ? 1 : 3;
            for (int i = 0; i < span.path().size(); i++) {
                Step s = span.path().get(i);
                int y = deck(r, new Point(s.x(),s.z()), s.progress());
                if (plan.contains(s.x(),s.z())) {
                    Cell road = layers.get(r.level())[plan.index(s.x(),s.z())];
                    if (road != null && (r.level() == 0 || tram(r)) && (!tram(r) || r.feature().roadSurvey() == null)) y = road.y();
                }
                network.add(railPosition(span,i),railPosition(span,i-1),railPosition(span,i+1),y,priority);
            }
        }
        network.solve();
        for (RailSpan span : railSpans) {
            for (int i = 0; i < span.path().size(); i++) {
                Step s = span.path().get(i);
                if (plan.contains(s.x(), s.z())) {
                    int bed = network.at(railPosition(span,i)).height;
                    railBeds.put(new TrackCell(s.x(),s.z(),tram(span.route()),span.route().level()),bed);
                    visitRailBed(s, index -> lowestRail[index] = Math.min(lowestRail[index],bed));
                }
            }
        }
    }

    private RailLayout railLayout(RailSpan span) {
        int[] heights = new int[span.path().size()];
        for (int i = 0; i < heights.length; i++) heights[i] = network.at(railPosition(span,i)).height;
        return new RailLayout(span, heights);
    }

    private boolean pavedTrack(Route r, Step s) {
        if (!tram(r) || !plan.contains(s.x(),s.z())) return false;
        Feature f = r.feature();
        if (Set.of("gravel","ballast","grass","grass_paver").contains(f.tag("surface"))) return false;
        if (PAVED.contains(f.tag("surface")) || f.tagged("embedded_rails") || layers.get(r.level())[plan.index(s.x(),s.z())] != null) return true;
        return r.level() > 0 && tramStops.stream().anyMatch(p -> Math.hypot(s.x()-p.x(),s.z()-p.z()) <= 35);
    }

    private void renderBallast(RailLayout layout) {
        Route route = layout.span().route();
        List<Step> path = layout.span().path();
        int[] heights = layout.heights();
        Map<Integer, Integer> ballast = new HashMap<>();
        java.util.Set<Integer> paved = new java.util.HashSet<>();
        for (int i = 0; i < path.size(); i++) {
            Step step = path.get(i);
            int y = heights[i];
            if (pavedTrack(route, step)) {
                for (int dz = -2; dz <= 2; dz++) {
                    for (int dx = -2; dx <= 2; dx++) {
                        if (dx * dx + dz * dz > 5 || !plan.contains(step.x()+dx,step.z()+dz)) continue;
                        int index = plan.index(step.x()+dx,step.z()+dz);
                        ballast.merge(index,y,Math::min);
                        paved.add(index);
                    }
                }
            } else visitRailBed(step, index -> ballast.merge(index, y, Math::min));
        }
        ballast.forEach((index, y) -> {
            int x = index % plan.size - plan.radius;
            int z = index / plan.size - plan.radius;
            if (paved.contains(index)) {
                if (route.level() > 0) plan.put(index,y-1,Blocks.SMOOTH_STONE);
                else gradeSurface(index,y,3);
                plan.fill(index,y+1,y+3,Blocks.AIR);
                plan.put(index,y,Blocks.LIGHT_GRAY_CONCRETE);
                return;
            }
            if (route.level() < 0) {
                bore(index, y, false, (x + z) % 8 == 0);
            } else if (route.level() == 0) {
                if (plan.roadDeck[index] != y) {
                    gradeSurface(index, y, 3);
                }
            } else {
                plan.put(index, y - 1, Blocks.STONE_BRICKS);
            }
            if (route.level() != 0 || plan.roadDeck[index] != y) {
                plan.put(index, y, route.level() == 0 ? Blocks.GRAVEL : Blocks.ANDESITE);
            }
        });
    }

    private void renderTracks(RailLayout layout) {
        Route route = layout.span().route();
        List<Step> path = layout.span().path();
        int[] heights = layout.heights();
        for (int i = 0; i < path.size(); i++) {
            Step step = path.get(i);
            if (!plan.contains(step.x(), step.z())) {
                continue;
            }
            int index = plan.index(step.x(), step.z());
            int y = heights[i];
            RailNetwork.Node node = network.at(railPosition(layout.span(), i));
            Cell road = layers.get(route.level())[index];
            boolean streetTram = pavedTrack(route,step);
            boolean embedded = streetTram || road != null && road.y() == y;
            if (route.level() > 0 && road == null && !streetTram) pier(index, route, y, step.progress(), 0);
            if (embedded) {
                plan.put(index, y, streetTram ? Blocks.LIGHT_GRAY_CONCRETE : Blocks.GRAY_CONCRETE);
            } else if (node.powered || Math.floorMod(Math.round(step.progress()), 2) == 0) {
                Step other = path.get(i == 0 ? 1 : i - 1);
                var axis = other.x() == step.x() ? Direction.Axis.X : Direction.Axis.Z;
                plan.put(index, y, Blocks.STRIPPED_DARK_OAK_LOG.defaultBlockState().setValue(BlockStateProperties.AXIS, axis));
            } else {
                plan.put(index, y, route.level() == 0 ? Blocks.GRAVEL : Blocks.ANDESITE);
            }
            if (node.powered) {
                // A ceiling-mounted lever strongly powers the solid sleeper above it, without a red block on the street.
                plan.put(index, y - 1, Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE, AttachFace.CEILING)
                    .setValue(LeverBlock.POWERED, true));
                plan.put(index, y + 1, Blocks.POWERED_RAIL.defaultBlockState().setValue(PoweredRailBlock.SHAPE, node.shape)
                    .setValue(PoweredRailBlock.POWERED, true));
            } else {
                plan.put(index, y + 1, Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, node.shape));
            }
        }
    }

    private void electrification(RailLayout layout) {
        Route route = layout.span().route();
        if (route.level() != 0 || !route.feature().tag("electrified").equals("contact_line")) return;
        var path = layout.span().path();
        double next = 22;
        for (int i = 1; i < path.size(); i++) {
            Step step = path.get(i);
            if (step.progress() < next) continue;
            next = step.progress() + 46;
            Step before = path.get(Math.max(0, i - 5));
            Step after = path.get(Math.min(path.size() - 1, i + 5));
            boolean alongX = Math.abs(before.x() - after.x()) > Math.abs(before.z() - after.z());
            for (int side : new int[]{1, -1}) {
                int dx = alongX ? 0 : side;
                int dz = alongX ? side : 0;
                if (mast(step, layout.heights()[i], dx, dz)) break;
            }
        }
    }

    private boolean mast(Step step, int y, int dx, int dz) {
        int x = step.x() + 3 * dx;
        int z = step.z() + 3 * dz;
        if (!plan.contains(x,z) || !plan.contains(step.x(),step.z())) return false;
        int base = plan.index(x,z);
        int ground = plan.ground[base];
        if (fittings[base] || railCorridor[base] || plan.roadDeck[base] != EMPTY || plan.water[base] != EMPTY
                || Math.abs(ground - y) > 2 || solidAbove(base, ground + 2)) return false;
        for (int j = 0; j < 3; j++) {
            int i = plan.index(step.x() + j * dx, step.z() + j * dz);
            if (solidAbove(i, y + 5)) return false;
        }
        plan.put(base, ground + 1, Blocks.POLISHED_ANDESITE);
        plan.fill(base, ground + 2, y + 5, Blocks.IRON_BARS);
        for (int j = 0; j <= 3; j++) {
            int i = plan.index(step.x() + j * dx, step.z() + j * dz);
            var bar = Blocks.IRON_BARS.defaultBlockState()
                .setValue(BlockStateProperties.EAST, dx != 0)
                .setValue(BlockStateProperties.WEST, dx != 0)
                .setValue(BlockStateProperties.NORTH, dz != 0)
                .setValue(BlockStateProperties.SOUTH, dz != 0);
            plan.put(i,y+6,bar);
            fittings[i] = true;
        }
        return true;
    }

    private boolean solidAbove(int index, int y) {
        var column = plan.columns[index];
        for (int row = Math.max(0, y - plan.bottom); row < column.length; row++) {
            if (!plan.state(column[row]).isAir()) return true;
        }
        return false;
    }

    private void visitRailBed(Step step, java.util.function.IntConsumer column) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (Math.abs(dx) + Math.abs(dz) <= 1 && plan.contains(step.x() + dx, step.z() + dz)) {
                    column.accept(plan.index(step.x() + dx, step.z() + dz));
                }
            }
        }
    }

    private static int separation(Step a, Step b) {
        return Math.abs(a.x() - b.x()) + Math.abs(a.z() - b.z());
    }

}
