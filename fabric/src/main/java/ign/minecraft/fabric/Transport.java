package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.world.level.block.Block;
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
                         int startY, int endY) {}
    private record Cell(Route route, int y, double distance, double progress, boolean walk, boolean edge,
                        boolean portal) {}
    private record Step(int x, int z, double progress) {}
    private record RailSpan(Route route, List<Step> path) {}
    private record RailLayout(RailSpan span, int[] heights) {}

    private final GenerationPlan plan;
    private final Map<Integer, Cell[]> layers = new java.util.TreeMap<>();
    private final List<RailSpan> railSpans = new ArrayList<>();
    private final boolean[] railCorridor;
    private final boolean[] crossings;

    private Transport(GenerationPlan plan) {
        this.plan = plan;
        railCorridor = new boolean[plan.ground.length];
        crossings = new boolean[plan.ground.length];
    }

    static Transport prepare(GenerationPlan plan, List<Feature> features) {
        var transport = new Transport(plan);
        for (Feature feature : features.stream().sorted(Comparator.comparingLong(Feature::id)).toList()) {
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
            var route = new Route(feature, layer, viaduct, rail, rail ? null : road(feature), Raster.length(line),
                plan.groundAt(start.x(), start.z()), plan.groundAt(end.x(), end.z()));
            if (rail) {
                transport.layers.computeIfAbsent(layer, key -> new Cell[plan.ground.length]);
                transport.prepareRail(route);
            } else {
                transport.prepareRoad(route);
            }
        }
        return transport;
    }

    boolean atSurface(int index) {
        return plan.roadDeck[index] != EMPTY || railCorridor[index];
    }

    private static Road road(Feature feature) {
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
            case "cobblestone", "sett", "paving_stones" -> Blocks.COBBLESTONE;
            case "gravel", "fine_gravel", "compacted" -> Blocks.GRAVEL;
            case "unpaved", "ground", "dirt", "earth", "grass" -> Blocks.COARSE_DIRT;
            case "wood" -> Blocks.OAK_PLANKS;
            case "sand" -> Blocks.SANDSTONE;
            default -> switch (highway) {
                case "track", "path", "bridleway" -> Blocks.COARSE_DIRT;
                case "cycleway" -> Blocks.RED_TERRACOTTA;
                case "footway", "pedestrian", "steps" -> Blocks.SMOOTH_STONE;
                default -> PAVED.contains(surface) || !path ? Blocks.GRAY_CONCRETE : Blocks.GRAVEL;
            };
        };
        boolean marks = material == Blocks.GRAY_CONCRETE && width >= 5 && !feature.tag("oneway").equals("yes");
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
                    if (old != null && !takesPrecedence(road, walk, distance, old)) {
                        continue;
                    }
                    boolean guard = distance >= width - 0.9;
                    boolean portal = Math.min(progress, route.length() - progress) < 2;
                    layer[index] = new Cell(route, y, distance, progress, walk, guard, portal);
                    if (route.level() == 0) {
                        plan.roadDeck[index] = y;
                    }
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
            int rise = (route.viaduct() ? 10 : 5) + (route.level() - 1) * 4;
            double offset = Math.min(rise, fromEnd / (route.rail() ? 4 : 2.5));
            return (int) Math.round(Math.max(terrain, grade) + offset);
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
        }
    }

    private void renderRoad(int index, Cell cell) {
        Route route = cell.route();
        int y = cell.y();
        if (route.level() < 0) {
            bore(index, y, cell.edge() && !cell.portal(), cell.portal(), cell.edge() && ((int) cell.progress() % 9 == 0));
        } else if (route.level() > 0) {
            pier(index, route, y, cell.progress(), cell.distance());
            if (cell.edge() && y > plan.ground[index] + 1) {
                plan.put(index, y + (cell.walk() ? 2 : 1), route.viaduct() ? Blocks.STONE_BRICK_WALL : Blocks.IRON_BARS);
            }
        } else {
            gradeSurface(index, y, 4);
        }
        Road road = route.road();
        Block surface = road.surface();
        if (surface == Blocks.GRAVEL && route.level() != 0) {
            surface = Blocks.ANDESITE;
        }
        boolean zebra = route.level() == 0 && crossings[index] && road.surface() == Blocks.GRAY_CONCRETE;
        if (!cell.walk() && (zebra || (cell.distance() < 0.57 && road.marks() && cell.progress() % 8 < 4)
            || (road.motorway() && cell.edge()))) {
            surface = Blocks.WHITE_CONCRETE;
        }
        plan.put(index, y, cell.walk() ? Blocks.STONE_BRICKS : surface);
        if (cell.walk()) {
            plan.put(index, y + 1, RegionalStyle.block(plan.style.paving));
        }
    }

    private void pier(int index, Route route, int y, double progress, double distance) {
        int ground = plan.ground[index];
        int interval = route.viaduct() ? 15 : 12;
        Block material = route.viaduct() ? Blocks.STONE_BRICKS : Blocks.POLISHED_ANDESITE;
        plan.put(index, y - 1, material);
        double span = progress % interval;
        if (plan.roadDeck[index] != EMPTY || railCorridor[index] || y <= ground + 1) {
            return;
        }
        if (route.viaduct() && distance <= 1.1 && y - ground > 5) {
            int arch = (int) Math.round(4 * Math.sin(Math.PI * span / interval));
            plan.fill(index, y - 6 + arch, y - 2, material);
        }
        if (distance <= (route.viaduct() ? 1.8 : 1.1) && span < 2) {
            int foundation = plan.water[index] == EMPTY ? ground : ground - 3;
            plan.fill(index, foundation, y - 2, material);
            if (route.viaduct()) {
                plan.put(index, y - 2, Blocks.CHISELED_STONE_BRICKS);
            }
        }
    }

    private void bore(int index, int y, boolean wall, boolean portal, boolean light) {
        Block lining = Blocks.STONE_BRICKS;
        plan.put(index, y - 1, lining);
        if (wall) {
            plan.fill(index, y + 1, y + 4, lining);
        } else {
            plan.fill(index, y + 1, y + 4, Blocks.AIR);
        }
        if (!portal || plan.ground[index] > y + 3) {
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
                bore(index, y, false, false, (x + z) % 8 == 0);
            } else if (route.level() == 0) {
                if (plan.roadDeck[index] != y) {
                    gradeSurface(index, y, 3);
                }
            } else {
                plan.put(index, y - 1, Blocks.STONE_BRICKS);
            }
            if (route.level() != 0 || plan.roadDeck[index] != y) {
                plan.put(index, y, Blocks.ANDESITE);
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
            Block support = plan.roadDeck[index] == y ? Blocks.GRAY_CONCRETE : Blocks.POLISHED_ANDESITE;
            plan.put(index, y, support);
            plan.put(index, y + 1, Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, shape(path, heights, i)));
        }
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
