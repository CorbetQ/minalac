package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;

/** An OSM level -1 passage with mapped climbs to the platforms of a surface railway station. */
final class StationPassages {
    static void render(GenerationPlan plan, Building building, List<Feature> features, int hallFloor) {
        for (Feature gallery : features) {
            if (!gallery.tag("indoor").equals("corridor") || !gallery.tag("level").equals("-1")
                || !TransportSurfaces.closed(gallery) || gallery.tag("access").equals("private"))
                continue;
            if (gallery.line().stream().noneMatch(p -> Raster.inside(building.feature().line(), p.x(), p.z())))
                continue;
            List<Feature> connections = new ArrayList<>();
            for (Feature access : features) {
                if (access.line().size() < 2 || !List.of("steps", "footway", "ramp").contains(access.tag("highway")))
                    continue;
                var levels = Arrays.asList(access.tag("level").split(";"));
                if (!levels.contains("-1") || !levels.contains("0")
                    || List.of("no", "private").contains(access.tag("access")))
                    continue;
                Point low = lowerEnd(access);
                if (within(gallery, low, 1.3)) connections.add(access);
            }
            // Avoid cutting unrelated cellars or subway mezzanines. The route must actually serve a surface platform.
            boolean servesPlatform = connections.stream()
                                         .map(StationPassages::upperEnd)
                                         .anyMatch(p
                                             -> features.stream().anyMatch(f
                                                 -> f.tag("railway").equals("platform") && !f.tag("tram").equals("yes")
                                                     && !f.tag("bus").equals("yes")
                                                     && !f.tag("location").equals("underground") && within(f, p, 2)));
            if (!servesPlatform) continue;
            build(plan, gallery, connections, hallFloor);
        }
    }

    private static Point lowerEnd(Feature path) {
        return path.tag("incline").equals("down") ? path.line().getLast() : path.line().getFirst();
    }

    private static Point upperEnd(Feature path) {
        return path.tag("incline").equals("down") ? path.line().getFirst() : path.line().getLast();
    }

    private static boolean within(Feature polygon, Point p, double tolerance) {
        if (Raster.inside(polygon.line(), p.x(), p.z())) return true;
        for (int i = 1; i < polygon.line().size(); i++) {
            Point a = polygon.line().get(i - 1), b = polygon.line().get(i);
            double dx = b.x() - a.x(), dz = b.z() - a.z(), len = dx * dx + dz * dz;
            if (len == 0) continue;
            double t = Math.clamp(((p.x() - a.x()) * dx + (p.z() - a.z()) * dz) / len, 0, 1);
            if (Math.hypot(p.x() - a.x() - t * dx, p.z() - a.z() - t * dz) <= tolerance) return true;
        }
        return false;
    }

    private static void build(GenerationPlan plan, Feature gallery, List<Feature> accesses, int hallFloor) {
        var b = Raster.bounds(gallery.line(), plan.radius);
        int floor = hallFloor - 5;
        for (int z = b.minZ(); z <= b.maxZ(); z++)
            for (int x = b.minX(); x <= b.maxX(); x++) {
                if (TransportSurfaces.inside(gallery, x, z)) floor = Math.min(floor, plan.groundAt(x, z) - 4);
            }
        if (floor <= plan.bottom) return;
        for (int z = b.minZ(); z <= b.maxZ(); z++)
            for (int x = b.minX(); x <= b.maxX(); x++) {
                if (!TransportSurfaces.inside(gallery, x, z)) continue;
                int i = plan.index(x, z);
                plan.put(i, floor, Blocks.POLISHED_ANDESITE);
                plan.fill(i, floor + 1, floor + 3, Blocks.AIR);
                plan.put(i, floor + 4, Math.floorMod(x + z, 9) == 0 ? Blocks.SEA_LANTERN : Blocks.SMOOTH_STONE);
                for (Direction side : Direction.Plane.HORIZONTAL) {
                    int nx = x + side.getStepX(), nz = z + side.getStepZ();
                    if (plan.contains(nx, nz) && !TransportSurfaces.inside(gallery, nx, nz)) {
                        plan.fill(plan.index(nx, nz), floor + 1, floor + 3, Blocks.SMOOTH_QUARTZ);
                    }
                }
            }
        for (Feature path : accesses) climb(plan, path, floor);
    }

    private static void climb(GenerationPlan plan, Feature path, int bottomFloor) {
        double length = Raster.length(path.line());
        if (length < 1) return;
        Point upper = upperEnd(path);
        if (!plan.contains((int) Math.round(upper.x()), (int) Math.round(upper.z()))) return;
        int ux = (int) Math.round(upper.x()), uz = (int) Math.round(upper.z());
        int ground = plan.groundAt(ux, uz);
        int upperFloor = ground;
        // A platform's finished floor can stand slightly above the DTM.
        int topIndex = plan.index(ux, uz);
        for (int y = ground; y <= ground + 2; y++) {
            var state = state(plan, topIndex, y);
            if (state.is(Blocks.SMOOTH_STONE) || state.is(Blocks.POLISHED_DIORITE)
                || state.is(Blocks.POLISHED_ANDESITE_SLAB) || state.is(Blocks.SMOOTH_STONE_SLAB))
                upperFloor = y;
        }
        int rise = upperFloor - bottomFloor;
        if (rise < 2 || rise > length + 2) return;
        boolean reversed = path.tag("incline").equals("down");
        for (var seg : Raster.segments(path.line(), plan.radius + 2)) {
            var b = seg.bounds(plan.radius, 1.65);
            double dx = seg.b().x() - seg.a().x(), dz = seg.b().z() - seg.a().z();
            Direction uphill = Math.abs(dx) > Math.abs(dz) ? (dx > 0 ? Direction.EAST : Direction.WEST)
                                                           : (dz > 0 ? Direction.SOUTH : Direction.NORTH);
            if (reversed) uphill = uphill.getOpposite();
            for (int z = b.minZ(); z <= b.maxZ(); z++)
                for (int x = b.minX(); x <= b.maxX(); x++) {
                    double t = seg.projection(x, z);
                    if (seg.at(t).distance(new Point(x, z)) > 1.55) continue;
                    int index = plan.index(x, z);
                    double fraction = (seg.offset() + t * seg.length()) / length;
                    if (reversed) fraction = 1 - fraction;
                    int y = bottomFloor + (int) Math.round(fraction * rise);
                    // Keep the entire ballast support around a live rail. Below tracks the gallery stays covered.
                    if (liveRail(plan, x, z, y + 3)) continue;
                    plan.fill(index, y + 1, y + 3, Blocks.AIR);
                    for (Direction side : Direction.Plane.HORIZONTAL) {
                        int nx = x + side.getStepX(), nz = z + side.getStepZ();
                        // The lower half of a stair also exposes part of the neighbouring face.
                        for (int h = y == bottomFloor ? y + 1 : y; h <= y + 3; h++)
                            faceTerrain(plan, nx, h, nz, Blocks.SMOOTH_QUARTZ);
                    }
                    faceTerrain(plan, x, y + 4, z, Blocks.SMOOTH_STONE);
                    // The last riser needs its half-height nose where it meets the level platform.
                    if (y == bottomFloor)
                        plan.put(index, y, Blocks.POLISHED_ANDESITE);
                    else
                        plan.put(index, y,
                            Blocks.SMOOTH_SANDSTONE_STAIRS.defaultBlockState().setValue(StairBlock.FACING, uphill));
                }
        }
    }

    private static void faceTerrain(GenerationPlan plan, int x, int y, int z, Block lining) {
        if (!plan.contains(x, z) || y >= plan.groundAt(x, z)) return;
        int i = plan.index(x, z);
        var existing = state(plan, i, y);
        if ((existing.is(Blocks.DIRT) || existing.is(Blocks.STONE)) && !liveRail(plan, x, z, y))
            plan.put(i, y, lining);
    }

    private static boolean liveRail(GenerationPlan plan, int x, int z, int clearTo) {
        if (!plan.contains(x, z)) return false;
        int i = plan.index(x, z), g = plan.ground[i];
        for (int y = g - 1; y <= g + 2; y++)
            if (state(plan, i, y).is(BlockTags.RAILS) && clearTo >= y - 1) return true;
        return false;
    }

    private static net.minecraft.world.level.block.state.BlockState state(GenerationPlan plan, int i, int y) {
        int row = y - plan.bottom;
        short[] col = plan.columns[i];
        return row < 0 || row >= col.length ? Blocks.AIR.defaultBlockState() : plan.state(col[row]);
    }

    private StationPassages() {}
}
