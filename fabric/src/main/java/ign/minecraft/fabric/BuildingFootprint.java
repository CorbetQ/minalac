package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;

/** Uses metre coordinates along the mapped boundary for bays on diagonal and curved walls. */
final class BuildingFootprint {
    record Edge(Point a, double dx, double dz, double length, double start) {}
    record Front(double along, boolean corner) {}
    record Cell(int x, int z, int index, List<Direction> sides, Front front) {
        boolean wall() { return !sides.isEmpty(); }
    }

    private final Building building;
    private final List<Edge> edges = new ArrayList<>();
    private final Raster.Bounds bounds;
    private final int width;
    private final boolean[] mask;
    final List<Cell> cells = new ArrayList<>();

    BuildingFootprint(Building building, GenerationPlan plan, Transport transport, boolean clearance) {
        this.building = building;
        addRing(building.feature().line());
        building.holes().forEach(this::addRing);
        bounds = Raster.bounds(building.feature().line(), plan.radius);
        width = Math.max(0, bounds.maxX() - bounds.minX() + 1);
        mask = new boolean[width * Math.max(0, bounds.maxZ() - bounds.minZ() + 1)];
        for (int z = bounds.minZ(); z <= bounds.maxZ(); z++) {
            for (int x = bounds.minX(); x <= bounds.maxX(); x++) {
                mask[localIndex(x, z)] = (clearance || !transport.atSurface(plan.index(x, z))) && inside(x, z);
            }
        }
        for (int z = bounds.minZ(); z <= bounds.maxZ(); z++) {
            for (int x = bounds.minX(); x <= bounds.maxX(); x++) {
                if (!contains(x, z)) continue;
                List<Direction> sides = new ArrayList<>(2);
                for (Direction side : Direction.Plane.HORIZONTAL) {
                    int nx = x + side.getStepX(), nz = z + side.getStepZ();
                    if (plan.contains(nx, nz) ? !contains(nx, nz) : !inside(nx, nz)) sides.add(side);
                }
                cells.add(new Cell(x, z, plan.index(x, z), sides, sides.isEmpty() ? null : facadeAt(x, z)));
            }
        }
    }

    boolean contains(int x, int z) {
        return x >= bounds.minX() && x <= bounds.maxX() && z >= bounds.minZ() && z <= bounds.maxZ()
            && mask[localIndex(x, z)];
    }

    int localIndex(int x, int z) {
        return (z - bounds.minZ()) * width + x - bounds.minX();
    }

    int capacity() { return mask.length; }
    int xAt(int index) { return bounds.minX() + index % width; }
    int zAt(int index) { return bounds.minZ() + index / width; }

    private boolean inside(int x, int z) {
        if (!Raster.inside(building.feature().line(), x, z)) return false;
        for (var hole : building.holes()) if (Raster.inside(hole, x, z)) return false;
        return true;
    }

    private void addRing(List<Point> ring) {
        double length = 0;
        for (int i = 1; i < ring.size(); i++) {
            Point a = ring.get(i - 1), b = ring.get(i);
            double distance = a.distance(b);
            if (distance < 0.01) continue;
            edges.add(new Edge(a, (b.x() - a.x()) / distance, (b.z() - a.z()) / distance, distance, length));
            length += distance;
        }
    }

    private Front facadeAt(int x, int z) {
        double best = Double.POSITIVE_INFINITY;
        Front result = new Front(0, false);
        for (Edge edge : edges) {
            double px = x - edge.a().x(), pz = z - edge.a().z();
            double along = Math.clamp(px * edge.dx() + pz * edge.dz(), 0, edge.length());
            double dx = px - along * edge.dx(), dz = pz - along * edge.dz();
            double distance = dx * dx + dz * dz;
            if (distance < best) {
                best = distance;
                // Do not mistake every staircase-shaped voxel on a diagonal wall for a corner.
                boolean end = edge.length() > 5 && Math.min(along, edge.length() - along) < 0.65;
                result = new Front(edge.start() + along, end);
            }
        }
        return result;
    }
}
