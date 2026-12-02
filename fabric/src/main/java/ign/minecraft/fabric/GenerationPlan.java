package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

final class GenerationPlan {
    final int radius;
    final int size;
    final int bottom;
    final int ceiling;
    final RegionalStyle style;
    final String source;
    final double reliefScale;
    final int[] ground;
    final int[] water;
    final int[] roadDeck;
    final short[][] columns;
    private final Map<BlockState, Short> indices = new HashMap<>();
    private final ArrayList<BlockState> palette = new ArrayList<>();

    static GenerationPlan create(Area area, MapData data, RegionalStyle style, int anchor, int minY, int maxY) {
        if (anchor < minY + 27 || anchor > maxY - 38) {
            throw new IllegalArgumentException("Choisis un point à au moins 27 blocs du bas et 38 blocs du haut du monde.");
        }
        var plan = new GenerationPlan(area, data, style, anchor, minY, maxY);
        plan.addWater(data.water());
        var transport = Transport.prepare(plan, data.transport());
        new Buildings(plan, transport).render(data.buildings());
        transport.render();
        return plan;
    }

    private GenerationPlan(Area area, MapData data, RegionalStyle style, int anchor, int minY, int maxY) {
        radius = area.radius();
        size = radius * 2 + 1;
        ceiling = maxY;
        this.style = style;
        source = data.source();
        ground = new int[size * size];
        water = new int[size * size];
        roadDeck = new int[size * size];
        Arrays.fill(water, Integer.MIN_VALUE);
        Arrays.fill(roadDeck, Integer.MIN_VALUE);
        columns = new short[size * size][];
        id(Blocks.AIR.defaultBlockState());

        Elevation elevation = data.elevation();
        double centre = elevation.at(0, 0);
        double min = centre;
        double max = centre;
        for (double[] row : elevation.samples()) {
            for (double value : row) {
                min = Math.min(min, value);
                max = Math.max(max, value);
            }
        }
        double down = (anchor - Math.max(minY + 25, anchor - 88)) / Math.max(1, centre - min);
        double up = (Math.min(maxY - 36, anchor + 88) - anchor) / Math.max(1, max - centre);
        reliefScale = Math.min(1, Math.min(down, up));
        bottom = anchor + (int) Math.round((min - centre) * reliefScale) - 21;

        short grass = id(Blocks.GRASS_BLOCK.defaultBlockState());
        short dirt = id(Blocks.DIRT.defaultBlockState());
        short stone = id(Blocks.STONE.defaultBlockState());
        for (int z = -radius; z <= radius; z++) {
            for (int x = -radius; x <= radius; x++) {
                int index = index(x, z);
                int y = anchor + (int) Math.round((elevation.at(x, z) - centre) * reliefScale);
                ground[index] = y;
                short[] column = new short[y - bottom + 1];
                Arrays.fill(column, 0, column.length - 4, stone);
                Arrays.fill(column, column.length - 4, column.length - 1, dirt);
                column[column.length - 1] = grass;
                columns[index] = column;
            }
        }
    }

    int index(int x, int z) {
        return (z + radius) * size + x + radius;
    }

    boolean contains(int x, int z) {
        return Math.abs(x) <= radius && Math.abs(z) <= radius;
    }

    int groundAt(double x, double z) {
        return ground[index(Math.clamp((int) Math.round(x), -radius, radius), Math.clamp((int) Math.round(z), -radius, radius))];
    }

    BlockState state(short id) {
        return palette.get(id);
    }

    void put(int index, int y, Block block) {
        put(index, y, block.defaultBlockState());
    }

    void put(int index, int y, BlockState state) {
        if (y < bottom || y > ceiling) {
            return;
        }
        int row = y - bottom;
        short[] column = columns[index];
        short id = id(state);
        if (row >= column.length) {
            if (id == 0) {
                return;
            }
            column = Arrays.copyOf(column, row + 1);
            columns[index] = column;
        }
        column[row] = id;
    }

    void fill(int index, int from, int to, Block block) {
        int start = Math.max(from, bottom) - bottom;
        int end = Math.min(to, ceiling) - bottom + 1;
        short id = id(block.defaultBlockState());
        var column = columns[index];
        if (id == 0) {
            end = Math.min(end, column.length);
        }
        if (start >= end) {
            return;
        }
        if (end > column.length) {
            column = Arrays.copyOf(column, end);
            columns[index] = column;
        }
        Arrays.fill(column, start, end, id);
    }

    private short id(BlockState state) {
        return indices.computeIfAbsent(state, block -> {
            short id = (short) palette.size();
            palette.add(block);
            return id;
        });
    }

    private void addWater(java.util.List<Water> features) {
        for (Water shape : features) {
            Feature feature = shape.feature();
            var points = feature.line();
            if (shape.polygon()) {
                var bounds = Raster.bounds(points, radius);
                for (int z = bounds.minZ(); z <= bounds.maxZ(); z++) {
                    for (int x = bounds.minX(); x <= bounds.maxX(); x++) {
                        if (inWater(shape, x, z)) {
                            wet(index(x, z), 3);
                        }
                    }
                }
            } else {
                int halfWidth = feature.numeric("width", feature.tag("waterway").equals("stream") ? 2 : 5, 1, 20) / 2;
                for (var segment : Raster.segments(points, radius + halfWidth)) {
                    var bounds = segment.bounds(radius, halfWidth + 0.6);
                    for (int z = bounds.minZ(); z <= bounds.maxZ(); z++) {
                        for (int x = bounds.minX(); x <= bounds.maxX(); x++) {
                            Point nearest = segment.at(segment.projection(x, z));
                            if (Math.hypot(x - nearest.x(), z - nearest.z()) <= halfWidth + 0.6) {
                                wet(index(x, z), 2);
                            }
                        }
                    }
                }
            }
        }
    }

    private static boolean inWater(Water shape, int x, int z) {
        return Raster.inside(shape.feature().line(), x, z)
            && shape.holes().stream().noneMatch(ring -> Raster.inside(ring, x, z));
    }

    private void wet(int index, int depth) {
        int y = ground[index];
        water[index] = y;
        put(index, y - depth, Blocks.GRAVEL);
        fill(index, y - depth + 1, y, Blocks.WATER);
    }
}
