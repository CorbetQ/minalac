package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;
import static ign.minecraft.fabric.BuildingFootprint.Cell;

import java.util.ArrayList;
import java.util.Arrays;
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
    private static final Set<String> WORSHIP = Set.of("cathedral", "church", "chapel", "basilica");

    private record Ladder(Cell inside, Cell support, Direction facing) {}
    private record Shape(int base, int eaves, int rise, int storey, String roof, Ridge ridge, MeasuredRoof measured) {}
    private record Part(Building building, BuildingFootprint footprint, int minimum) {}
    private record Ridge(double x, double z, double low, double high, double start, double end) {
        double projection(int east, int south) { return east * x + south * z; }

        int rise(Cell cell, int maximum, String shape) {
            double projected = projection(cell.x(), cell.z());
            double across = Math.min(high - projected, projected - low);
            double distance = across;
            if (shape.equals("hipped") || shape.equals("pyramidal")) {
                double along = cell.z() * x - cell.x() * z;
                distance = Math.min(across, Math.min(along - start, end - along));
            }
            double ratio = 2 * distance / Math.max(1, high - low);
            if (shape.equals("skillion")) ratio = (projected - low) / Math.max(1, high - low);
            return (int) Math.round(maximum * Math.clamp(ratio, 0, 1));
        }
    }

    private final GenerationPlan plan;
    private final Transport transport;
    private final boolean[] occupied;
    private final int[] partUnderside;

    Buildings(GenerationPlan plan, Transport transport) {
        this.plan = plan;
        this.transport = transport;
        occupied = new boolean[plan.ground.length];
        partUnderside = new int[plan.ground.length];
        Arrays.fill(partUnderside, Integer.MAX_VALUE);
    }

    void render(List<Building> buildings) {
        var sorted = buildings.stream().sorted(Comparator.comparingLong(b -> b.feature().id())).toList();
        List<Part> parts = new ArrayList<>();
        for (Building building : sorted) {
            Feature f = building.feature();
            if (!f.tagged("building:part")) continue;
            int minimum = minimum(f);
            var footprint = new BuildingFootprint(building, plan, transport, minimum > 0 || canopy(f));
            for (Cell cell : footprint.cells) {
                partUnderside[cell.index()] = Math.min(partUnderside[cell.index()], minimum);
            }
            parts.add(new Part(building, footprint, minimum));
        }
        for (Building building : sorted) {
            Feature f = building.feature();
            if (f.tagged("building:part")) continue;
            var footprint = new BuildingFootprint(building, plan, transport, minimum(f) > 0 || canopy(f)
                || StationBuildings.isStation(f));
            render(building, footprint, false);
        }
        parts.sort(Comparator.comparingInt(Part::minimum));
        for (Part part : parts) render(part.building(), part.footprint(), true);
    }

    private void render(Building building, BuildingFootprint footprint, boolean part) {
        Feature f = building.feature();
        if (footprint.cells.isEmpty() || transport.hasPlatformRoof(f)) return;
        String type = f.tag("building");
        if (type.isEmpty()) type = f.tag("building:part");
        long seed = f.id() * 0x9E3779B97F4A7C15L;
        seed ^= seed >>> 29;
        long total = 0;
        for (Cell cell : footprint.cells) total += plan.surveyGround(cell.index());
        int ground = Math.round(total / (float) footprint.cells.size());
        int base = ground + minimum(f);
        int levels = f.numeric("building:levels", defaultLevels(type, seed), 1, 120);
        boolean canopy = canopy(f);
        String roofShape = f.tag("roof:shape");
        if (roofShape.isEmpty()) {
            roofShape = INDUSTRIAL.contains(type) || type.equals("train_station") || canopy
                || HIGH_DENSITY.contains(type) && levels >= 4 ? "flat" : "gabled";
        }
        boolean flat = roofShape.equals("flat");
        Ridge ridge = ridge(f);
        int height = f.numeric("height", Math.max(base - ground + 4, levels * (INDUSTRIAL.contains(type) ? 5 : 4)), 3, 384);
        int rise = flat ? 0 : f.numeric("roof:height",
            Math.clamp((int) Math.round((ridge.high() - ridge.low()) * plan.style.pitch / 4), 1, 12), 0, 45);
        if (!f.tag("height").isEmpty()) rise = Math.min(rise, Math.max(0, height - minimum(f) - 3));
        int eaves = Math.min(plan.ceiling - rise, ground + height - (f.tag("height").isEmpty() ? 0 : rise));
        MeasuredRoof measured = MeasuredRoof.sample(plan, footprint, base);
        if (measured != null) eaves = Math.min(plan.ceiling, measured.eaves);
        if (eaves <= base + 1) return;
        int storey = f.tag("building:levels").isEmpty() ? (INDUSTRIAL.contains(type) ? 5 : 4)
            : Math.clamp(Math.round((eaves - base) / (float) levels), 3, 6);
        Shape shape = new Shape(base, eaves, rise, storey, roofShape, ridge, measured);
        var materials = BuildingMaterials.resolve(plan, building, type, seed, flat);
        var entry = canopy || minimum(f) > 0 ? null : entry(footprint, base, part);
        var ladder = canopy || WORSHIP.contains(type) || eaves - base < storey + 3 ? null : ladder(footprint, entry);

        boolean usePhoto = f.tag("roof:material").isEmpty() && f.tag("roof:colour").isEmpty()
            && plan.imagery != Imagery.NONE;
        int[] heights = new int[footprint.capacity()];
        Arrays.fill(heights, Integer.MIN_VALUE);
        for (Cell cell : footprint.cells) {
            if (!part && (occupied[cell.index()] || partUnderside[cell.index()] == 0)) continue;
            int y = eaves + ridge.rise(cell, rise, roofShape);
            if (measured != null) y = measured.at(cell.x(), cell.z(), y);
            if (!part && partUnderside[cell.index()] != Integer.MAX_VALUE) {
                y = Math.min(y, ground + partUnderside[cell.index()] - 1);
            }
            heights[footprint.localIndex(cell.x(), cell.z())] = Math.clamp(y, base, plan.ceiling);
        }
        for (Cell cell : footprint.cells) {
            int top = heights[footprint.localIndex(cell.x(), cell.z())];
            if (top < base) continue;
            occupied[cell.index()] = true;
            if (canopy) {
                canopy(cell, top, materials, ridge);
            } else {
                shell(cell, entry, shape, materials, top, type, seed, minimum(f) == 0, ladder);
            }
            Block covering = usePhoto ? materials.coveringAt(plan, footprint, cell, flat) : materials.roof();
            closeRoof(cell, footprint, heights, shape, materials, covering, top, canopy, type);
            if (ladder != null && ladder.inside() == cell) {
                var rung = Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, ladder.facing());
                for (int y = base + 1; y < Math.min(eaves, top); y++) plan.put(cell.index(), y, rung);
            }
        }
        if (measured == null && rise > 0 && !ANNEX.contains(type) && !INDUSTRIAL.contains(type)
            && !WORSHIP.contains(type) && Math.floorMod(seed, 3) != 0) {
            footprint.cells.stream().filter(c -> !c.wall() && heights[footprint.localIndex(c.x(), c.z())] > base + 2)
                .max(Comparator.comparingInt(c -> heights[footprint.localIndex(c.x(), c.z())]))
                .ifPresent(c -> {
                    int roof = heights[footprint.localIndex(c.x(), c.z())];
                    plan.fill(c.index(), roof, roof + 2, Blocks.BRICKS);
                    plan.put(c.index(), roof + 3, Blocks.BRICK_SLAB);
                });
        }
    }

    private void shell(Cell cell, Cell entry, Shape shape, BuildingMaterials m, int top,
                       String type, long seed, boolean foundation, Ladder ladder) {
        int base = shape.base(), eaves = Math.min(shape.eaves(), top);
        if (foundation) plan.fill(cell.index(), plan.ground[cell.index()], base - 1, m.foundation());
        plan.put(cell.index(), base, cell.wall() ? m.foundation() : m.floor());
        plan.fill(cell.index(), base + 1, Math.max(plan.ground[cell.index()], top - 1), Blocks.AIR);
        boolean worship = WORSHIP.contains(type);
        boolean hall = INDUSTRIAL.contains(type) || type.equals("train_station") || worship;
        if (cell.wall()) {
            int bay = Math.floorMod((int) Math.floor(cell.front().along()) + (int) seed,
                worship ? 8 : hall ? 6 : 5);
            for (int y = base + 1; y < top; y++) {
                int course = (y - base) % shape.storey();
                Block block = m.wall();
                if (y == base + 1 || y == eaves - 1 || cell.front().corner()) block = m.trim();
                boolean window;
                if (worship) {
                    int high = Math.min(top, shape.eaves());
                    int arch = high - 4 - Math.abs(3 - bay);
                    window = bay >= 2 && bay <= 4 && y >= base + 5 && y <= arch;
                    if (window) block = bay == 3 ? Blocks.BLUE_STAINED_GLASS : Blocks.CYAN_STAINED_GLASS;
                } else {
                    window = !cell.front().corner() && y > base + 1 && y < eaves - 1 && (hall
                        ? bay > 0 && course != 0 : bay >= 1 && bay <= 2 && course >= 2);
                    if (window) block = m.glass();
                    else if (hall && bay == 0) block = Blocks.POLISHED_ANDESITE;
                    else if (course == 0 && y > base + 1 && y < eaves) block = m.trim();
                }
                if (ladder != null && ladder.support() == cell && window) block = m.wall();
                plan.put(cell.index(), y, block);
                if (window && course == 2 && !hall && y >= base + 2 && !cell.front().corner()) {
                    sill(cell, y - 1, m);
                }
            }
        } else if (!hall) {
            for (int y = base + shape.storey(); y < eaves; y += shape.storey()) {
                plan.put(cell.index(), y, m.floor());
            }
        }
        if (entry == cell && top >= base + 3) {
            Direction outward = cell.sides().getFirst();
            var door = m.door().defaultBlockState().setValue(DoorBlock.FACING, outward);
            plan.put(cell.index(), base + 1, door);
            plan.put(cell.index(), base + 2, door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
            plan.put(cell.index(), base + 3, m.trim());
            int nx = cell.x() + outward.getStepX(), nz = cell.z() + outward.getStepZ();
            if (plan.contains(nx, nz)) {
                int outside = plan.index(nx, nz);
                if (!occupied[outside] && !transport.atSurface(outside) && plan.water[outside] == Integer.MIN_VALUE) {
                    plan.fill(outside, plan.ground[outside], base, m.foundation());
                }
            }
        }
    }

    private void sill(Cell cell, int y, BuildingMaterials m) {
        Direction side = cell.sides().getFirst();
        int x = cell.x() + side.getStepX(), z = cell.z() + side.getStepZ();
        if (!plan.contains(x, z)) return;
        int index = plan.index(x, z);
        if (!occupied[index] && !transport.atSurface(index) && partUnderside[index] == Integer.MAX_VALUE
            && y > plan.ground[index]) {
            Block slab = m.trim() == Blocks.CUT_SANDSTONE || m.trim() == Blocks.SMOOTH_SANDSTONE
                ? Blocks.CUT_SANDSTONE_SLAB : Blocks.SMOOTH_STONE_SLAB;
            plan.put(index, y, slab);
        }
    }

    private void closeRoof(Cell cell, BuildingFootprint footprint, int[] heights, Shape shape,
                           BuildingMaterials m, Block covering, int top, boolean canopy, String type) {
        int lowest = top, highest = top;
        Direction uphill = null;
        for (Direction side : Direction.Plane.HORIZONTAL) {
            int nx = cell.x() + side.getStepX(), nz = cell.z() + side.getStepZ();
            if (!footprint.contains(nx, nz)) continue;
            int neighbor = heights[footprint.localIndex(nx, nz)];
            if (neighbor == Integer.MIN_VALUE) continue;
            lowest = Math.min(lowest, neighbor);
            if (neighbor > highest) {
                highest = neighbor;
                uphill = side;
            }
        }
        if (lowest < top - 1) {
            // Different measured roof heights expose a vertical face. Close it before laying the roof skin.
            boolean step = top - lowest > 4;
            int start = Math.max(shape.base() + 1, lowest + 1);
            plan.fill(cell.index(), start, top - 1, step ? m.wall() : covering);
            if (step && WORSHIP.contains(type) && top > shape.eaves() + 7) {
                for (int y = start; y < top - 2; y++) {
                    if (Math.floorMod(cell.x() + cell.z(), 4) == 1 && (y - shape.base()) % 8 > 3) {
                        plan.put(cell.index(), y, Blocks.GRAY_STAINED_GLASS);
                    }
                }
            }
        }
        Block stairs = covering == m.roof() ? m.stairs() : BuildingMaterials.stairsFor(covering);
        if (uphill != null && stairs != null && highest - top <= 2 && !canopy) {
            plan.put(cell.index(), top, stairs.defaultBlockState().setValue(StairBlock.FACING, uphill));
        } else {
            plan.put(cell.index(), top, covering);
        }
    }

    private void canopy(Cell cell, int roof, BuildingMaterials material, Ridge ridge) {
        double across = ridge.projection(cell.x(), cell.z());
        double along = cell.z() * ridge.x() - cell.x() * ridge.z();
        double middle = (ridge.low() + ridge.high()) / 2;
        boolean centreline = Math.abs(across - middle) < 0.8;
        boolean edge = ridge.high() - ridge.low() > 8 && cell.wall();
        if ((centreline || edge) && Math.floorMod((int) Math.floor(along - ridge.start()), 9) == 1) {
            int floor = plan.ground[cell.index()];
            plan.fill(cell.index(), floor + 1, roof - 2, Blocks.IRON_BARS);
            plan.put(cell.index(), roof - 1, Blocks.POLISHED_ANDESITE);
        } else {
            plan.put(cell.index(), roof - 1, material.trim());
        }
    }

    private Ladder ladder(BuildingFootprint footprint, Cell entry) {
        var byIndex = new HashMap<Integer, Cell>();
        for (Cell c : footprint.cells) if (!c.wall()) byIndex.put(c.index(), c);
        for (Cell c : footprint.cells) {
            if (c == entry) continue;
            for (Direction side : c.sides()) {
                int x = c.x() - side.getStepX(), z = c.z() - side.getStepZ();
                if (plan.contains(x, z)) {
                    Cell inside = byIndex.get(plan.index(x, z));
                    if (inside != null) return new Ladder(inside, c, side.getOpposite());
                }
            }
        }
        return null;
    }

    private Cell entry(BuildingFootprint footprint, int base, boolean part) {
        Cell best = null;
        double score = Double.POSITIVE_INFINITY;
        double cx = 0, cz = 0;
        for (Cell c : footprint.cells) { cx += c.x(); cz += c.z(); }
        cx /= footprint.cells.size();
        cz /= footprint.cells.size();
        for (Cell c : footprint.cells) {
            if (!c.wall() || !part && partUnderside[c.index()] == 0) continue;
            Direction side = c.sides().getFirst();
            int x = c.x() + side.getStepX(), z = c.z() + side.getStepZ();
            if (!plan.contains(x, z)) continue;
            int outside = plan.index(x, z);
            if (occupied[outside] || plan.water[outside] != Integer.MIN_VALUE) continue;
            int adjacent = plan.roadDeck[outside] == Integer.MIN_VALUE ? plan.ground[outside] : plan.roadDeck[outside];
            double candidate = Math.abs(adjacent - base) * 12 + Math.hypot(c.x() - cx, c.z() - cz)
                - (transport.atSurface(outside) ? 6 : 0) + (c.front().corner() ? 3 : 0);
            if (candidate < score) { best = c; score = candidate; }
        }
        return best;
    }

    private static boolean canopy(Feature f) {
        return f.tag("building").equals("roof") || f.tag("building:part").equals("roof")
            || f.tag("wall").equals("no");
    }

    private static int minimum(Feature f) {
        int fallback = 3 * f.numeric("building:min_level", 0, 0, 100);
        if (f.tag("building:part").equals("roof") && fallback == 0) {
            int height = f.numeric("height", 6, 3, 384);
            fallback = Math.max(2, height - f.numeric("roof:height", 3, 0, height));
        }
        return f.numeric("min_height", fallback, 0, 384);
    }

    private static int defaultLevels(String type, long seed) {
        if (HIGH_DENSITY.contains(type)) return 3 + Math.floorMod(seed, 4);
        if (INDUSTRIAL.contains(type) || ANNEX.contains(type)) return 1;
        return Set.of("house", "detached", "bungalow").contains(type) ? 1 + Math.floorMod(seed, 2) : 2;
    }

    private static Ridge ridge(Feature f) {
        // Find the narrowest roof span among the footprint's edge normals.
        var points = f.line();
        Ridge best = null;
        double span = Double.POSITIVE_INFINITY;
        boolean[] axes = new boolean[180];
        for (int i = 1; i < points.size(); i++) {
            Point a = points.get(i - 1), b = points.get(i);
            double length = a.distance(b);
            if (length < 0.5) continue;
            double x = (b.z() - a.z()) / length, z = (a.x() - b.x()) / length;
            int angle = Math.floorMod((int) Math.round(Math.toDegrees(Math.atan2(z, x))), axes.length);
            if (axes[angle]) continue;
            axes[angle] = true;
            Ridge candidate = project(points, x, z);
            if (candidate.high() - candidate.low() < span) {
                span = candidate.high() - candidate.low();
                best = candidate;
            }
        }
        if (best == null) best = project(points, 1, 0);
        return f.tag("roof:orientation").equals("across") ? project(points, -best.z(), best.x()) : best;
    }

    private static Ridge project(List<Point> ring, double x, double z) {
        double low = Double.POSITIVE_INFINITY, high = Double.NEGATIVE_INFINITY;
        double start = low, end = high;
        for (Point p : ring) {
            double across = p.x() * x + p.z() * z;
            double along = p.z() * x - p.x() * z;
            low = Math.min(low, across); high = Math.max(high, across);
            start = Math.min(start, along); end = Math.max(end, along);
        }
        return new Ridge(x, z, low, high, start, end);
    }
}
