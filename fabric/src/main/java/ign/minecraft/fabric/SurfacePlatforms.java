package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.WallSignBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Passenger surfaces use the adjacent running rail as their vertical datum, including on bridges.
 */
final class SurfacePlatforms {
    private record Platform(Feature feature, boolean tram, int layer, Raster.Segment axis) {}

    private record Rail(int x, int z, int y, int squared) {}

    private record Seat(int x, int z, Rail rail, double station, int height) {}

    private final GenerationPlan plan;
    private final List<Feature> stops;
    private final List<Platform> platforms = new ArrayList<>();
    private final Map<Long, Platform> shelters = new HashMap<>();
    private final Set<Platform> coveredStops = new java.util.HashSet<>();
    private final List<Feature> roofs;
    private final List<Feature> entranceWalks;
    private final List<Raster.Segment> bridgeWalks;
    private final List<Feature> bridges;

    SurfacePlatforms(GenerationPlan plan, List<Feature> features) {
        this.plan = plan;
        Set<Point> doors = new java.util.HashSet<>();
        features.stream()
                .filter(
                        f ->
                                f.line().size() == 1
                                        && f.tag("railway").equals("train_station_entrance")
                                        && !Set.of("no", "private").contains(f.tag("access")))
                .forEach(f -> doors.add(f.line().getFirst()));
        entranceWalks =
                features.stream()
                        .filter(
                                f ->
                                        f.tag("highway").equals("footway")
                                                && f.line().size() >= 2
                                                && !Set.of("private", "no")
                                                        .contains(f.tag("access"))
                                                && Raster.length(f.line()) <= 25
                                                && (doors.contains(f.line().getFirst())
                                                        || doors.contains(f.line().getLast())))
                        .map(
                                f -> {
                                    if (doors.contains(f.line().getFirst())) return f;
                                    return new Feature(f.id(), f.tags(), f.line().reversed());
                                })
                        .toList();
        bridges = features.stream().filter(TransportSurfaces::isBridgeOutline).toList();
        bridgeWalks =
                features.stream()
                        .filter(
                                f ->
                                        f.tagged("bridge")
                                                && f.tag("highway").equals("footway")
                                                && !Set.of("no", "private")
                                                        .contains(f.tag("access"))
                                                && !f.tag("foot").equals("no"))
                        .flatMap(f -> Raster.segments(f.line(), plan.radius + 10).stream())
                        .toList();
        stops =
                features.stream()
                        .filter(
                                f ->
                                        f.line().size() == 1
                                                && (f.tag("railway").equals("tram_stop")
                                                        || f.tag("public_transport")
                                                                        .equals("stop_position")
                                                                && (f.tagged("train")
                                                                        || f.tagged("tram"))))
                        .toList();
        roofs =
                features.stream()
                        .filter(
                                f ->
                                        TransportSurfaces.closed(f)
                                                && (f.tag("building").equals("roof")
                                                        || f.tag("building:part").equals("roof")
                                                        || f.tag("amenity").equals("shelter")))
                        .toList();
        var tramLines =
                features.stream()
                        .filter(f -> Set.of("tram", "light_rail").contains(f.tag("railway")))
                        .flatMap(f -> Raster.segments(f.line(), plan.radius + 10).stream())
                        .toList();
        for (Feature f : features) {
            if (!TransportSurfaces.isPlatform(f)
                    || f.line().size() < 2
                    || MetroStations.buriedPlatform(f)
                    || f.tagged("bus")
                            && !f.tagged("tram")
                            && !f.tagged("train")
                            && !f.tagged("railway")) continue;
            var axis =
                    Raster.segments(f.line(), plan.radius + 8).stream()
                            .max(Comparator.comparingDouble(Raster.Segment::length))
                            .orElse(null);
            if (axis == null) continue;
            Point mid = axis.at((axis.clipStart() + axis.clipEnd()) / 2);
            boolean tram =
                    f.tagged("tram")
                            || !f.tagged("train")
                                    && !f.tag("railway").equals("platform")
                                    && tramLines.stream().anyMatch(s -> distance(mid, s) <= 8);
            if (!tram && !f.tagged("railway") && !f.tagged("train")) continue;
            int layer = f.numeric("layer", f.tagged("bridge") ? 1 : 0, -3, 3);
            if (f.tag("level").equals("0") && !f.tagged("tunnel")) layer = Math.max(0, layer);
            platforms.add(new Platform(f, tram, layer, axis));
        }
        // A mapped roof takes precedence over a shelter inferred from the platform's shelter=yes
        // tag.
        for (Feature roof : roofs) {
            var line = roof.line().subList(1, roof.line().size());
            double x = line.stream().mapToDouble(Point::x).average().orElseThrow();
            double z = line.stream().mapToDouble(Point::z).average().orElseThrow();
            Point centre = new Point(x, z);
            Platform nearest = null;
            double best = 6;
            for (var p : platforms) {
                String target = roof.tag("minalac:platform:way");
                if (!target.isEmpty() && !target.equals(Long.toString(p.feature.id()))) continue;
                if (p.layer > 0 && roof.tag("level").equals("0")) continue;
                double d = distance(centre, p.axis);
                if (p.tram) {
                    if (line.stream().anyMatch(v -> v.distance(centre) > 22)) continue;
                } else {
                    if (!roof.tag("amenity").equals("shelter")
                            || !TransportSurfaces.closed(p.feature)) continue;
                    if (TransportSurfaces.inside(p.feature, x, z)
                            || roofSharesPlatform(roof, p.feature)) d = 0;
                    else continue;
                }
                if (d < best) {
                    best = d;
                    nearest = p;
                }
            }
            if (nearest != null) shelters.put(roof.id(), nearest);
        }
        coveredStops.addAll(shelters.values());
        for (var p : platforms) {
            if (!p.tram || p.feature.tag("name").isEmpty() || Raster.length(p.feature.line()) > 10) continue;
            // A bridge boundary can split a boarding edge. A short adjoining piece of the same
            // named stop does not need another inferred roof next to its mapped shelter.
            for (var covered : shelters.values()) {
                if (!covered.tram || !covered.feature.tag("name").equals(p.feature.tag("name"))) continue;
                var line = p.feature.line();
                var other = covered.feature.line();
                if (other.contains(line.getFirst()) || other.contains(line.getLast())) coveredStops.add(p);
            }
        }
    }

    static boolean metadata(Feature f) {
        return f.tag("building").equals("roof")
                || f.tag("building:part").equals("roof")
                || f.tag("amenity").equals("shelter")
                || f.tagged("indoor") && !f.tagged("railway")
                || f.tag("highway").equals("corridor");
    }

    boolean hasShelter(Feature f) {
        return shelters.containsKey(f.id());
    }

    void reserveRoofs(TransportSurfaces surfaces) {
        for (Feature roof : roofs) {
            if (hasShelter(roof)) surfaces.paint(roof, (x, z) -> surfaces.mark(plan.index(x, z)));
        }
    }

    private static double distance(Point p, Raster.Segment s) {
        return s.at(s.projection(p.x(), p.z())).distance(p);
    }

    private Rail nearest(Transport t, int x, int z, Platform p) {
        Rail best = null;
        for (int dz = -6; dz <= 6; dz++)
            for (int dx = -6; dx <= 6; dx++) {
                int sq = dx * dx + dz * dz;
                if (sq > 36 || best != null && sq >= best.squared || !plan.contains(x + dx, z + dz))
                    continue;
                int y = t.railBed(x + dx, z + dz, p.tram, p.layer);
                if (y != Integer.MIN_VALUE) best = new Rail(x + dx, z + dz, y, sq);
            }
        return best;
    }

    void render(Transport t, TransportSurfaces surfaces) {
        for (Platform p : platforms) {
            Map<Integer, Seat> deck = new HashMap<>();
            if (p.tram && p.layer > 0) {
                connectBridgeWalk(t, p);
            }
            surfaces.paint(p.feature, (x, z) -> pave(t, p, x, z, deck));
            if (deck.isEmpty()) continue;
            List<Seat> points =
                    deck.values().stream()
                            .sorted(
                                    Comparator.comparingDouble(Seat::station)
                                            .thenComparingInt(Seat::x)
                                            .thenComparingInt(Seat::z))
                            .toList();
            double lo = points.getFirst().station, hi = points.getLast().station;
            if (hi - lo < 9) continue;
            // Space a small number of fittings along tall station platforms. Keep a clear boarding
            // edge.
            int groups = p.tram ? 1 : Math.max(1, (int) Math.ceil((hi - lo) / 75));
            for (int k = 0; k < groups; k++) {
                double target = lerp((k + 0.5) / groups, lo, hi);
                Seat seat =
                        points.stream()
                                .filter(
                                        s ->
                                                s.rail.squared >= 4
                                                        && clear(s.x, s.z, s.height + 2, 2))
                                .min(
                                        Comparator.comparingDouble(
                                                s ->
                                                        Math.abs(s.station - target)
                                                                + 3.0 / Math.sqrt(s.rail.squared)))
                                .orElse(null);
                if (seat == null) continue;
                Direction facing = facingRail(seat);
                boolean enclosed = overhead(seat.x, seat.z, seat.height + 3, 5);
                if (p.tram
                        && p.feature.tagged("shelter")
                        && !coveredStops.contains(p)
                        && !enclosed) canopy(t, p, seat, deck, facing);
                sign(p, seat, facing);
                Seat bench =
                        points.stream()
                                .filter(
                                        s ->
                                                s.rail.squared >= 4
                                                        && clear(s.x, s.z, s.height + 1, 3)
                                                        && Math.hypot(s.x - seat.x, s.z - seat.z)
                                                                >= 2.5
                                                        && Math.abs(s.station - seat.station) < 6)
                                .min(
                                        Comparator.comparingDouble(
                                                s -> Math.abs(s.station - seat.station - 4)))
                                .orElse(null);
                if (bench != null && p.feature.tagged("bench")) {
                    plan.put(plan.index(bench.x, bench.z), bench.height + 1, Blocks.SMOOTH_STONE);
                    plan.put(
                            plan.index(bench.x, bench.z),
                            bench.height + 2,
                            Blocks.SPRUCE_STAIRS
                                    .defaultBlockState()
                                    .setValue(StairBlock.FACING, facingRail(bench).getOpposite()));
                }
            }
        }
        for (Feature roof : roofs) {
            Platform p = shelters.get(roof.id());
            if (p != null) mappedRoof(t, p, roof, surfaces);
        }
    }

    private boolean roofSharesPlatform(Feature roof, Feature platform) {
        var b = Raster.bounds(roof.line(), plan.radius);
        int checked = 0, matched = 0;
        for (int z = b.minZ(); z <= b.maxZ(); z += 3)
            for (int x = b.minX(); x <= b.maxX(); x += 3) {
                if (TransportSurfaces.inside(roof, x, z)) {
                    checked++;
                    if (TransportSurfaces.inside(platform, x, z)) matched++;
                }
            }
        return checked >= 3 && matched * 2 > checked;
    }

    void connectStationDoors(Transport t) {
        for (Platform p : platforms) if (p.tram && p.layer > 0) stationEntrance(t, p);
    }

    private void stationEntrance(Transport t, Platform p) {
        if (p.layer <= 0 || !p.tram) return;
        for (Feature walk : entranceWalks) {
            Point door = walk.line().getFirst(), tip = walk.line().getLast();
            Raster.Segment edge =
                    Raster.segments(p.feature.line(), plan.radius).stream()
                            .min(Comparator.comparingDouble(s -> distance(tip, s)))
                            .orElse(null);
            if (edge == null) continue;
            Point target = edge.at(edge.projection(tip.x(), tip.z()));
            if (tip.distance(target) > 8 || door.distance(target) > 23 || door.distance(target) < 3)
                continue;
            Rail rail = nearest(t, (int) Math.round(target.x()), (int) Math.round(target.z()), p);
            if (rail == null
                    || (tip.x() - target.x()) * (target.x() - rail.x)
                                    + (tip.z() - target.z()) * (target.z() - rail.z)
                            <= 0) continue;
            int dx = (int) Math.round(door.x()), dz = (int) Math.round(door.z());
            if (!plan.contains(dx, dz)) continue;
            int index = plan.index(dx, dz), start = 0, goal = rail.y * 2 + 3;
            for (int y = rail.y - 2; y <= rail.y + 4; y++) {
                var floor = at(index, y);
                if (floor.isAir() || !clear(dx, dz, y + 1, 2)) continue;
                int height = 2 * (y + 1);
                if (floor.getBlock() instanceof SlabBlock
                        && floor.getValue(SlabBlock.TYPE)
                                == net.minecraft.world.level.block.state.properties.SlabType.BOTTOM)
                    height--;
                if (start == 0 || Math.abs(height - goal) < Math.abs(start - goal)) start = height;
            }
            if (start == 0 || Math.abs(start - goal) > 7) continue;
            var path = new ArrayList<>(walk.line());
            path.add(target);
            double length = Raster.length(path);
            for (var seg : Raster.segments(path, plan.radius)) {
                var bounds = seg.bounds(plan.radius, 1.3);
                for (int z = bounds.minZ(); z <= bounds.maxZ(); z++)
                    for (int x = bounds.minX(); x <= bounds.maxX(); x++) {
                        double u = seg.projection(x, z);
                        if (seg.at(u).distance(new Point(x, z)) > 1.3
                                || t.railBed(x, z, true, p.layer) != Integer.MIN_VALUE) continue;
                        double progress = seg.offset() + u * seg.length();
                        if (progress < 0.7) continue;
                        int feet = (int) Math.round(lerp(progress / length, start, goal));
                        int y = Math.floorDiv(feet - 1, 2), i = plan.index(x, z);
                        plan.fill(i, y + 1, y + 3, Blocks.AIR);
                        plan.put(i, y - 1, Blocks.STONE_BRICKS);
                        plan.put(
                                i,
                                y,
                                feet % 2 == 0
                                        ? Blocks.SMOOTH_STONE
                                        : Blocks.POLISHED_ANDESITE_SLAB);
                    }
            }
        }
    }

    private void connectBridgeWalk(Transport t, Platform platform) {
        // On a common deck, the public footway behind the platform and the platform edge
        // enclose one pedestrian surface. Keep structures and train lines underneath it.
        for (var edge : Raster.segments(platform.feature.line(), plan.radius)) {
            for (var walk : bridgeWalks) {
                double cosine =
                        ((walk.b().x() - walk.a().x()) * (edge.b().x() - edge.a().x())
                                        + (walk.b().z() - walk.a().z())
                                                * (edge.b().z() - edge.a().z()))
                                / (walk.length() * edge.length());
                if (Math.abs(cosine) < 0.9) continue;
                int count =
                        Math.max(
                                1,
                                (int)
                                        Math.ceil(
                                                2
                                                        * edge.length()
                                                        * (edge.clipEnd() - edge.clipStart())));
                for (int j = 0; j <= count; j++) {
                    Point front =
                            edge.at(lerp(j / (double) count, edge.clipStart(), edge.clipEnd()));
                    Point back = walk.at(walk.projection(front.x(), front.z()));
                    double gap = front.distance(back);
                    if (gap < 1 || gap > 9) continue;
                    int fx = (int) Math.round(front.x()), fz = (int) Math.round(front.z());
                    Rail rail = nearest(t, fx, fz, platform);
                    if (rail == null
                            || (front.x() - rail.x) * (back.x() - front.x())
                                            + (front.z() - rail.z) * (back.z() - front.z())
                                    <= 0) continue;
                    for (int k = 0; k <= Math.ceil(2 * gap); k++) {
                        double n = Math.min(1, k / (2 * gap));
                        int x = (int) Math.round(lerp(n, front.x(), back.x())),
                                z = (int) Math.round(lerp(n, front.z(), back.z()));
                        if (!plan.contains(x, z)
                                || bridges.stream()
                                        .noneMatch(b -> TransportSurfaces.inside(b, x, z)))
                            continue;
                        int i = plan.index(x, z), y = rail.y;
                        if (t.railBed(x, z, true, platform.layer) != Integer.MIN_VALUE) continue;
                        plan.fill(i, y + 1, y + 3, Blocks.AIR);
                        plan.put(i, y, Blocks.STONE_BRICKS);
                        plan.put(i, y + 1, Blocks.POLISHED_ANDESITE_SLAB);
                    }
                }
            }
        }
    }

    private void pave(Transport t, Platform p, int x, int z, Map<Integer, Seat> deck) {
        Rail rail = nearest(t, x, z, p);
        if (rail == null || rail.squared == 0) return;
        int i = plan.index(x, z), y = rail.y;
        if (deck.containsKey(i) || plan.water[i] > y || !p.tram && !replaceable(i, y + 1)) return;
        if (p.layer == 0 && Math.abs(plan.ground[i] - y) > 2) return;
        if (p.tram) {
            // The mapped boarding strip is a walking surface, even where an underlying road
            // previously placed a fence or a higher layer of pavement in its clearance.
            if (at(i, y + 1).getBlock() instanceof net.minecraft.world.level.block.BaseRailBlock)
                return;
            plan.fill(i, y + 1, y + 3, Blocks.AIR);
        }
        if (p.layer > 0 && at(i, y - 1).isAir()) plan.put(i, y - 1, Blocks.SMOOTH_STONE);
        plan.put(i, y, Blocks.STONE_BRICKS);
        boolean tactile = rail.squared <= 5 && p.feature.tag("tactile_paving").equals("yes");
        plan.put(
                i,
                y + 1,
                tactile
                        ? Blocks.SMOOTH_SANDSTONE_SLAB
                        : rail.squared <= 5
                                ? Blocks.SMOOTH_STONE_SLAB
                                : Blocks.POLISHED_ANDESITE_SLAB);
        var a = p.axis;
        double station =
                ((x - a.a().x()) * (a.b().x() - a.a().x())
                                + (z - a.a().z()) * (a.b().z() - a.a().z()))
                        / a.length();
        deck.put(i, new Seat(x, z, rail, station, y));
    }

    private void sign(Platform p, Seat s, Direction facing) {
        Feature f = p.feature;
        var nearest =
                stops.stream()
                        .filter(
                                stop ->
                                        p.tram
                                                == (stop.tagged("tram")
                                                        || stop.tag("railway").equals("tram_stop")))
                        .filter(stop -> stop.line().getFirst().distance(new Point(s.x, s.z)) < 100)
                        .min(
                                Comparator.comparingDouble(
                                        stop ->
                                                stop.line()
                                                        .getFirst()
                                                        .distance(new Point(s.x, s.z))))
                        .orElse(null);
        String name = f.tag("name");
        if ((name.isBlank() || !p.tram && name.startsWith("Voie ")) && nearest != null)
            name = nearest.tag("name");
        String ref = f.tag("ref").replace(";", " / ");
        if (name.isBlank() && ref.isBlank()) return;
        int i = plan.index(s.x, s.z), y = s.height;
        plan.put(i, y + 1, Blocks.SMOOTH_STONE);
        plan.put(i, y + 2, Blocks.IRON_BARS);
        plan.put(i, y + 3, p.tram ? Blocks.DARK_PRISMARINE : Blocks.BLUE_CONCRETE);
        int x = s.x + facing.getStepX(), z = s.z + facing.getStepZ();
        if (!plan.contains(x, z) || x == s.rail.x && z == s.rail.z || !clear(x, z, y + 3, 1))
            return;
        plan.put(
                plan.index(x, z),
                y + 3,
                Blocks.BIRCH_WALL_SIGN.defaultBlockState().setValue(WallSignBlock.FACING, facing));
        String routes =
                nearest == null
                        ? ""
                        : String.join(
                                " / ",
                                java.util.Arrays.stream(nearest.tag("route_ref").split(";"))
                                        .map(str -> str.split("→")[0].strip())
                                        .filter(str -> str.length() <= 4 && !str.isEmpty())
                                        .distinct()
                                        .toList());
        plan.roadLabels.add(
                new RoadFurniture.Label(
                        new BlockPos(x, y + 3, z),
                        List.of(
                                p.tram ? "TRAM " + routes : "GARE",
                                name,
                                ref.isBlank() ? "" : "Voie " + ref)));
    }

    private void canopy(
            Transport t, Platform p, Seat s, Map<Integer, Seat> deck, Direction facing) {
        Direction side = facing.getClockWise();
        for (int d = -3; d <= 3; d++)
            for (int n = 0; n <= 1; n++) {
                int x = s.x + d * side.getStepX() - n * facing.getStepX(),
                        z = s.z + d * side.getStepZ() - n * facing.getStepZ();
                if (!plan.contains(x, z)
                        || !deck.containsKey(plan.index(x, z))
                        || !clear(x, z, s.height + 3, 3)) continue;
                int i = plan.index(x, z);
                plan.put(i, s.height + 5, Blocks.SMOOTH_STONE_SLAB);
                if (n == 1
                        && Math.abs(d) == 3
                        && t.railBed(x, z, p.tram, p.layer) == Integer.MIN_VALUE)
                    plan.fill(i, s.height + 2, s.height + 4, Blocks.IRON_BARS);
                else if (n == 1 && d % 2 == 0)
                    plan.put(i, s.height + 3, Blocks.LIGHT_GRAY_STAINED_GLASS);
            }
    }

    private void mappedRoof(Transport t, Platform p, Feature roof, TransportSurfaces surfaces) {
        var cells = new ArrayList<Seat>();
        surfaces.paint(
                roof,
                (x, z) -> {
                    Rail rail = nearest(t, x, z, p);
                    if (rail == null || rail.squared < 1) return;
                    int i = plan.index(x, z), y = rail.y;
                    if (t.railBed(x, z, p.tram, p.layer) != Integer.MIN_VALUE
                            || !clear(x, z, y + 5, 1)) return;
                    plan.put(
                            i,
                            y + 5,
                            p.tram ? Blocks.LIGHT_BLUE_STAINED_GLASS : Blocks.SMOOTH_STONE_SLAB);
                    if (!p.tram
                            && rail.squared >= 7
                            && Math.floorMod(x + z, 12) == 0
                            && clear(x, z, y + 4, 1)) {
                        plan.put(i, y + 4, Blocks.SEA_LANTERN);
                    }
                    double station =
                            ((x - p.axis.a().x()) * (p.axis.b().x() - p.axis.a().x())
                                            + (z - p.axis.a().z())
                                                    * (p.axis.b().z() - p.axis.a().z()))
                                    / p.axis.length();
                    if (rail.squared >= 7) cells.add(new Seat(x, z, rail, station, y));
                });
        if (cells.size() < 3) return;
        double lo = cells.stream().mapToDouble(Seat::station).min().orElseThrow(),
                hi = cells.stream().mapToDouble(Seat::station).max().orElseThrow();
        int spans = Math.max(1, (int) Math.ceil((hi - lo) / (p.tram ? 9 : 15)));
        for (int n = 0; n <= spans; n++) {
            double target = lerp((double) n / spans, lo + 1, hi - 1);
            Seat s =
                    cells.stream()
                            .min(
                                    Comparator.comparingDouble(
                                            c ->
                                                    Math.abs(c.station - target)
                                                            - 0.07 * c.rail.squared))
                            .orElseThrow();
            if (clear(s.x, s.z, s.height + 2, 3)) {
                plan.put(plan.index(s.x, s.z), s.height + 1, Blocks.SMOOTH_STONE);
                plan.fill(
                        plan.index(s.x, s.z),
                        s.height + 2,
                        s.height + 4,
                        p.tram ? Blocks.IRON_BARS : Blocks.SMOOTH_QUARTZ);
            }
        }
    }

    private boolean clear(int x, int z, int y, int height) {
        int i = plan.index(x, z);
        for (int h = 0; h < height; h++) if (!replaceable(i, y + h)) return false;
        return true;
    }

    private boolean overhead(int x, int z, int y, int height) {
        for (int h = 0; h < height; h++) if (!at(plan.index(x, z), y + h).isAir()) return true;
        return false;
    }

    private boolean replaceable(int i, int y) {
        var state = at(i, y);
        return state.isAir()
                || state.getBlock() instanceof SlabBlock
                || state.is(Blocks.SHORT_GRASS)
                || state.is(Blocks.TALL_GRASS);
    }

    private BlockState at(int index, int y) {
        int row = y - plan.bottom;
        return row < 0 || row >= plan.columns[index].length
                ? Blocks.AIR.defaultBlockState()
                : plan.state(plan.columns[index][row]);
    }

    private static Direction facingRail(Seat s) {
        int dx = s.rail.x - s.x, dz = s.rail.z - s.z;
        if (Math.abs(dx) > Math.abs(dz)) return dx > 0 ? Direction.EAST : Direction.WEST;
        return dz > 0 ? Direction.SOUTH : Direction.NORTH;
    }
}
