package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.WallSignBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Public underground stations, their rail tubes and the mapped pedestrian network. */
final class MetroStations {
    private final GenerationPlan plan;
    private final List<Feature> rails;
    private final List<MetroStationHall> halls = new ArrayList<>();
    private final List<MetroAccess> accesses = new ArrayList<>();
    private final Set<Long> owned = new HashSet<>();

    MetroStations(GenerationPlan plan, List<Feature> features) {
        this.plan = plan;
        rails = features.stream().filter(MetroStations::buriedRail).toList();
        if (rails.isEmpty()) return;
        var platforms =
                features.stream()
                        .filter(MetroStations::buriedPlatform)
                        .filter(
                                f ->
                                        !f.line().isEmpty()
                                                && nearRail(MetroStationHall.centre(f.line()), 20))
                        .sorted(Comparator.comparingLong(Feature::id))
                        .toList();
        for (Feature platform : platforms) {
            var hall = halls.stream().filter(h -> h.compatible(platform)).findFirst().orElse(null);
            if (hall == null) halls.add(new MetroStationHall(plan, platform));
            else hall.add(platform);
        }
        var stations =
                features.stream()
                        .filter(
                                f ->
                                        f.line().size() == 1
                                                && f.tag("railway").equals("station")
                                                && (f.tag("station").equals("subway")
                                                        || f.tagged("subway"))
                                                && publicUse(f)
                                                && visible(f.line().getFirst(), 5))
                        .toList();
        for (Feature station : stations) {
            Point centre = station.line().getFirst();
            if (halls.stream().anyMatch(h -> h.centre().distance(centre) < 70)) continue;
            var fallback = MetroStationHall.infer(plan, station, rails);
            if (fallback != null) halls.add(fallback);
        }
        for (var hall : halls) hall.finish(rails, stations);
        var candidates =
                features.stream().filter(f -> f.line().size() >= 2 && pedestrian(f)).toList();
        for (var hall : halls) {
            var access = new MetroAccess(plan, hall, features, candidates, owned);
            accesses.add(access);
        }
    }

    static boolean acceptsNode(Map<String, String> t) {
        String railway = t.getOrDefault("railway", "");
        return railway.equals("subway_entrance")
                || (railway.equals("station") || railway.equals("stop"))
                        && ("subway".equals(t.get("station")) || "yes".equals(t.get("subway")))
                || Set.of("turnstile", "ticket_gate").contains(t.getOrDefault("barrier", ""))
                || "elevator".equals(t.get("highway")) && t.getOrDefault("level", "").contains("-");
    }

    static boolean acceptsWay(Map<String, String> t) {
        return "corridor".equals(t.get("indoor")) || "corridor".equals(t.get("highway"));
    }

    static boolean publicUse(Feature f) {
        return !Set.of("private", "no").contains(f.tag("access")) && !f.tag("foot").equals("no");
    }

    static boolean buriedRail(Feature f) {
        if (!f.tag("railway").equals("subway")
                || f.line().size() < 2
                || f.tagged("bridge")
                || f.tagged("cutting")
                || f.tag("tunnel").equals("no")
                || Set.of("surface", "overground", "overhead", "outdoor")
                        .contains(f.tag("location"))) return false;
        return f.tagged("tunnel")
                || f.tag("location").equals("underground")
                || level(f, 0) < 0
                || f.tag("level").isBlank() && f.tag("layer").isBlank();
    }

    /**
     * Reserve more bare-earth columns only for an underground railway with an actual depth/level
     * indication.
     */
    static int subsurfaceReserve(List<Feature> features, int radius) {
        int reserve = 21;
        for (Feature f : features) {
            if (f.line().isEmpty()
                    || !(buriedRail(f)
                            || buriedPlatform(f)
                            || (f.tag("station").equals("subway") || f.tagged("subway"))
                                    && Set.of("station", "stop").contains(f.tag("railway"))))
                continue;
            int storey = level(f, 0);
            if (storey >= 0 && f.tag("depth").isBlank()) continue;
            int depth = f.numeric("depth", 3 + 4 * Math.abs(storey), 5, 60);
            if (depth + 3 <= reserve) continue;
            var bounds = Raster.bounds(f.line(), radius);
            if (bounds.minX() <= bounds.maxX() && bounds.minZ() <= bounds.maxZ())
                reserve = depth + 3;
        }
        return reserve;
    }

    static boolean buriedPlatform(Feature f) {
        return TransportSurfaces.isPlatform(f)
                && (f.tag("location").equals("underground")
                        || f.tagged("tunnel")
                        || level(f, 0) < 0);
    }

    static int level(Feature f, int fallback) {
        return f.numeric("level", f.numeric("layer", fallback, -12, 12), -12, 12);
    }

    static boolean pedestrian(Feature f) {
        return Set.of("footway", "steps", "corridor", "pedestrian").contains(f.tag("highway"))
                || f.tag("indoor").equals("corridor");
    }

    boolean owns(Feature f) {
        return owned.contains(f.id()) && f.line().size() > 1;
    }

    private boolean visible(Point p, int margin) {
        return Math.abs(p.x()) <= plan.radius + margin && Math.abs(p.z()) <= plan.radius + margin;
    }

    private boolean nearRail(Point p, double distance) {
        for (Feature rail : rails) {
            for (var s : Raster.segments(rail.line(), plan.radius + distance)) {
                if (s.at(s.projection(p.x(), p.z())).distance(p) <= distance) return true;
            }
        }
        return false;
    }

    static int railY(GenerationPlan plan, Feature rail, Point location) {
        if (!buriedRail(rail)) return Integer.MIN_VALUE;
        return plan.metro.trackGrade(rail, location);
    }

    private int trackGrade(Feature rail, Point p) {
        int level = level(rail, -2);
        double depth = rail.numeric("depth", 3 + Math.abs(level) * 4, 5, 60);
        double fallback = plan.terrainY(p) - depth;
        MetroStationHall nearest = null;
        double distance = Double.POSITIVE_INFINITY;
        for (var hall : halls) {
            if (hall.level != level && !rail.tag("level").isEmpty()) continue;
            double d = hall.distance(p);
            if (d < distance) {
                distance = d;
                nearest = hall;
            }
        }
        if (nearest != null && distance <= 85) {
            double blend = Math.clamp((distance - 10) / 75, 0, 1);
            fallback = lerp(blend, nearest.railY, fallback);
        }
        return Math.max(plan.bottom + 2, (int) Math.round(fallback));
    }

    void render() {
        if (rails.isEmpty()) return;
        tubes();
        for (var hall : halls) hall.render();
        for (var access : accesses) access.render();
    }

    private record Bore(int floor, double distance, double width) {}

    private void tubes() {
        var levels = new HashMap<Integer, Bore[]>();
        for (Feature rail : rails) {
            var grid =
                    levels.computeIfAbsent(
                            level(rail, -2), ignored -> new Bore[plan.ground.length]);
            double width = rail.numeric("tracks", 1, 1, 6) > 1 ? 5.3 : 3.25;
            for (var s : Raster.segments(rail.line(), plan.radius + width + 1)) {
                var bounds = s.bounds(plan.radius, width + 1);
                for (int z = bounds.minZ(); z <= bounds.maxZ(); z++)
                    for (int x = bounds.minX(); x <= bounds.maxX(); x++) {
                        var p = s.at(s.projection(x, z));
                        double d = Math.hypot(x - p.x(), z - p.z());
                        int i = plan.index(x, z);
                        if (d > width + 0.9 || grid[i] != null && grid[i].distance < d) continue;
                        grid[i] = new Bore(trackGrade(rail, p), d, width);
                    }
            }
        }
        for (var grid : levels.values()) {
            for (int i = 0; i < grid.length; i++) {
                Bore c = grid[i];
                if (c == null) continue;
                int rail = railAt(plan, i, c.floor);
                int y = rail == Integer.MIN_VALUE ? c.floor : rail - 1;
                int roof = y + (c.distance <= c.width * 0.68 ? 5 : 4);
                if (c.distance > c.width && rail == Integer.MIN_VALUE) {
                    plan.fill(i, y, y + 4, Blocks.DEEPSLATE_BRICKS);
                } else {
                    if (rail == Integer.MIN_VALUE) plan.put(i, y, Blocks.ANDESITE);
                    plan.fill(
                            i, rail == Integer.MIN_VALUE ? y + 1 : rail + 1, roof - 1, Blocks.AIR);
                    plan.put(i, roof, Blocks.POLISHED_DEEPSLATE);
                }
            }
        }
    }

    static BlockState block(GenerationPlan p, int i, int y) {
        int row = y - p.bottom;
        return row >= 0 && row < p.columns[i].length
                ? p.state(p.columns[i][row])
                : Blocks.AIR.defaultBlockState();
    }

    static int railAt(GenerationPlan plan, int i, int approximate) {
        for (int y = approximate - 2; y <= approximate + 4; y++)
            if (block(plan, i, y).is(BlockTags.RAILS)) return y;
        return Integer.MIN_VALUE;
    }

    static void label(
            GenerationPlan p,
            int x,
            int y,
            int z,
            Direction face,
            List<String> lines,
            Block backing) {
        int sx = x - face.getStepX(), sz = z - face.getStepZ();
        if (!p.contains(x, z) || !p.contains(sx, sz)) return;
        p.put(p.index(sx, sz), y, backing);
        p.put(
                p.index(x, z),
                y,
                Blocks.BIRCH_WALL_SIGN.defaultBlockState().setValue(WallSignBlock.FACING, face));
        p.roadLabels.add(new RoadFurniture.Label(new BlockPos(x, y, z), lines));
    }
}
