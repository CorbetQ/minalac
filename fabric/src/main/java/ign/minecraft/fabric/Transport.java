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
import net.minecraft.world.level.block.state.properties.RailShape;

final class Transport {
    private static final Set<String> PATHS = Set.of("track", "footway", "path", "steps", "bridleway", "cycleway", "pedestrian");
    private static final Set<String> PAVED = Set.of("asphalt", "concrete", "paved");
    private static final Set<String> URBAN = Set.of("residential", "living_street", "tertiary", "unclassified");
    private static final int EMPTY = Integer.MIN_VALUE;

    private record Road(Block surface, double halfWidth, boolean leftWalk, boolean rightWalk,
                        boolean marks, boolean motorway, int priority) {}
    private record Route(Feature feature, int level, boolean viaduct, boolean rail, Road road, double length,
                         int startY, int endY, BridgeProfile profile, Feature outline, Block masonry) {}
    private record Cell(Route route, int y, double distance, double progress, boolean walk, boolean edge,
                        boolean portal, double angle) {}
    private record Step(int x, int z, double progress) {}
    private record RailSpan(Route route, List<Step> path) {}
    private record RailLayout(RailSpan span, int[] heights) {}

    private final GenerationPlan plan;
    private final Map<Integer, Cell[]> layers = new java.util.TreeMap<>();
    private final List<RailSpan> railSpans = new ArrayList<>();
    private final boolean[] railCorridor;
    private final boolean[] crossings;
    private final boolean[] junctions;
    private final boolean[] fittings;
    private final TransportSurfaces surfaces;
    private final List<Feature> streetFurniture = new ArrayList<>();

    private Transport(GenerationPlan plan, List<Feature> features) {
        this.plan = plan;
        railCorridor = new boolean[plan.ground.length];
        crossings = new boolean[plan.ground.length];
        junctions = new boolean[plan.ground.length];
        fittings = new boolean[plan.ground.length];
        surfaces = new TransportSurfaces(plan, features);
    }

    static Transport prepare(GenerationPlan plan, List<Feature> features) {
        var transport = new Transport(plan, features);
        for (Feature feature : features.stream().sorted(Comparator.comparingLong(Feature::id)).toList()) {
            if (feature.line().size() == 1) {
                transport.streetFurniture.add(feature);
                continue;
            }
            if (feature.line().isEmpty() || TransportSurfaces.isBridgeOutline(feature)
                || TransportSurfaces.isPlatform(feature) || TransportSurfaces.isPavedArea(feature)) continue;
            int layer = feature.numeric("layer", 0, -3, 3);
            boolean rail = feature.tagged("railway");
            boolean bridge = feature.tagged("bridge");
            boolean tunnel = !feature.tag("tunnel").equals("culvert")
                && (feature.tagged("tunnel") || feature.tag("location").equals("underground")
                    || rail && feature.tag("railway").equals("subway") && !bridge && layer <= 0);
            if (tunnel) {
                layer = Math.min(-1, layer);
            } else if (bridge) {
                layer = Math.max(1, layer);
            }
            boolean viaduct = feature.tag("bridge").equals("viaduct") || layer > 1;
            var line = feature.line();
            Point start = line.getFirst();
            Point end = line.getLast();
            int startY = plan.groundAt(start.x(), start.z());
            int endY = plan.groundAt(end.x(), end.z());
            double length = Raster.length(line);
            if (length <= 0) continue;
            BridgeProfile profile = layer > 0 ? BridgeProfile.sample(plan, feature, length, startY, endY, layer, viaduct) : null;
            Feature outline = layer > 0 && !rail ? transport.surfaces.deckFor(feature, layer) : null;
            var route = new Route(feature, layer, viaduct, rail, rail ? null : transport.road(feature), length,
                startY, endY, profile, outline, layer > 0 ? transport.masonry(feature, outline) : Blocks.STONE_BRICKS);
            if (rail) {
                transport.layers.computeIfAbsent(layer, key -> new Cell[plan.ground.length]);
                transport.prepareRail(route);
            } else {
                transport.prepareRoad(route);
            }
        }
        transport.surfaces.prepareGround(transport.railCorridor);
        transport.markCrossings();
        return transport;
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
        if (material.equals("steel") || material.equals("metal")) return Blocks.GRAY_CONCRETE;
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
        int width = feature.numeric("width", lanes == 0 ? fallback : Math.min(lanes * 3, 22), 1, 22);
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
            int rgb = plan.imagery.roadRgb(feature);
            if (rgb >= 0) {
                int r = rgb >> 16 & 255;
                int g = rgb >> 8 & 255;
                int b = rgb & 255;
                if (highway.equals("cycleway") && r > g * 1.22 && r > b * 1.22) material = Blocks.RED_TERRACOTTA;
                else if (material == Blocks.GRAY_CONCRETE && (r + 2 * g + b) / 4 >= 106) material = Blocks.GRAY_CONCRETE_POWDER;
                else if (path && surface.isEmpty() && r > b * 1.22 && r > 115) material = Blocks.PACKED_MUD;
            }
        }
        return new Road(material, (width - 0.1) / 2, left, right, marks, motorway, path ? 1 : fallback);
    }

    private void prepareRoad(Route route) {
        Road road = route.road();
        double edge = road.halfWidth() + (road.leftWalk() || road.rightWalk() ? 2 : 0);
        Cell[] layer = layers.computeIfAbsent(route.level(), key -> new Cell[plan.ground.length]);
        for (var segment : Raster.segments(route.feature().line(), plan.radius + edge + 1)) {
            var bounds = segment.bounds(plan.radius, edge + 1);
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
                    double width = road.halfWidth() + (walk ? 2 : 0);
                    if (distance > width) {
                        continue;
                    }
                    double progress = segment.offset() + fraction * segment.length();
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
                    boolean guard = distance >= width - 0.9;
                    boolean portal = Math.min(progress, route.length() - progress) < 2;
                    layer[index] = new Cell(route, y, distance, progress, walk, guard, portal, angle);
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
            boolean walk = distance > route.road().halfWidth();
            boolean edge = false;
            for (Direction side : Direction.Plane.HORIZONTAL) {
                if (!TransportSurfaces.inside(outline, x + side.getStepX(), z + side.getStepZ())) edge = true;
            }
            boolean atEnd = Math.min(progress, route.length() - progress) < 3;
            Cell previous = cells[index];
            if (previous != null && previous.route().outline() == outline && !previous.walk() && walk) return;
            cells[index] = new Cell(route, deck(route, point, progress), distance, progress, walk, edge && !atEnd, atEnd, angle);
            surfaces.mark(index);
        });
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
        int terrain = plan.groundAt(point.x(), point.z());
        if (route.level() == 0) {
            return terrain;
        }
        double fraction = route.length() == 0 ? 0 : progress / route.length();
        double grade = lerp(fraction, route.startY(), route.endY());
        double fromEnd = Math.min(progress, route.length() - progress);
        if (route.level() > 0) {
            return route.profile().deck(grade, fromEnd, route.rail());
        }
        int depth = 7 + (-route.level() - 1) * 3;
        double ramp = Math.clamp(fromEnd / (route.rail() ? 24 : 14), 0, 1);
        double interior = Math.min(terrain - 6, grade - depth);
        return (int) Math.round(lerp(ramp, grade, Math.max(plan.bottom, interior)));
    }

    void render() {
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
            layouts.forEach(this::renderTracks);
            layouts.forEach(this::electrification);
            if (level > 0) railings(cells);
        }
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

    private void railings(Cell[] cells) {
        boolean[] edge = new boolean[cells.length];
        for (int i = 0; i < cells.length; i++) {
            Cell c = cells[i];
            edge[i] = c != null && c.edge() && !c.portal() && c.y() > plan.ground[i] + 1;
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
        if (!cell.walk() && (zebra || (cell.distance() <= 0.5 && road.marks() && !junctions[index] && cell.progress() % 12 < 3.2)
            || (road.motorway() && cell.edge()))) {
            surface = Blocks.WHITE_CONCRETE;
        }
        plan.put(index, y, cell.walk() ? Blocks.STONE_BRICKS : surface);
        if (cell.walk()) {
            plan.put(index, y + 1, Blocks.SMOOTH_STONE_SLAB);
        }
    }

    private void pier(int index, Route route, int y, double progress, double distance) {
        int ground = plan.ground[index];
        int spans = Math.max(1, (int) Math.round(route.length() / (route.viaduct() ? 20 : 26)));
        double interval = route.length() / spans;
        Block material = route.masonry();
        plan.put(index, y - 1, material);
        double span = progress % interval;
        if (plan.roadDeck[index] != EMPTY || railCorridor[index] || y <= ground + 1) {
            return;
        }
        boolean archDeck = route.viaduct() || route.outline() != null && route.outline().tag("bridge:structure").equals("arch");
        if (archDeck && y - ground > 5) {
            int rise = Math.min(7, y - ground - 3);
            double offset = 2 * span / interval - 1;
            double arch = Math.sqrt(Math.max(0, 1 - offset * offset));
            plan.fill(index, y - 2 - (int) Math.round(rise * (1 - arch)), y - 2, material);
        }
        double pierWidth = route.rail() ? 1.2 : Math.max(1.3, route.road().halfWidth() - 0.6);
        if (distance <= pierWidth && Math.min(span, interval - span) < 1.15) {
            int foundation = plan.water[index] == EMPTY ? ground : plan.waterFloorAt(index);
            plan.fill(index, foundation, y - 2, material);
            if (route.viaduct()) {
                plan.put(index, y - 2, Blocks.CHISELED_STONE_BRICKS);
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

    private void prepareRail(Route route) {
        List<Step> path = new ArrayList<>();
        for (var segment : Raster.segments(route.feature().line(), plan.radius + 3)) {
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
            while (true) {
                double ratio = dx + dz == 0 ? 0 : (i + j) / (double) (dx + dz);
                double progress = segment.offset() + lerp(ratio, segment.clipStart(), segment.clipEnd()) * segment.length();
                var step = new Step(x, z, progress);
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
                if (i < dx && (j == dz || (1 + 2 * i) * dz <= (1 + 2 * j) * dx)) {
                    x += stepX;
                    i++;
                } else {
                    z += stepZ;
                    j++;
                }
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

    private RailLayout railLayout(RailSpan span) {
        var path = span.path();
        Route route = span.route();
        int[] heights = new int[path.size()];
        for (int i = 0; i < path.size(); i++) {
            Step step = path.get(i);
            int target = deck(route, new Point(step.x(), step.z()), step.progress());
            if (route.level() == 0 && plan.contains(step.x(), step.z())) {
                int road = plan.roadDeck[plan.index(step.x(), step.z())];
                if (road != EMPTY) {
                    target = road;
                }
            }
            if (i == 0) {
                heights[i] = target;
            } else {
                int previous = heights[i - 1];
                int gradient = Integer.compare(target, previous);
                boolean safeSlope = straight(path, i - 1) && straight(path, i);
                boolean valley = i >= 2 && previous < heights[i - 2] && gradient > 0;
                heights[i] = safeSlope && !valley ? previous + gradient : previous;
            }
        }

        return new RailLayout(span, heights);
    }

    private void renderBallast(RailLayout layout) {
        Route route = layout.span().route();
        List<Step> path = layout.span().path();
        int[] heights = layout.heights();
        Map<Integer, Integer> ballast = new HashMap<>();
        for (int i = 0; i < path.size(); i++) {
            Step step = path.get(i);
            int y = heights[i];
            visitRailBed(step, index -> ballast.merge(index, y, Math::min));
        }
        ballast.forEach((index, y) -> {
            int x = index % plan.size - plan.radius;
            int z = index / plan.size - plan.radius;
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
            if (route.level() > 0) {
                pier(index, route, y, step.progress(), 0);
            }
            if (plan.roadDeck[index] == y) {
                plan.put(index, y, Blocks.GRAY_CONCRETE);
            } else if (Math.floorMod(Math.round(step.progress()), 2) == 0) {
                Step other = path.get(i == 0 ? 1 : i - 1);
                var axis = other.x() == step.x() ? Direction.Axis.X : Direction.Axis.Z;
                plan.put(index, y, Blocks.STRIPPED_DARK_OAK_LOG.defaultBlockState().setValue(BlockStateProperties.AXIS, axis));
            } else {
                plan.put(index, y, route.level() == 0 ? Blocks.GRAVEL : Blocks.ANDESITE);
            }
            plan.put(index, y + 1, Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, shape(path, heights, i)));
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

    private static boolean straight(List<Step> path, int i) {
        return i <= 0 || i >= path.size() - 1 || path.get(i - 1).x() == path.get(i + 1).x()
            || path.get(i - 1).z() == path.get(i + 1).z();
    }

    private static RailShape shape(List<Step> path, int[] heights, int i) {
        Step step = path.get(i);
        Step previous = path.get(Math.max(0, i - 1));
        Step next = path.get(Math.min(path.size() - 1, i + 1));
        if (i > 0 && heights[i - 1] > heights[i]) {
            return ascending(step, previous);
        }
        if (i + 1 < path.size() && heights[i + 1] > heights[i]) {
            return ascending(step, next);
        }
        boolean east = previous.x() > step.x() || next.x() > step.x();
        boolean west = previous.x() < step.x() || next.x() < step.x();
        boolean north = previous.z() < step.z() || next.z() < step.z();
        boolean south = previous.z() > step.z() || next.z() > step.z();
        if (east && north) return RailShape.NORTH_EAST;
        if (west && north) return RailShape.NORTH_WEST;
        if (east && south) return RailShape.SOUTH_EAST;
        if (west && south) return RailShape.SOUTH_WEST;
        return east || west ? RailShape.EAST_WEST : RailShape.NORTH_SOUTH;
    }

    private static RailShape ascending(Step from, Step to) {
        if (to.x() > from.x()) return RailShape.ASCENDING_EAST;
        if (to.x() < from.x()) return RailShape.ASCENDING_WEST;
        return to.z() > from.z() ? RailShape.ASCENDING_SOUTH : RailShape.ASCENDING_NORTH;
    }
}
