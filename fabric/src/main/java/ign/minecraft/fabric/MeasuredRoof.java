package ign.minecraft.fabric;

import java.util.Arrays;
import net.minecraft.core.Direction;

/** A surface in world Y sampled only inside this building. Missing edge samples inherit a nearby valid return. */
final class MeasuredRoof {
    private static final int MISSING = Integer.MIN_VALUE;
    private final BuildingFootprint footprint;
    private final int[] tops;
    final int eaves;

    static MeasuredRoof sample(GenerationPlan plan, BuildingFootprint footprint, int base) {
        if (!plan.surface.available()) return null;
        int count = 0;
        int[] heights = new int[footprint.cells.size()];
        int[] tops = new int[footprint.capacity()];
        Arrays.fill(tops, MISSING);
        for (var cell : footprint.cells) {
            var kind = plan.surface.kindAt(cell.x(), cell.z());
            if (kind == SurfaceModel.Kind.VEGETATION || kind == SurfaceModel.Kind.LOW_VEGETATION) continue;
            double height = plan.surface.heightAt(cell.x(), cell.z());
            if (!Double.isFinite(height) || height < 2.2 || height > 650) continue;
            int y = plan.surveyGround(cell.index()) + (int) Math.round(height * plan.reliefScale);
            if (y < base + 2) continue;
            tops[footprint.localIndex(cell.x(), cell.z())] = Math.min(plan.ceiling, y);
            heights[count++] = Math.min(plan.ceiling, y);
        }
        if (count < Math.max(3, footprint.cells.size() / 3)) return null;
        Arrays.sort(heights, 0, count);
        int eaves = Math.max(base + 3, heights[count / 5] - 1);
        int[] filtered = tops.clone();
        int[] neighbors = new int[9];
        int[] frontier = new int[footprint.cells.size()];
        int tail = 0;
        for (var cell : footprint.cells) {
            int index = footprint.localIndex(cell.x(), cell.z());
            int samples = 0;
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    int x = cell.x() + dx, z = cell.z() + dz;
                    if (!footprint.contains(x, z)) continue;
                    int y = tops[footprint.localIndex(x, z)];
                    if (y != MISSING) neighbors[samples++] = y;
                }
            }
            if (samples >= 3) {
                Arrays.sort(neighbors, 0, samples);
                int median = neighbors[samples / 2];
                // At the footprint edge a return can hit the pavement instead of the roof.
                if (tops[index] == MISSING || cell.wall() && tops[index] < median - 2
                    || Math.abs(tops[index] - median) > 10) filtered[index] = median;
            }
            if (filtered[index] != MISSING) frontier[tail++] = index;
        }

        // Propagate within the mask only. A hole in the footprint remains a courtyard.
        if (tail == footprint.cells.size()) return new MeasuredRoof(footprint, filtered, eaves);
        for (int head = 0; head < tail; head++) {
            int index = frontier[head];
            int y = filtered[index];
            for (Direction side : Direction.Plane.HORIZONTAL) {
                int x = footprint.xAt(index) + side.getStepX(), z = footprint.zAt(index) + side.getStepZ();
                if (!footprint.contains(x, z)) continue;
                int at = footprint.localIndex(x, z);
                if (filtered[at] != MISSING) continue;
                filtered[at] = y;
                frontier[tail++] = at;
            }
        }
        return new MeasuredRoof(footprint, filtered, eaves);
    }

    private MeasuredRoof(BuildingFootprint footprint, int[] tops, int eaves) {
        this.footprint = footprint;
        this.tops = tops;
        this.eaves = eaves;
    }

    int at(int x, int z, int fallback) {
        if (!footprint.contains(x, z)) return fallback;
        int y = tops[footprint.localIndex(x, z)];
        return y == MISSING ? fallback : y;
    }
}
