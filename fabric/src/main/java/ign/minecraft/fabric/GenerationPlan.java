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
    final ArrayList<RoadFurniture.Label> roadLabels = new ArrayList<>();
    final MetroStations metro;
    final int radius;
    final int size;
    final int bottom;
    final int ceiling;
    final RegionalStyle style;
    final Imagery imagery;
    final SurfaceModel surface;
    final int anchorY;
    final String source;
    final double reliefScale;
    private final Elevation elevation;
    final ImportGrid.Datum datum;
    final int[] ground;
    private final int[] preGradingGround;
    final int[] water;
    final byte[] waterDepth;
    final int[] roadDeck;
    final short[][] columns;
    private final Map<BlockState, Short> indices = new HashMap<>();
    private final ArrayList<BlockState> palette = new ArrayList<>();

    static GenerationPlan create(Area area, MapData data, RegionalStyle style, int anchor, int minY, int maxY) {
        return create(area,data,style,anchor,minY,maxY,null);
    }

    static GenerationPlan create(Area area, MapData data, RegionalStyle style, int anchor, int minY, int maxY, ImportGrid.Datum fixedDatum) {
        if (fixedDatum == null && (anchor < minY + 27 || anchor > maxY - 38)) {
            throw new IllegalArgumentException("Choisis un point à au moins 27 blocs du bas et 38 blocs du haut du monde.");
        }
        var plan = new GenerationPlan(area, data, style, anchor, minY, maxY, fixedDatum);
        data.landscape().paintGround(plan);
        WaterRaster.render(plan, data.water());
        var transport = Transport.prepare(plan, data.transport());
        new Buildings(plan, transport).render(data.buildings());
        transport.render();
        RoadFurniture.render(plan, data.transport());
        SurveyedStructures.render(plan, transport);
        data.landscape().addDetails(plan, transport);
        transport.renderPlatforms();
        StationBuildings.render(plan, transport, data.buildings());
        transport.connectStationDoors();
        plan.metro.render();
        return plan;
    }

    private GenerationPlan(Area area, MapData data, RegionalStyle style, int anchor, int minY, int maxY, ImportGrid.Datum fixedDatum) {
        radius = area.radius();
        size = radius * 2 + 1;
        ceiling = maxY;
        this.style = style;
        imagery = data.imagery();
        surface = data.surface();
        source = data.source();
        ground = new int[size * size];
        water = new int[size * size];
        waterDepth = new byte[size * size];
        roadDeck = new int[size * size];
        Arrays.fill(water, Integer.MIN_VALUE);
        Arrays.fill(roadDeck, Integer.MIN_VALUE);
        columns = new short[size * size][];
        id(Blocks.AIR.defaultBlockState());

        elevation = data.elevation();
        double centre = elevation.at(0, 0);
        double min = centre;
        double max = centre;
        for (double[] row : elevation.samples()) {
            for (double value : row) {
                min = Math.min(min, value);
                max = Math.max(max, value);
            }
        }
        // A player starting on superflat may be only four blocks above bedrock.
        // Shift the datum first to preserve measured relief wherever the dimension permits.
        int floorLimit = minY + 25;
        int roofReserve = Math.min(128, (maxY - minY) / 3);
        int upperLimit = maxY - Math.max(38, roofReserve);
        if (fixedDatum == null) {
            reliefScale = Math.min(1, (upperLimit - floorLimit) / Math.max(1.0, max - min));
            int lowestAnchor = floorLimit - (int)Math.round((min - centre) * reliefScale);
            int highestAnchor = upperLimit - (int)Math.round((max - centre) * reliefScale);
            anchorY = Math.clamp(anchor,lowestAnchor,Math.max(lowestAnchor,highestAnchor));
            datum = new ImportGrid.Datum(anchorY,centre,reliefScale);
        } else {
            datum = fixedDatum;
            if (!(datum.scale() > 0) || !Double.isFinite(datum.scale()) || !Double.isFinite(datum.terrainMetres())
                    || datum.y(min) < floorLimit || datum.y(max) > maxY - 38) {
                throw new IllegalArgumentException("Le relief du secteur voisin dépasse la hauteur du monde dans le repère de cet import.");
            }
            anchorY = (int)Math.round(datum.y(centre));
            reliefScale = datum.scale();
        }
        bottom = Math.max(minY, (int)Math.round(datum.y(min)) - MetroStations.subsurfaceReserve(data.transport(), radius));

        for (int z = -radius; z <= radius; z++) {
            for (int x = -radius; x <= radius; x++) {
                ground[index(x, z)] = (int) Math.round(datum.y(elevation.at(x,z)));
            }
        }
        preGradingGround = data.landscape().gradeRailYards(this, elevation);
        short dirt = id(Blocks.DIRT.defaultBlockState());
        short stone = id(Blocks.STONE.defaultBlockState());
        for (int z = -radius; z <= radius; z++) {
            for (int x = -radius; x <= radius; x++) {
                int index = index(x, z);
                int y = ground[index];
                short[] column = new short[y - bottom + 1];
                Arrays.fill(column, 0, column.length - 4, stone);
                Arrays.fill(column, column.length - 4, column.length - 1, dirt);
                column[column.length - 1] = id(Landscape.groundMaterial(imagery.rgbAt(x, z)).defaultBlockState());
                columns[index] = column;
            }
        }
        metro = new MetroStations(this, data.transport());
    }

    int index(int x, int z) {
        return (z + radius) * size + x + radius;
    }

    boolean contains(int x, int z) {
        return Math.abs(x) <= radius && Math.abs(z) <= radius;
    }

    /** Datum used for building heights, including where a railway bed has been levelled. */
    int surveyGround(int index) {
        return preGradingGround != null && preGradingGround[index] != Integer.MIN_VALUE
            ? preGradingGround[index] : ground[index];
    }

    double worldElevation(double metres) {
        return datum.y(metres);
    }

    double terrainY(Point point) {
        return worldElevation(elevation.at(point.x(), point.z()));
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
        fill(index, from, to, block.defaultBlockState());
    }

    void fill(int index, int from, int to, BlockState state) {
        int start = Math.max(from, bottom) - bottom;
        int end = Math.min(to, ceiling) - bottom + 1;
        short id = id(state);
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

    int waterFloorAt(int index) {
        return water[index] == Integer.MIN_VALUE ? ground[index] : water[index] - waterDepth[index];
    }
}
