package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pedestrian volumes use their own elevations. Sidewalks and buildings remain above covered
 * passages.
 */
final class MetroAccess {
    private record Run(Point a, Point b, int ya, int yb, double radius, boolean steps) {}

    private record Cell(
            int floor,
            double distance,
            double radius,
            double progress,
            Direction uphill,
            boolean steps,
            boolean stairRun) {
        boolean edge() {
            return distance > radius;
        }
    }

    private record Mouth(Point point, Point inward, Feature label) {}

    private final GenerationPlan plan;
    private final MetroStationHall hall;
    private final List<Run> runs = new ArrayList<>();
    private final List<Mouth> mouths = new ArrayList<>();
    private final List<Feature> gates = new ArrayList<>();

    MetroAccess(
            GenerationPlan plan,
            MetroStationHall hall,
            List<Feature> features,
            List<Feature> candidates,
            Set<Long> owned) {
        this.plan = plan;
        this.hall = hall;
        var entrances =
                features.stream()
                        .filter(
                                f ->
                                        f.line().size() == 1
                                                && f.tag("railway").equals("subway_entrance")
                                                && MetroStations.publicUse(f)
                                                && hall.distance(f.line().getFirst()) < 80)
                        .toList();
        var nodes = new HashSet<Point>();
        entrances.forEach(f -> nodes.add(f.line().getFirst()));
        // OSM indoor ways without subway=yes can still be connected to the public entrance graph.
        for (Feature f : candidates)
            if (f.tagged("subway")
                    && below(f)
                    && MetroStations.publicUse(f)
                    && hall.distance(MetroStationHall.centre(f.line())) < 40)
                nodes.addAll(f.line());
        var paths = new ArrayList<Feature>();
        boolean changed;
        do {
            changed = false;
            for (Feature f : candidates) {
                if (owned.contains(f.id())
                        || !(below(f) || f.tag("highway").equals("steps"))
                        || f.line().stream().noneMatch(nodes::contains)) continue;
                owned.add(f.id());
                if (!MetroStations.publicUse(f)) continue;
                nodes.addAll(f.line());
                paths.add(f);
                changed = true;
            }
        } while (changed);
        var heights = new HashMap<Point, Integer>();
        var corridor = new ArrayList<Point>();
        for (Feature f : paths)
            if (!steps(f)) {
                int target = MetroStations.level(f, -1) == hall.level ? hall.railY + 1 : hall.hallY;
                for (Point p : f.line()) {
                    heights.put(p, target);
                    corridor.add(p);
                }
            }
        // Some OSM subway_entrance nodes lie partway down stairs: an uncovered stair ends at the
        // actual sidewalk.
        Set<Point> entries = new HashSet<>();
        entrances.forEach(f -> entries.add(f.line().getFirst()));
        for (Feature f : paths)
            if (steps(f) && !below(f)) {
                Point a = f.line().getFirst(), b = f.line().getLast();
                Point upper = entries.contains(a) ? b : a, middle = upper.equals(a) ? b : a;
                int surface = plan.groundAt(upper.x(), upper.z());
                heights.put(upper, surface);
                heights.put(middle, (int) Math.round((surface + hall.hallY) / 2.0));
                mouths.add(new Mouth(upper, middle, nearestEntrance(entrances, middle)));
            }
        for (Feature f : entrances) {
            Point p = f.line().getFirst();
            if (heights.containsKey(p)) continue;
            Point inward = null;
            for (Feature way : paths) {
                if (!steps(way)) continue;
                if (way.line().getFirst().equals(p)) inward = way.line().get(1);
                if (way.line().getLast().equals(p)) inward = way.line().get(way.line().size() - 2);
            }
            if (inward == null) {
                Point toward = hall.centre();
                double length = Math.max(1, p.distance(toward));
                inward =
                        new Point(
                                p.x() + (toward.x() - p.x()) * 9 / length,
                                p.z() + (toward.z() - p.z()) * 9 / length);
                add(p, inward, plan.groundAt(p.x(), p.z()), hall.hallY, 1.3, true);
                corridor.add(inward);
                heights.put(inward, hall.hallY);
            }
            heights.put(p, plan.groundAt(p.x(), p.z()));
            mouths.add(new Mouth(p, inward, f));
        }
        for (Feature f : paths)
            if (steps(f) && !f.tag("conveying").isEmpty()) {
                Point a = f.line().getFirst(), b = f.line().getLast();
                Point upper = heights.containsKey(a) ? b : a, lower = upper.equals(a) ? b : a;
                if (!heights.containsKey(upper)
                        && entrances.stream()
                                .anyMatch(e -> e.line().getFirst().distance(upper) < 8)) {
                    heights.put(upper, plan.groundAt(upper.x(), upper.z()));
                    mouths.add(new Mouth(upper, lower, null));
                }
            }
        fitStairLandings(paths, heights);
        connectIsolatedStairs(entrances, paths, heights, corridor);
        for (Feature f : paths) {
            var points = f.line();
            int first = heights.getOrDefault(points.getFirst(), hall.hallY),
                    last = heights.getOrDefault(points.getLast(), hall.hallY);
            double distance = 0, length = Math.max(0.1, Raster.length(points));
            for (int j = 1; j < points.size(); j++) {
                Point a = points.get(j - 1), b = points.get(j);
                int y =
                        heights.getOrDefault(
                                a, (int) Math.round(lerp(distance / length, first, last)));
                distance += a.distance(b);
                int end =
                        heights.getOrDefault(
                                b, (int) Math.round(lerp(distance / length, first, last)));
                double radius = f.numeric("width", steps(f) ? 3 : 4, 2, 9) / 2.0;
                add(a, b, y, end, radius, steps(f) || y != end);
            }
        }
        for (Feature platform : hall.platforms)
            if (MetroStations.publicUse(platform)) connect(platform, corridor, heights);
        for (Feature f : features)
            if (f.line().size() == 1
                    && Set.of("turnstile", "ticket_gate").contains(f.tag("barrier"))
                    && corridor.stream().anyMatch(p -> p.distance(f.line().getFirst()) < 6))
                gates.add(f);
    }

    /**
     * A public street stair can be the only mapped part of the passenger entrance. Extend its lower
     * end, then cross above the tracks at concourse level before descending on each side.
     */
    private void connectIsolatedStairs(
            List<Feature> entrances,
            List<Feature> paths,
            Map<Point, Integer> heights,
            List<Point> corridor) {
        for (Feature entrance : entrances) {
            Point node = entrance.line().getFirst();
            Set<Point> component = new HashSet<>();
            component.add(node);
            boolean changed;
            do {
                changed = false;
                for (Feature path : paths) {
                    if (steps(path) && path.line().stream().anyMatch(component::contains))
                        changed |= component.addAll(path.line());
                }
            } while (changed);
            if (component.size() <= 1 || corridor.stream().anyMatch(component::contains)) continue;
            Mouth mouth =
                    mouths.stream()
                            .filter(m -> m.label != null && m.label.id() == entrance.id())
                            .findFirst()
                            .orElse(null);
            if (mouth == null) continue;
            Point lower =
                    paths.stream()
                            .filter(MetroAccess::steps)
                            .flatMap(
                                    f ->
                                            java.util.stream.Stream.of(
                                                    f.line().getFirst(), f.line().getLast()))
                            .filter(p -> component.contains(p) && !p.equals(mouth.point))
                            .min(
                                    Comparator.<Point>comparingInt(
                                                    p -> heights.getOrDefault(p, hall.hallY))
                                            .thenComparingDouble(p -> -p.distance(mouth.point)))
                            .orElse(null);
            if (lower == null) continue;
            int y = heights.getOrDefault(lower, hall.hallY);
            Point tangent = mouth.inward;
            double dx = tangent.x() - mouth.point.x(), dz = tangent.z() - mouth.point.z();
            double len = Math.max(0.1, Math.hypot(dx, dz));
            double run = Math.max(5, Math.abs(y - hall.hallY) * 2.1);
            Point landing = new Point(lower.x() + dx * run / len, lower.z() + dz * run / len);
            add(lower, landing, y, hall.hallY, 1.55, true);
            // The crossover is level and above the trains. Each descent runs along its own
            // platform after a short flat landing, avoiding a diagonal flight across either track.
            double margin = Math.min(3, (hall.to - hall.from) / 4);
            double u = Math.clamp(hall.u(landing), hall.from + margin, hall.to - margin);
            List<Point> sides =
                    hall.platforms.stream()
                            .filter(MetroStations::publicUse)
                            .map(p -> hall.at(u, hall.v(MetroStationHall.centre(p.line()))))
                            .sorted(Comparator.comparingDouble(p -> p.distance(landing)))
                            .toList();
            double along = u < (hall.from + hall.to) / 2 ? 1 : -1;
            double descent = Math.max(8, (hall.hallY - hall.railY - 1) * 2.45);
            Point previous = landing;
            for (Point side : sides) {
                add(previous, side, hall.hallY, hall.hallY, 1.75, false);
                double v = hall.v(side);
                Point stairTop = hall.at(u + along * 3, v);
                Point stairFoot =
                        hall.at(
                                Math.clamp(u + along * (3 + descent), hall.from + 1, hall.to - 1),
                                v);
                add(side, stairTop, hall.hallY, hall.hallY, 1.5, false);
                add(stairTop, stairFoot, hall.hallY, hall.railY + 1, 1.4, true);
                previous = side;
            }
        }
    }

    /**
     * A short mapped stair can end before the full storey change. Continue its descent through the
     * adjoining landing.
     */
    private void fitStairLandings(List<Feature> paths, Map<Point, Integer> heights) {
        for (Feature path : paths) {
            for (Point point : path.line()) heights.putIfAbsent(point, hall.hallY);
        }
        boolean changed;
        do {
            changed = false;
            for (Feature path : paths) {
                for (int i = 1; i < path.line().size(); i++) {
                    Point a = path.line().get(i - 1), b = path.line().get(i);
                    int limit =
                            (int)
                                    Math.floor(
                                            0.65
                                                    * Math.max(
                                                            Math.abs(
                                                                    Math.round(a.x())
                                                                            - Math.round(b.x())),
                                                            Math.abs(
                                                                    Math.round(a.z())
                                                                            - Math.round(b.z()))));
                    int first = heights.get(a), second = heights.get(b);
                    if (Math.abs(first - second) > limit) {
                        heights.put(first < second ? a : b, Math.max(first, second) - limit);
                        changed = true;
                    }
                }
            }
        } while (changed);
    }

    private static boolean steps(Feature f) {
        return f.tag("highway").equals("steps");
    }

    private static boolean below(Feature f) {
        return f.tagged("tunnel")
                || MetroStations.level(f, 0) < 0
                || f.tag("location").equals("underground")
                || f.tagged("indoor");
    }

    private static Feature nearestEntrance(List<Feature> entrances, Point p) {
        return entrances.stream()
                .min(Comparator.comparingDouble(e -> e.line().getFirst().distance(p)))
                .orElse(null);
    }

    private void add(Point a, Point b, int ya, int yb, double radius, boolean steps) {
        if (a.distance(b) > 0.15) runs.add(new Run(a, b, ya, yb, radius, steps));
    }

    /**
     * Where the stop area links a platform but its last stair has no way, connect on the same side
     * of the tracks.
     */
    private void connect(Feature platform, List<Point> corridor, Map<Point, Integer> heights) {
        double bottom = Double.POSITIVE_INFINITY, top = Double.NEGATIVE_INFINITY;
        for (Point p : platform.line()) {
            bottom = Math.min(bottom, hall.u(p));
            top = Math.max(top, hall.u(p));
        }
        double v = hall.v(MetroStationHall.centre(platform.line())),
                middle = (hall.left + hall.right) / 2;
        Point start = null, end = null;
        double best = Double.POSITIVE_INFINITY;
        for (Point p : corridor) {
            int y = heights.getOrDefault(p, hall.hallY);
            double run =
                    Math.min((top - bottom) / 2, Math.max(3, Math.abs(y - hall.railY - 1) * 1.75));
            double u = Math.clamp(hall.u(p), bottom + run, Math.max(bottom + run, top - run));
            Point target = hall.at(u, v);
            if (p.distance(target) < Math.abs(y - hall.railY - 1) * 1.5) {
                double offset = hall.u(p) < (bottom + top) / 2 ? run : -run;
                target =
                        hall.at(
                                Math.clamp(u + offset, bottom + 1, Math.max(top - 1, bottom + 1)),
                                v);
            }
            double penalty = (hall.v(p) - middle) * (v - middle) < 0 ? 22 : 0;
            double score = penalty + p.distance(target);
            if (score < best) {
                best = score;
                start = p;
                end = target;
            }
        }
        if (start != null && start.distance(end) < 65)
            add(start, end, heights.getOrDefault(start, hall.hallY), hall.railY + 1, 1.32, true);
    }

    void render() {
        var grid = new HashMap<Integer, List<Cell>>();
        for (Run r : runs) {
            double length = r.a.distance(r.b);
            Direction facing =
                    MetroStationHall.direction(
                            (r.b.x() - r.a.x()) * Integer.signum(r.yb - r.ya),
                            (r.b.z() - r.a.z()) * Integer.signum(r.yb - r.ya));
            for (var s : Raster.segments(List.of(r.a, r.b), plan.radius + r.radius + 1)) {
                var bounds = s.bounds(plan.radius, r.radius + 1);
                for (int z = bounds.minZ(); z <= bounds.maxZ(); z++)
                    for (int x = bounds.minX(); x <= bounds.maxX(); x++) {
                        double t = s.projection(x, z);
                        Point p = s.at(t);
                        double d = Math.hypot(x - p.x(), z - p.z());
                        if (d > r.radius + 0.9) continue;
                        double gradePosition = t;
                        if (r.steps && r.ya != r.yb) {
                            // Stair blocks face a cardinal direction. Use that same axis for the
                            // tread across its full width.
                            boolean alongX = facing.getStepX() != 0;
                            long start = Math.round(alongX ? r.a.x() : r.a.z());
                            long end = Math.round(alongX ? r.b.x() : r.b.z());
                            if (start != end)
                                gradePosition =
                                        Math.clamp(
                                                ((alongX ? x : z) - start) / (double) (end - start),
                                                0.0,
                                                1.0);
                        }
                        int floor = (int) Math.round(lerp(gradePosition, r.ya, r.yb));
                        var cell =
                                new Cell(
                                        floor,
                                        d,
                                        r.radius,
                                        length * t,
                                        facing,
                                        r.steps && r.ya != r.yb,
                                        r.steps);
                        var samples =
                                grid.computeIfAbsent(plan.index(x, z), key -> new ArrayList<>());
                        // Keep both levels at a true crossing; join overlapping edges of the same
                        // concourse.
                        boolean merged = false;
                        for (int j = 0; j < samples.size(); j++) {
                            Cell existing = samples.get(j);
                            if (Math.abs(existing.floor - floor) > 2) continue;
                            if (cell.edge() != existing.edge()
                                    ? !cell.edge()
                                    : d / r.radius < existing.distance / existing.radius)
                                samples.set(j, cell);
                            merged = true;
                            break;
                        }
                        if (!merged) samples.add(cell);
                    }
            }
        }
        grid.forEach(
                (i, samples) -> {
                    samples.sort(Comparator.comparingInt(Cell::floor));
                    for (Cell c : samples) renderCell(i, c);
                });
        entranceRailings(grid);
        for (Mouth mouth : mouths) entrance(mouth, grid);
        for (Feature gate : gates) ticketGate(gate);
    }

    private void entranceRailings(Map<Integer, List<Cell>> grid) {
        var railing = new HashSet<Integer>();
        for (var entry : grid.entrySet()) {
            int i = entry.getKey(),
                    x = i % plan.size - plan.radius,
                    z = i / plan.size - plan.radius;
            int ground = plan.ground[i];
            if (entry.getValue().stream()
                    .noneMatch(
                            c ->
                                    c.edge()
                                            && c.steps
                                            && ground - c.floor >= 1
                                            && ground - c.floor <= 4)) continue;
            Point point = new Point(x, z);
            boolean alongside =
                    mouths.stream()
                            .anyMatch(
                                    m -> {
                                        double d = m.point.distance(m.inward);
                                        double along =
                                                ((x - m.point.x()) * (m.inward.x() - m.point.x())
                                                                + (z - m.point.z())
                                                                        * (m.inward.z()
                                                                                - m.point.z()))
                                                        / Math.max(0.1, d);
                                        return m.point.distance(point) < 14 && along > 1.5;
                                    });
            if (alongside && MetroStations.block(plan, i, ground + 1).isAir()) railing.add(i);
        }
        // Stepped diagonal edges need a cardinal link so the copper bar mesh is continuous.
        var links = new HashSet<Integer>();
        for (int i : railing)
            for (int dx : new int[] {-1, 1}) {
                if (i % plan.size == 0
                        || i % plan.size == plan.size - 1
                        || !railing.contains(i + plan.size + dx)
                        || railing.contains(i + dx)
                        || railing.contains(i + plan.size)) continue;
                for (int j : new int[] {i + dx, i + plan.size}) {
                    if (grid.getOrDefault(j, List.of()).stream()
                            .anyMatch(c -> !c.edge() && c.floor > plan.ground[j] - 4)) continue;
                    if (MetroStations.block(plan, j, plan.ground[j] + 1).isAir()) {
                        links.add(j);
                        break;
                    }
                }
            }
        railing.addAll(links);
        for (int i : railing) {
            var bars =
                    Blocks.COPPER_BARS
                            .waxedOxidized()
                            .defaultBlockState()
                            .setValue(
                                    BlockStateProperties.WEST,
                                    i % plan.size > 0 && railing.contains(i - 1))
                            .setValue(
                                    BlockStateProperties.EAST,
                                    i % plan.size < plan.size - 1 && railing.contains(i + 1))
                            .setValue(BlockStateProperties.NORTH, railing.contains(i - plan.size))
                            .setValue(BlockStateProperties.SOUTH, railing.contains(i + plan.size));
            plan.put(i, plan.ground[i] + 1, bars);
        }
    }

    private void ticketGate(Feature gate) {
        Point node = gate.line().getFirst();
        Run passage = null;
        double nearest = 3;
        for (Run r : runs) {
            if (r.steps) continue;
            for (var seg : Raster.segments(List.of(r.a, r.b), plan.radius + 3)) {
                double distance = seg.at(seg.projection(node.x(), node.z())).distance(node);
                if (distance < nearest) {
                    nearest = distance;
                    passage = r;
                }
            }
        }
        if (passage == null) return;
        double length = passage.a.distance(passage.b);
        double nx = (passage.a.z() - passage.b.z()) / length,
                nz = (passage.b.x() - passage.a.x()) / length;
        for (int side : new int[] {-1, 1}) {
            int x = (int) Math.round(node.x() + side * 1.6 * nx),
                    z = (int) Math.round(node.z() + side * 1.6 * nz);
            if (!plan.contains(x, z)) continue;
            int i = plan.index(x, z), y = passage.ya + 1;
            if (!MetroStations.block(plan, i, y).isAir()) continue;
            plan.put(i, y, Blocks.IRON_BLOCK);
            plan.put(i, y + 1, Blocks.LIGHT_WEIGHTED_PRESSURE_PLATE);
        }
    }

    private void renderCell(int i, Cell c) {
        int x = i % plan.size - plan.radius, z = i / plan.size - plan.radius;
        int y = c.floor, ceiling = y + 4, terrain = plan.ground[i];
        boolean open = c.stairRun && ceiling >= terrain;
        boolean inVault = hall.distance(new Point(x, z)) < 0.01 && y < hall.railY + 4;
        int rail = MetroStations.railAt(plan, i, hall.railY);
        if (rail != Integer.MIN_VALUE && y < rail + 3) return;
        if (c.edge()) {
            if (inVault) return;
            if (open) {
                plan.fill(i, y, terrain, Blocks.SMOOTH_STONE);
            } else {
                plan.fill(i, y, ceiling, Blocks.QUARTZ_BRICKS);
                plan.put(i, y + 2, Blocks.GREEN_TERRACOTTA);
            }
        } else {
            if (!inVault && !open) {
                boolean light =
                        c.distance <= 0.8 && Math.floorMod((int) Math.floor(c.progress), 5) < 3;
                plan.put(i, ceiling, light ? Blocks.SEA_LANTERN : Blocks.SMOOTH_QUARTZ);
            }
            plan.fill(i, y + 1, open ? Math.max(terrain + 2, ceiling) : ceiling - 1, Blocks.AIR);
            if (c.steps) {
                plan.put(
                        i,
                        y,
                        Blocks.POLISHED_ANDESITE_STAIRS
                                .defaultBlockState()
                                .setValue(StairBlock.FACING, c.uphill));
            } else plan.put(i, y, Blocks.POLISHED_ANDESITE);
        }
    }

    private void entrance(Mouth mouth, Map<Integer, List<Cell>> grid) {
        double dx = mouth.inward.x() - mouth.point.x(), dz = mouth.inward.z() - mouth.point.z();
        double length = Math.hypot(dx, dz);
        if (length < 0.1 || mouth.label == null) return;
        for (int side : new int[] {1, -1}) {
            int x = (int) Math.round(mouth.point.x() - side * dz * 2.7 / length),
                    z = (int) Math.round(mouth.point.z() + side * dx * 2.7 / length);
            if (!plan.contains(x, z)) continue;
            int i = plan.index(x, z), ground = plan.ground[i];
            if (plan.water[i] != Integer.MIN_VALUE
                    || !MetroStations.block(plan, i, ground + 2).isAir()
                    || grid.getOrDefault(i, List.of()).stream()
                            .anyMatch(c -> !c.edge() && c.floor > ground - 4)) continue;
            plan.put(i, ground + 1, Blocks.WAXED_OXIDIZED_LIGHTNING_ROD);
            plan.put(i, ground + 2, Blocks.COPPER_BARS.waxedOxidized());
            plan.put(i, ground + 4, Blocks.YELLOW_CONCRETE);
            Direction out = MetroStationHall.direction(-dx, -dz);
            MetroStations.label(
                    plan,
                    x + out.getStepX(),
                    ground + 3,
                    z + out.getStepZ(),
                    out,
                    List.of("MÉTRO", hall.name, mouth.label.tag("name")),
                    Blocks.OXIDIZED_COPPER);
            break;
        }
    }
}
