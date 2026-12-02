package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import net.minecraft.world.level.block.Blocks;

final class WaterRaster {
    private static final int EMPTY = Integer.MIN_VALUE;

    static void render(GenerationPlan plan, List<Water> shapes) {
        BitSet surveyed = new BitSet(plan.ground.length);
        BitSet protectedIslands = new BitSet(plan.ground.length);
        for (Water shape : shapes) {
            if (isSurveyed(shape)) {
                BitSet outer = mask(shape.feature().line(), List.of(), plan.radius);
                BitSet wet = mask(shape.feature().line(), shape.holes(), plan.radius);
                surveyed.or(wet);
                outer.andNot(wet);
                protectedIslands.or(outer);
                level(plan, wet);
            }
        }
        BitSet polygons = (BitSet) surveyed.clone();
        for (Water shape : shapes) {
            if (shape.polygon() && !isSurveyed(shape)) {
                BitSet wet = mask(shape.feature().line(), shape.holes(), plan.radius);
                if (wet.intersects(surveyed)) continue;
                wet.andNot(protectedIslands);
                level(plan, wet);
                polygons.or(wet);
                BitSet islands = mask(shape.feature().line(), List.of(), plan.radius);
                // Only enclosed holes are protected against independently mapped stream centrelines.
                islands.andNot(wet);
                protectedIslands.or(islands);
            }
        }
        for (Water shape : shapes) {
            if (!shape.polygon() && !shape.feature().tagged("tunnel")
                && !"underground".equals(shape.feature().tag("location"))) {
                channel(plan, shape.feature(), polygons, protectedIslands);
            }
        }

        // L1 distance to land gives a gently shelving gravel bed on both banks.
        byte[] depth = plan.waterDepth;
        for (int i = 0; i < depth.length; i++) {
            if (plan.water[i] == EMPTY) continue;
            int north = i < plan.size ? 6 : depth[i - plan.size];
            int west = i % plan.size == 0 ? 6 : depth[i - 1];
            depth[i] = (byte) Math.min(6, 1 + Math.min(north, west));
        }
        for (int i = depth.length - 1; i >= 0; i--) {
            if (plan.water[i] == EMPTY) {
                containAtBank(plan, i);
                continue;
            }
            int south = i + plan.size >= depth.length ? 6 : depth[i + plan.size];
            int east = i % plan.size == plan.size - 1 ? 6 : depth[i + 1];
            depth[i] = (byte) Math.min(depth[i], 1 + Math.min(south, east));
            int y = plan.water[i];
            int bed = y - depth[i];
            plan.fill(i, y + 1, plan.ground[i], Blocks.AIR);
            plan.fill(i, plan.ground[i], bed - 1, Blocks.STONE);
            plan.put(i, bed, depth[i] < 3 ? Blocks.GRAVEL : Blocks.CLAY);
            plan.fill(i, bed + 1, y, Blocks.WATER);
            plan.ground[i] = y;
        }
    }

    private static void containAtBank(GenerationPlan plan, int i) {
        int y = plan.ground[i];
        int bank = y;
        if (i % plan.size > 0) bank = Math.max(bank, plan.water[i - 1]);
        if (i % plan.size < plan.size - 1) bank = Math.max(bank, plan.water[i + 1]);
        if (i >= plan.size) bank = Math.max(bank, plan.water[i - plan.size]);
        if (i + plan.size < plan.ground.length) bank = Math.max(bank, plan.water[i + plan.size]);
        if (bank > y) {
            var surface = plan.state(plan.columns[i][y - plan.bottom]);
            plan.fill(i, y, bank - 1, Blocks.GRAVEL);
            plan.put(i, bank, surface);
            plan.ground[i] = bank;
        }
    }

    private static boolean isSurveyed(Water shape) {
        return shape.polygon() && "IGN BD TOPO".equals(shape.feature().tag("source"));
    }

    private static void level(GenerationPlan plan, BitSet mask) {
        int count = mask.cardinality();
        if (count == 0) return;
        int[] heights = new int[count];
        int n = 0;
        for (int i = mask.nextSetBit(0); i >= 0; i = mask.nextSetBit(i + 1)) {
            heights[n++] = plan.ground[i];
        }
        Arrays.sort(heights);
        // Wide water bodies are planar at this scale. The lower quartile rejects bridge
        // and bank returns. A steep reach keeps its longitudinal relief.
        int surface = heights[count / 4];
        boolean steep = heights[count * 4 / 5] - heights[count / 5] > 4;
        for (int i = mask.nextSetBit(0); i >= 0; i = mask.nextSetBit(i + 1)) {
            plan.water[i] = steep ? plan.ground[i] : surface;
        }
    }

    private static void channel(GenerationPlan plan, Feature channel, BitSet polygons, BitSet islands) {
        double width = channel.numeric("width", "stream".equals(channel.tag("waterway")) ? 2 : 5, 1, 200);
        double radius = width / 2;
        for (var segment : Raster.segments(channel.line(), plan.radius + radius)) {
            var bounds = segment.bounds(plan.radius, radius);
            for (int z = bounds.minZ(); z <= bounds.maxZ(); z++) {
                for (int x = bounds.minX(); x <= bounds.maxX(); x++) {
                    int i = plan.index(x, z);
                    if (polygons.get(i) || islands.get(i)) continue;
                    Point nearest = segment.at(segment.projection(x, z));
                    if (Math.hypot(x - nearest.x(), z - nearest.z()) > radius) continue;
                    int cx = (int) Math.round(nearest.x());
                    int cz = (int) Math.round(nearest.z());
                    if (plan.contains(cx, cz) && polygons.get(plan.index(cx, cz))) continue;
                    plan.water[i] = plan.groundAt(nearest.x(), nearest.z());
                }
            }
        }
    }

    // Scanline intersections use the same half-open edge rule as Raster.inside.
    static BitSet mask(List<Point> outer, List<List<Point>> holes, int radius) {
        int size = 2 * radius + 1;
        BitSet mask = new BitSet(size * size);
        var bounds = Raster.bounds(outer, radius);
        List<List<Point>> rings = new ArrayList<>(holes.size() + 1);
        rings.add(outer);
        rings.addAll(holes);
        double[] hits = new double[rings.stream().mapToInt(List::size).sum()];
        for (int z = bounds.minZ(); z <= bounds.maxZ(); z++) {
            int n = 0;
            for (var ring : rings) {
                for (int i = 1; i < ring.size(); i++) {
                    var a = ring.get(i - 1);
                    var b = ring.get(i);
                    if ((a.z() > z) != (b.z() > z)) {
                        hits[n++] = a.x() + (b.x() - a.x()) * (z - a.z()) / (b.z() - a.z());
                    }
                }
            }
            Arrays.sort(hits, 0, n);
            int row = (z + radius) * size;
            for (int j = 0; j + 1 < n; j += 2) {
                int left = Math.max(-radius, (int) Math.ceil(hits[j]));
                int right = Math.min(radius + 1, (int) Math.ceil(hits[j + 1]));
                if (left < right) mask.set(row + left + radius, row + right + radius);
            }
        }
        return mask;
    }

    private WaterRaster() {}
}
