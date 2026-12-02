package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

/** Ground cover, mapped boundaries and vegetation in the same east/south metre grid as the buildings. */
record Landscape(List<Patch> patches, List<Feature> lines, List<Feature> trees) {
    enum Cover { GARDEN, WOOD, LAWN, FLOWERS, SHRUBS, RAIL_YARD, SQUARE, PARKING }

    record Patch(Feature feature, List<List<Point>> holes, Cover cover) {}

    static Landscape empty() {
        return new Landscape(List.of(), List.of(), List.of());
    }

    static boolean accepts(Map<String, String> tags) {
        return cover(tags) != null || "city_wall".equals(tags.get("barrier"));
    }

    static final class Builder {
        final List<Patch> patches = new ArrayList<>();
        final List<Feature> lines = new ArrayList<>();
        final List<Feature> trees = new ArrayList<>();

        void node(long id, Point point, Map<String, String> tags) {
            if ("tree".equals(tags.get("natural"))) {
                trees.add(new Feature(id, tags, List.of(point)));
            }
        }

        void polygon(Feature feature, List<List<Point>> holes) {
            Cover cover = cover(feature.tags());
            if (cover != null) {
                patches.add(new Patch(feature, holes, cover));
            }
            if (feature.id() < 0 && feature.tag("barrier").equals("city_wall")) {
                lines.add(feature);
            }
        }

        void line(Feature feature) {
            if (Set.of("hedge", "wall", "city_wall", "retaining_wall").contains(feature.tag("barrier"))
                || feature.tag("natural").equals("tree_row")) {
                lines.add(feature);
            }
        }

        Landscape build() {
            patches.sort(Comparator.comparing(Patch::cover));
            return new Landscape(List.copyOf(patches), List.copyOf(lines), List.copyOf(trees));
        }
    }

    private static Cover cover(Map<String, String> tags) {
        if (tags.containsKey("building") || "underground".equals(tags.get("location"))
            || "underground".equals(tags.get("parking")) || "multi-storey".equals(tags.get("parking"))) {
            return null;
        }
        if ("parking".equals(tags.get("amenity")) || "parking_space".equals(tags.get("amenity"))) return Cover.PARKING;
        if ("square".equals(tags.get("place")) || "marketplace".equals(tags.get("amenity"))) return Cover.SQUARE;
        return switch (tags.getOrDefault("landuse", "")) {
            case "forest", "orchard" -> Cover.WOOD;
            case "grass", "meadow", "village_green" -> Cover.LAWN;
            case "flowerbed" -> Cover.FLOWERS;
            case "railway" -> Cover.RAIL_YARD;
            default -> switch (tags.getOrDefault("natural", "")) {
                case "wood" -> Cover.WOOD;
                case "scrub", "shrubbery" -> Cover.SHRUBS;
                default -> Set.of("park", "garden").contains(tags.getOrDefault("leisure", "")) ? Cover.GARDEN : null;
            };
        };
    }

    static boolean vegetation(int rgb) {
        if (rgb < 0) return false;
        int red = rgb >> 16 & 255;
        int green = rgb >> 8 & 255;
        int blue = rgb & 255;
        return green >= red * 0.96 && green - blue > 8 && green * 2 - red - blue >= 14;
    }

    /** Shadows alone provide insufficient evidence of pavement. Material classes are intentionally broad. */
    static Block groundMaterial(int rgb) {
        if (rgb < 0 || vegetation(rgb)) return Blocks.GRASS_BLOCK;
        int r = rgb >> 16 & 255;
        int g = rgb >> 8 & 255;
        int b = rgb & 255;
        int brightness = (r + 2 * g + b) / 4;
        if (brightness < 45) return Blocks.TUFF;
        if (r > b + 24 && r > g + 9) return brightness > 157 ? Blocks.SMOOTH_SANDSTONE : Blocks.COARSE_DIRT;
        if (brightness > 182) return Blocks.SMOOTH_STONE;
        if (brightness >= 114) return Blocks.ANDESITE;
        return Blocks.GRAY_CONCRETE_POWDER;
    }

    /** Snap small DTM residuals to the yard's median grade before building solid terrain columns. */
    int[] gradeRailYards(GenerationPlan plan, Elevation terrain, double centre) {
        int[] original = null;
        for (Patch patch : patches) {
            if (patch.cover != Cover.RAIL_YARD) continue;
            var cells = WaterRaster.mask(patch.feature.line(), patch.holes, plan.radius);
            int count = cells.cardinality();
            if (count == 0) continue;
            double[] observations = new double[count];
            int n = 0;
            for (int i = cells.nextSetBit(0); i >= 0; i = cells.nextSetBit(i + 1)) {
                observations[n++] = terrain.at(i % plan.size - plan.radius, i / plan.size - plan.radius);
            }
            Arrays.sort(observations);
            double median = (observations[(count - 1) / 2] + observations[count / 2]) / 2;
            int grade = plan.anchorY + (int) Math.round((median - centre) * plan.reliefScale);
            for (int i = cells.nextSetBit(0); i >= 0; i = cells.nextSetBit(i + 1)) {
                if (plan.ground[i] == grade) continue;
                double measured = terrain.at(i % plan.size - plan.radius, i / plan.size - plan.radius);
                if (Math.abs(measured - median) > 0.45) continue;
                if (original == null) {
                    original = new int[plan.ground.length];
                    Arrays.fill(original, Integer.MIN_VALUE);
                }
                if (original[i] == Integer.MIN_VALUE) original[i] = plan.ground[i];
                plan.ground[i] = grade;
            }
        }
        return original;
    }

    void paintGround(GenerationPlan plan) {
        for (Patch patch : patches) {
            var bounds = Raster.bounds(patch.feature.line(), plan.radius);
            for (int z = bounds.minZ(); z <= bounds.maxZ(); z++) {
                for (int x = bounds.minX(); x <= bounds.maxX(); x++) {
                    if (!inside(patch, x, z)) continue;
                    int rgb = plan.imagery.rgbAt(x, z);
                    Block surface = switch (patch.cover) {
                        case FLOWERS, SHRUBS -> Blocks.ROOTED_DIRT;
                        case LAWN -> Blocks.GRASS_BLOCK;
                        case WOOD, GARDEN -> rgb >= 0 ? groundMaterial(rgb) : Blocks.GRASS_BLOCK;
                        case RAIL_YARD -> vegetation(rgb) ? Blocks.GRASS_BLOCK : Blocks.GRAVEL;
                        case SQUARE, PARKING -> pavedSurface(patch, rgb);
                    };
                    int i = plan.index(x, z);
                    plan.put(i, plan.ground[i], surface);
                }
            }
        }
    }

    private static Block pavedSurface(Patch patch, int rgb) {
        String surface = patch.feature.tag("surface");
        return switch (surface) {
            case "cobblestone", "sett" -> Blocks.COBBLESTONE;
            case "paving_stones" -> Blocks.STONE_BRICKS;
            case "gravel", "fine_gravel" -> Blocks.GRAVEL;
            case "asphalt" -> Blocks.GRAY_CONCRETE;
            case "grass" -> Blocks.GRASS_BLOCK;
            default -> rgb >= 0 ? groundMaterial(rgb)
                : patch.cover == Cover.PARKING ? Blocks.GRAY_CONCRETE : Blocks.SMOOTH_STONE;
        };
    }

    void addDetails(GenerationPlan plan, Transport transport) {
        boolean[] free = new boolean[plan.columns.length];
        for (int i = 0; i < free.length; i++) {
            free[i] = plan.water[i] == Integer.MIN_VALUE && !transport.reservedForTrees(i)
                && plan.columns[i].length <= plan.ground[i] - plan.bottom + 1;
        }
        for (Patch patch : patches) {
            if (patch.cover == Cover.RAIL_YARD) {
                var bounds = Raster.bounds(patch.feature.line(), plan.radius);
                for (int z = bounds.minZ(); z <= bounds.maxZ(); z++) {
                    for (int x = bounds.minX(); x <= bounds.maxX(); x++) {
                        // Catenary and rolling stock can be labelled as vegetation in a surface raster.
                        // Require vegetation in both surveys before populating unmapped space in a yard.
                        if (inside(patch, x, z) && !vegetation(plan.imagery.rgbAt(x, z))) {
                            free[plan.index(x, z)] = false;
                        }
                    }
                }
            }
            if (patch.cover == Cover.FLOWERS || patch.cover == Cover.SHRUBS) {
                plantBed(plan, free, patch);
            }
        }
        var planted = new boolean[free.length];
        for (Feature tree : trees) {
            Point point = tree.line().getFirst();
            tree(plan, free, planted, (int) Math.round(point.x()), (int) Math.round(point.z()), tree);
        }
        for (Feature line : lines) {
            drawBoundary(plan, line, free, planted);
        }
        if (plan.surface.available()) {
            measuredCanopy(plan, free);
            // Recover trunks at local canopy peaks. Orthophotos corroborate unclassified heights.
            for (int z = -plan.radius + 3; z <= plan.radius - 3; z += 2) {
                for (int x = -plan.radius + 3; x <= plan.radius - 3; x += 2) {
                    int i = plan.index(x, z);
                    if (!free[i] || planted[i] || !canopySignal(plan, x, z)) continue;
                    float h = plan.surface.heightAt(x, z);
                    if (!Float.isFinite(h) || h < 4.5f || h > 38 || !canopyPeak(plan, x, z, h)) continue;
                    tree(plan, free, planted, x, z, null);
                }
            }
        }
    }

    private static boolean inside(Patch patch, int x, int z) {
        if (!Raster.inside(patch.feature.line(), x, z)) return false;
        for (List<Point> hole : patch.holes) {
            if (Raster.inside(hole, x, z)) return false;
        }
        return true;
    }

    private static void plantBed(GenerationPlan plan, boolean[] free, Patch patch) {
        var bounds = Raster.bounds(patch.feature.line(), plan.radius);
        for (int z = bounds.minZ(); z <= bounds.maxZ(); z++) {
            for (int x = bounds.minX(); x <= bounds.maxX(); x++) {
                int i = plan.index(x, z);
                if (!free[i] || !inside(patch, x, z)) continue;
                if (patch.cover == Cover.SHRUBS) {
                    plan.put(i, plan.ground[i] + 1, leaves(Blocks.OAK_LEAVES));
                } else if (Math.floorMod(x * 37 + z * 7, 4) == 0) {
                    Block flower = ((patch.feature.id() & 1) == 0) ? Blocks.POPPY : Blocks.ALLIUM;
                    plan.put(i, plan.ground[i] + 1, flower);
                }
            }
        }
    }

    private static void drawBoundary(GenerationPlan plan, Feature line, boolean[] free, boolean[] planted) {
        boolean row = line.tag("natural").equals("tree_row");
        boolean hedge = line.tag("barrier").equals("hedge");
        boolean rampart = line.tag("barrier").equals("city_wall");
        for (var seg : Raster.segments(line.line(), plan.radius + 2)) {
            double length = seg.length() * (seg.clipEnd() - seg.clipStart());
            int samples = Math.max(1, (int) Math.ceil(length * 2));
            for (int j = 0; j <= samples; j++) {
                double t = lerp(j / (double) samples, seg.clipStart(), seg.clipEnd());
                Point p = seg.at(t);
                int x = (int) Math.round(p.x());
                int z = (int) Math.round(p.z());
                if (row && (int) Math.floor((seg.offset() + t * seg.length()) % 8) != 0) continue;
                if (!plan.contains(x, z)) continue;
                int i = plan.index(x, z);
                if (!free[i]) continue;
                if (row) {
                    tree(plan, free, planted, x, z, line);
                    continue;
                }
                int height = line.numeric("height", hedge ? 1 : rampart ? 6 : 2, 1, 24);
                float measured = plan.surface.heightAt(x, z);
                if (rampart && Float.isFinite(measured) && measured >= 2 && measured < 30) {
                    height = Math.max(2, Math.round(measured * (float) plan.reliefScale));
                }
                int base = plan.ground[i];
                if (hedge) {
                    for (int y = 1; y <= height; y++) plan.put(i, base + y, leaves(Blocks.OAK_LEAVES));
                } else {
                    plan.fill(i, base + 1, base + height - 1, rampart ? Blocks.TUFF_BRICKS : Blocks.STONE_BRICKS);
                    plan.put(i, base + height, Blocks.SMOOTH_STONE_SLAB);
                }
            }
        }
    }

    private static boolean canopySignal(GenerationPlan plan, int x, int z) {
        var kind = plan.surface.kindAt(x, z);
        return kind == SurfaceModel.Kind.VEGETATION ||
            kind == SurfaceModel.Kind.UNKNOWN && vegetation(plan.imagery.rgbAt(x, z));
    }

    private static void measuredCanopy(GenerationPlan plan, boolean[] free) {
        var leaf = leaves(Blocks.OAK_LEAVES);
        for (int z = -plan.radius; z <= plan.radius; z++) {
            for (int x = -plan.radius; x <= plan.radius; x++) {
                int index = plan.index(x, z);
                if (!free[index] || plan.surface.kindAt(x, z) != SurfaceModel.Kind.VEGETATION) continue;
                float height = plan.surface.heightAt(x, z);
                if (!Float.isFinite(height) || height < 2 || height > 60) continue;
                int y = plan.ground[index] + Math.max(1, (int) Math.round(height * plan.reliefScale));
                int floor = plan.bottom + plan.columns[index].length;
                // Keep clearance under mature trees and protect constructed surfaces.
                int crown = Math.clamp((int) Math.round(height * 0.3 * plan.reliefScale), 1, 7);
                plan.fill(index, Math.max(floor, y - crown + 1), y, leaf);
            }
        }
    }

    private static boolean canopyPeak(GenerationPlan plan, int x, int z, float height) {
        int green = 0;
        for (int dz = -3; dz <= 3; dz += 3) {
            for (int dx = -3; dx <= 3; dx += 3) {
                if (plan.surface.heightAt(x + dx, z + dz) > height + 0.4f) return false;
                if (canopySignal(plan, x + dx, z + dz)) green++;
            }
        }
        return green >= 5;
    }

    private static BlockState leaves(Block block) {
        return block.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true);
    }

    private static void tree(GenerationPlan plan, boolean[] free, boolean[] planted, int x, int z, Feature feature) {
        if (!plan.contains(x, z)) return;
        int trunk = plan.index(x, z);
        if (!free[trunk] || planted[trunk]) return;
        boolean conifer = feature != null && feature.tag("leaf_type").equals("needleleaved");
        float measured = plan.surface.heightAt(x, z);
        int fallback = 6 + Math.floorMod(31 * x + 19 * z, 5);
        int height = Float.isFinite(measured) && measured >= 3 && measured <= 45 ? Math.round(measured)
            : feature == null ? fallback : feature.numeric("height", fallback, 3, 45);
        int width = feature == null ? 0 : feature.numeric("diameter_crown", 0, 2, 22);
        int crownRadius = Math.clamp(width > 0 ? width / 2 : (int) Math.round(height * (conifer ? 0.22 : 0.34)), 2, 10);
        int base = plan.ground[trunk];
        height = Math.max(3, (int) Math.round(height * plan.reliefScale));
        int crownBase = Math.max(2, height / (conifer ? 4 : 3));
        BlockState foliage = leaves(conifer ? Blocks.SPRUCE_LEAVES : Blocks.OAK_LEAVES);
        boolean observedCrown = plan.surface.kindAt(x, z) == SurfaceModel.Kind.VEGETATION
            && Float.isFinite(measured) && measured >= 3;
        for (int dz = -crownRadius; dz <= crownRadius; dz++) {
            for (int dx = -crownRadius; dx <= crownRadius; dx++) {
                if (!plan.contains(x + dx, z + dz)) continue;
                double distance = Math.hypot(dx, dz) / crownRadius;
                if (distance > 1) continue;
                int i = plan.index(x + dx, z + dz);
                if (distance < 0.88) planted[i] = true;
                if (!free[i] || observedCrown) continue;
                for (int y = crownBase; y <= height; y++) {
                    double level = (y - crownBase) / (double) (height - crownBase);
                    double span = conifer ? (1.05 - level) : Math.sqrt(Math.max(0, 1 - Math.pow(level * 2 - 1, 2)));
                    if (span >= distance && base + y > plan.ground[i]) plan.put(i, base + y, foliage);
                }
            }
        }
        plan.fill(trunk, base + 1, base + Math.max(crownBase, height - 2), conifer ? Blocks.SPRUCE_LOG : Blocks.OAK_LOG);
    }
}
