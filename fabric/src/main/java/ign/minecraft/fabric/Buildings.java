package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

final class Buildings {
    private static final Set<String> INDUSTRIAL = Set.of("industrial", "warehouse", "retail", "commercial", "supermarket");
    private static final Set<String> HIGH_DENSITY = Set.of("apartments", "office", "hotel", "hospital", "school");
    private static final Set<String> ANNEX = Set.of("shed", "garage", "garages", "hut", "roof", "greenhouse");
    private static final Direction[] SIDES = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};

    private record Column(int x, int z, int index, List<Direction> sides) {}
    private record Ladder(Column column, Column support, Direction facing) {}
    private record Materials(Block wall, Block trim, Block foundation, Block floor, Block glass, Block door, Block roof,
                             Block roofStairs) {}
    private record Ridge(double x, double z, double low, double high) {
        double projection(double east, double south) {
            return east * x + south * z;
        }

        double distance(double east, double south) {
            double projected = projection(east, south);
            return Math.max(0, Math.min(high - projected, projected - low));
        }
    }

    private final GenerationPlan plan;
    private final Transport transport;
    private final boolean[] occupied;

    Buildings(GenerationPlan plan, Transport transport) {
        this.plan = plan;
        this.transport = transport;
        occupied = new boolean[plan.ground.length];
    }

    void render(List<Building> buildings) {
        buildings.stream().sorted(Comparator.comparingLong(building -> building.feature().id())).forEach(this::building);
    }

    private void building(Building building) {
        Feature feature = building.feature();
        var bounds = Raster.bounds(feature.line(), plan.radius);
        List<Column> columns = new ArrayList<>();
        long groundSum = 0;
        for (int z = bounds.minZ(); z <= bounds.maxZ(); z++) {
            for (int x = bounds.minX(); x <= bounds.maxX(); x++) {
                int index = plan.index(x, z);
                if (occupied[index] || transport.atSurface(index) || !inside(building, x, z)) {
                    continue;
                }
                List<Direction> sides = new ArrayList<>(2);
                for (Direction side : SIDES) {
                    int nx = x + side.getStepX();
                    int nz = z + side.getStepZ();
                    if (!inside(building, nx, nz) || plan.contains(nx, nz) && transport.atSurface(plan.index(nx, nz))) {
                        sides.add(side);
                    }
                }
                columns.add(new Column(x, z, index, sides));
                groundSum += plan.ground[index];
            }
        }
        if (columns.isEmpty()) {
            return;
        }

        long seed = mix(feature.id());
        String type = feature.tag("building");
        int storeys = feature.numeric("building:levels", defaultLevels(type, seed), 1, 24);
        int height = feature.numeric("height", storeys * (INDUSTRIAL.contains(type) ? 5 : 4), 3, 96);
        int minHeight = feature.numeric("min_height", 0, 0, height - 3);
        int ground = (int) Math.round(groundSum / (double) columns.size());
        int base = ground + minHeight;
        String roofShape = feature.tag("roof:shape");
        boolean flat = roofShape.equals("flat") || roofShape.isEmpty()
            && (INDUSTRIAL.contains(type) || HIGH_DENSITY.contains(type) && storeys >= 5 || Math.floorMod(seed, 7) == 0);
        Ridge ridge = ridge(feature);
        int maxRise = flat ? 0 : feature.numeric("roof:height",
            Math.clamp((int) Math.round((ridge.high() - ridge.low()) * plan.style.pitch / 4), 1, 10), 0, 14);
        if (!feature.tag("height").isEmpty()) {
            maxRise = Math.min(maxRise, Math.max(0, height - minHeight - 3));
        }
        int eaves = Math.min(plan.ceiling - maxRise - 1, ground + height - (feature.tag("height").isEmpty() ? 0 : maxRise));
        if (eaves <= base + 2) {
            return;
        }
        int levelHeight = Math.clamp(Math.round((eaves - base) / (float) Math.max(1, storeys)), 3, 6);
        Column entry = minHeight == 0 ? entry(columns, centre(feature.line()), ground) : null;
        Materials materials = materials(feature, seed, type, flat);
        Ladder ladder = eaves - base > levelHeight + 1 ? ladder(columns, entry) : null;
        for (Column column : columns) {
            occupied[column.index()] = true;
            int rise = rise(ridge, bounds, column, maxRise, roofShape);
            render(column, entry, ground, base, eaves, rise, maxRise, levelHeight, seed, materials, ridge, type, ladder);
            if (ladder != null && ladder.column() == column) {
                var rung = Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, ladder.facing());
                for (int y = base + 1; y < eaves; y++) {
                    plan.put(column.index(), y, rung);
                }
            }
        }
        if (maxRise > 0) {
            chimney(columns, ridge, eaves, maxRise, materials, seed, type);
        }
    }

    private void render(Column column, Column entry, int ground, int base, int eaves, int rise, int maxRise,
                        int levelHeight, long seed, Materials material, Ridge ridge, String type, Ladder ladder) {
        int index = column.index();
        boolean wall = !column.sides().isEmpty();
        Direction outward = wall ? column.sides().getFirst() : Direction.NORTH;
        int roofY = eaves + rise;
        if (base == ground) {
            plan.fill(index, plan.ground[index], base - 1, material.foundation());
        }
        plan.fill(index, base + 1, Math.max(plan.ground[index], roofY - 1), Blocks.AIR);
        plan.put(index, base, wall ? material.foundation() : material.floor());
        for (int y = base + 1; y < eaves; y++) {
            int floor = (y - base) % levelHeight;
            if (wall) {
                int along = outward.getAxis() == Direction.Axis.X ? column.z() : column.x();
                int spacing = INDUSTRIAL.contains(type) ? 6 : 4;
                int bay = Math.floorMod(along + seed, spacing);
                Block block = column.sides().size() > 1 || floor == 0 || y == eaves - 1 ? material.trim() : material.wall();
                if ((ladder == null || ladder.support() != column) && column.sides().size() == 1
                    && (bay == 1 || INDUSTRIAL.contains(type) && bay == 2)
                    && floor >= 2 && floor <= 3 && y < eaves - 1) {
                    block = material.glass();
                }
                plan.put(index, y, block);
                if (block == material.glass() && floor == 2 && !INDUSTRIAL.contains(type)) {
                    decorateWindow(column, outward, y, seed, material);
                }
            } else if (floor == 0) {
                plan.put(index, y, material.floor());
            } else if (floor == 1 && Math.floorMod(column.x(), 6) == 0 && Math.floorMod(column.z(), 6) == 0
                && y + 1 < eaves) {
                plan.put(index, y - 1, Blocks.GLOWSTONE);
            }
        }
        if (maxRise > 0 && wall) {
            plan.fill(index, eaves, roofY - 1, material.wall());
        }
        if (material.roofStairs() != null && rise < maxRise) {
            double projection = ridge.projection(column.x(), column.z());
            double towards = projection < (ridge.low() + ridge.high()) / 2 ? 1 : -1;
            Direction facing = Math.abs(ridge.x()) > Math.abs(ridge.z())
                ? (ridge.x() * towards > 0 ? Direction.EAST : Direction.WEST)
                : (ridge.z() * towards > 0 ? Direction.SOUTH : Direction.NORTH);
            plan.put(index, roofY, material.roofStairs().defaultBlockState().setValue(StairBlock.FACING, facing));
        } else {
            plan.put(index, roofY, material.roof());
        }
        if (maxRise == 0 && wall && !ANNEX.contains(type) && !type.equals("industrial")) {
            plan.put(index, roofY + 1, material.trim());
        }
        if (entry == column) {
            var door = material.door().defaultBlockState().setValue(DoorBlock.FACING, outward);
            plan.put(index, base + 1, door);
            plan.put(index, base + 2, door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
            plan.put(index, base + 3, material.trim());
            int nx = column.x() + outward.getStepX();
            int nz = column.z() + outward.getStepZ();
            if (plan.contains(nx, nz) && !transport.atSurface(plan.index(nx, nz)) && !occupied[plan.index(nx, nz)]) {
                int outside = plan.index(nx, nz);
                if (plan.ground[outside] < base) {
                    plan.fill(outside, plan.ground[outside], base, material.foundation());
                }
            }
        }
    }

    private void decorateWindow(Column column, Direction outward, int y, long seed, Materials material) {
        int x = column.x() + outward.getStepX();
        int z = column.z() + outward.getStepZ();
        if (!plan.contains(x, z)) {
            return;
        }
        int index = plan.index(x, z);
        if (occupied[index] || transport.atSurface(index) || plan.water[index] != Integer.MIN_VALUE
            || y <= plan.ground[index]) {
            return;
        }
        if (plan.style == RegionalStyle.BASSIN_PARISIEN && y > plan.ground[index] + 4
            && Math.floorMod(column.x() + column.z() + seed, 3) == 0) {
            plan.put(index, y - 2, material.trim());
            plan.put(index, y - 1, Blocks.IRON_BARS);
        } else if (Math.floorMod(seed, 3) == 0) {
            plan.put(index, y - 1, Blocks.SMOOTH_STONE_SLAB);
        }
    }

    private Ladder ladder(List<Column> columns, Column entry) {
        var footprint = new HashMap<Integer, Column>();
        for (Column column : columns) {
            footprint.put(column.index(), column);
        }
        for (Column column : columns) {
            if (column == entry || column.sides().isEmpty()) {
                continue;
            }
            for (Direction side : column.sides()) {
                int x = column.x() - side.getStepX();
                int z = column.z() - side.getStepZ();
                if (plan.contains(x, z)) {
                    Column inside = footprint.get(plan.index(x, z));
                    if (inside != null && inside.sides().isEmpty()) {
                        return new Ladder(inside, column, side.getOpposite());
                    }
                }
            }
        }
        return null;
    }

    private Column entry(List<Column> columns, Point centre, int base) {
        Column best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        for (Column column : columns) {
            if (column.sides().size() != 1) {
                continue;
            }
            Direction side = column.sides().getFirst();
            int x = column.x() + side.getStepX();
            int z = column.z() + side.getStepZ();
            if (!plan.contains(x, z)) {
                continue;
            }
            int outside = plan.index(x, z);
            if (occupied[outside] || plan.water[outside] != Integer.MIN_VALUE) {
                continue;
            }
            int adjacentHeight = plan.roadDeck[outside] == Integer.MIN_VALUE ? plan.ground[outside] : plan.roadDeck[outside];
            double score = Math.abs(adjacentHeight - base) * 12 + Math.hypot(column.x() - centre.x(), column.z() - centre.z())
                - (transport.atSurface(outside) ? 6 : 0);
            if (score < bestScore) {
                best = column;
                bestScore = score;
            }
        }
        return best;
    }

    private static int defaultLevels(String type, long seed) {
        if (HIGH_DENSITY.contains(type)) {
            return 3 + Math.floorMod(seed, 4);
        }
        if (INDUSTRIAL.contains(type) || ANNEX.contains(type)) {
            return 1;
        }
        return Set.of("house", "detached", "bungalow").contains(type) ? 1 + Math.floorMod(seed, 2) : 2;
    }

    private Materials materials(Feature feature, long seed, String type, boolean flat) {
        RegionalStyle style = plan.style;
        String roofMaterial = feature.tag("roof:material");
        Block roof = style.roof(roofMaterial, flat);
        Block stairs = switch (net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(roof).getPath()) {
            case "deepslate_tiles" -> Blocks.DEEPSLATE_TILE_STAIRS;
            case "polished_deepslate" -> Blocks.POLISHED_DEEPSLATE_STAIRS;
            case "deepslate_bricks" -> Blocks.DEEPSLATE_BRICK_STAIRS;
            case "bricks" -> Blocks.BRICK_STAIRS;
            case "dark_oak_planks" -> Blocks.DARK_OAK_STAIRS;
            default -> null;
        };
        return new Materials(style.wall(seed, type, feature.tag("building:material")), RegionalStyle.block(style.trim),
            RegionalStyle.block(style.paving), RegionalStyle.block(style.wood + "_planks"),
            INDUSTRIAL.contains(type) ? Blocks.LIGHT_GRAY_STAINED_GLASS : Blocks.GLASS,
            RegionalStyle.block(style.wood + "_door"), roof, stairs);
    }

    private static Ridge ridge(Feature feature) {
        var line = feature.line();
        double maximum = 0;
        double x = 1;
        double z = 0;
        for (int i = 1; i < line.size(); i++) {
            Point a = line.get(i - 1);
            Point b = line.get(i);
            double distance = a.distance(b);
            if (distance > maximum) {
                x = (b.z() - a.z()) / distance;
                z = (a.x() - b.x()) / distance;
                maximum = distance;
            }
        }
        if (feature.tag("roof:orientation").equals("across")) {
            double oldX = x;
            x = z;
            z = -oldX;
        }
        double low = Double.POSITIVE_INFINITY;
        double high = Double.NEGATIVE_INFINITY;
        for (Point point : line) {
            double projected = point.x() * x + point.z() * z;
            low = Math.min(low, projected);
            high = Math.max(high, projected);
        }
        return new Ridge(x, z, low, high);
    }

    private static int rise(Ridge ridge, Raster.Bounds bounds, Column column, int maximum, String shape) {
        if (maximum == 0) {
            return 0;
        }
        double ratio = Math.clamp(ridge.distance(column.x(), column.z()) * 2 / Math.max(1, ridge.high() - ridge.low()), 0, 1);
        if (shape.equals("hipped") || shape.equals("pyramidal")) {
            double dz = Math.min(column.z() - bounds.minZ(), bounds.maxZ() - column.z());
            double dx = Math.min(column.x() - bounds.minX(), bounds.maxX() - column.x());
            ratio = Math.min(ratio, Math.min(dx, dz) / Math.max(1, (ridge.high() - ridge.low()) / 2));
        } else if (shape.equals("skillion")) {
            ratio = Math.clamp((ridge.projection(column.x(), column.z()) - ridge.low()) / Math.max(1, ridge.high() - ridge.low()), 0, 1);
        }
        return (int) Math.round(ratio * maximum);
    }

    private void chimney(List<Column> columns, Ridge ridge, int eaves, int roofHeight, Materials materials, long seed, String type) {
        if (ANNEX.contains(type) || INDUSTRIAL.contains(type) || Math.floorMod(seed, 3) == 0) {
            return;
        }
        columns.stream().filter(column -> column.sides().isEmpty())
            .max(Comparator.comparingDouble(column -> ridge.distance(column.x(), column.z())))
            .ifPresent(column -> {
                plan.fill(column.index(), eaves, eaves + roofHeight + 2, Blocks.BRICKS);
                plan.put(column.index(), eaves + roofHeight + 3, materials.trim());
            });
    }

    private static Point centre(List<Point> ring) {
        double x = 0;
        double z = 0;
        for (Point point : ring) {
            x += point.x();
            z += point.z();
        }
        return new Point(x / ring.size(), z / ring.size());
    }

    private static boolean inside(Building polygon, int x, int z) {
        return Raster.inside(polygon.feature().line(), x, z)
            && polygon.holes().stream().noneMatch(ring -> Raster.inside(ring, x, z));
    }

    private static long mix(long id) {
        long bits = id * 0x9E3779B97F4A7C15L;
        return bits ^ (bits >>> 29);
    }
}
