package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;

public final class BuildingSurveyGameTest {
    @GameTest
    public void preservesSurveyedSpiresAndOpensPlatformShelters(GameTestHelper helper) {
        var area = new Area(47.47, -0.55, 32);
        var elevations = new Elevation(32, new double[2][2]);
        var features = List.of(
            polygon(1, Map.of("building", "cathedral", "height", "30"), 1, 0, 20, 0, 20, 16, 1, 16),
            polygon(2, Map.of("building", "house", "building:levels", "3"), -28, 0, -16, -12, -5, -1, -17, 11),
            polygon(3, Map.of("building", "roof", "shelter_type", "public_transport"), -10, -25, 16, -25, 16, -20, -10, -20)
        );
        float[] heights = new float[65 * 65];
        Arrays.fill(heights, Float.NaN);
        for (int z = 0; z < 16; z++) {
            for (int x = 1; x < 20; x++) {
                boolean tower = (Math.abs(x - 5) <= 2 || Math.abs(x - 15) <= 2) && Math.abs(z - 4) <= 2;
                heights[(z + 32) * 65 + x + 32] = tower ? 28 : 9;
            }
        }
        var surface = new SurfaceModel(32, heights, null);
        var data = new MapData(List.of(), features, List.of(), elevations, "fixture", Imagery.NONE, surface, Landscape.empty());
        var plan = GenerationPlan.create(area, data, RegionalStyle.VAL_DE_LOIRE, 64, -64, 319);
        helper.assertTrue(top(plan, 5, 4) == 92 && top(plan, 15, 4) == 92 && top(plan, 10, 4) == 73,
            "Les deux sommets mesurés sont distincts et la nef conserve sa hauteur propre.");
        int windows = 0;
        for (int x = -27; x < -16; x++) {
            int z = -28 - x;
            for (int dz = 0; dz <= 1; dz++) {
                short[] column = plan.columns[plan.index(x, z + dz)];
                if (column.length > 66 - plan.bottom && plan.state(column[66 - plan.bottom]).is(Blocks.LIGHT_GRAY_STAINED_GLASS)) {
                    windows++;
                }
            }
        }
        helper.assertTrue(windows >= 2, "Les fenêtres suivent la façade diagonale.");
        int open = 0, posts = 0;
        for (int x = -9; x < 15; x++) {
            for (int z = -25; z < -20; z++) {
                short[] column = plan.columns[plan.index(x, z)];
                if (top(plan, x, z) < 68) continue;
                var state = plan.state(column[66 - plan.bottom]);
                if (state.isAir()) open++;
                if (state.is(Blocks.IRON_BARS)) posts++;
            }
        }
        helper.assertTrue(open > 80 && posts > 0, "Les quais disposent d’un abri porté par des poteaux espacés.");
        helper.succeed();
    }

    @GameTest
    public void regionalPalettesResolveToRegisteredBlocks(GameTestHelper helper) {
        for (var style : RegionalStyle.values()) {
            for (String id : List.of(style.wall, style.trim, style.roof, style.paving,
                style.wood + "_planks", style.wood + "_door")) {
                helper.assertTrue(RegionalStyle.block(id) != Blocks.AIR, "Bloc introuvable pour " + style.label + " : " + id);
            }
            helper.assertTrue(style.wall(0, "house", "") != Blocks.AIR, "Matériau secondaire absent pour " + style.label);
            helper.assertTrue(style.wall(1, "house", "stone") == Blocks.STONE_BRICKS
                && style.roof("slate", false) == Blocks.DEEPSLATE_TILES, "Matériau OSM prioritaire pour " + style.label);
        }
        helper.succeed();
    }

    private static int top(GenerationPlan plan, int x, int z) {
        short[] column = plan.columns[plan.index(x, z)];
        for (int row = column.length - 1; row >= 0; row--) {
            if (!plan.state(column[row]).isAir()) return plan.bottom + row;
        }
        return plan.bottom;
    }

    private static Building polygon(long id, Map<String, String> tags, int... coords) {
        var ring = new java.util.ArrayList<Point>();
        for (int i = 0; i < coords.length; i += 2) ring.add(new Point(coords[i], coords[i + 1]));
        ring.add(ring.getFirst());
        return new Building(new Feature(id, tags, ring), List.of());
    }
}
