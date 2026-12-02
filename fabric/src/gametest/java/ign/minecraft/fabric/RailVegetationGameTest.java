package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;

public final class RailVegetationGameTest {
    @GameTest
    public void levelsBallastRoundingNoiseAndPreservesMeasuredGrades(GameTestHelper helper) {
        int radius = 64;
        var area = new Area(47.47, -0.55, radius);
        int size = 2 * radius + 1;
        var samples = new double[size][size];
        for (int z = -radius; z <= radius; z++) {
            for (int x = -radius; x <= radius; x++) {
                // A flat train yard transitions into a 3% climb towards the eastern approach.
                samples[z + radius][x + radius] = 40.12 + Math.max(0, x - 4) * 0.03;
            }
        }
        samples[radius][radius] = 40.4324;
        samples[radius + 12][radius - 16] = 39.9502;
        samples[radius + 12][radius - 15] = 39.9150;
        samples[radius - 6][radius - 16] = 39.9150; // outside the yard
        samples[radius + 8][radius - 38] = 39.9150; // inside an excluded ring
        var yard = new Feature(2, Map.of("landuse", "railway"), List.of(
            new Point(-60, 2), new Point(60, 2), new Point(60, 35), new Point(-60, 35), new Point(-60, 2)));
        var hole = List.of(new Point(-41, 5), new Point(-35, 5), new Point(-35, 11),
            new Point(-41, 11), new Point(-41, 5));
        var track = new Feature(3, Map.of("railway", "rail"), List.of(new Point(-58, 12), new Point(58, 12)));
        var landscape = new Landscape.Builder();
        landscape.polygon(yard, List.of(hole));
        var data = new MapData(List.of(track), List.of(), List.of(), new Elevation(radius, samples),
            "fixture", Imagery.NONE, SurfaceModel.NONE, landscape.build());
        var plan = GenerationPlan.create(area, data, RegionalStyle.VAL_DE_LOIRE, 36, -64, 319);
        helper.assertTrue(plan.groundAt(-16, 12) == 36 && plan.groundAt(-15, 12) == 36,
            "Les 3,5 cm de différence ne creusent pas une marche dans le ballast.");
        helper.assertTrue(plan.surveyGround(plan.index(-15, 12)) == 35,
            "Le bâti conserve le niveau mesuré avant le nivellement du ballast.");
        helper.assertTrue(plan.groundAt(-16, -6) == 35 && plan.groundAt(-38, 8) == 35,
            "Le terrain hors de l'emprise et dans ses trous conserve le relief d'origine.");
        for (int x = 20; x < 60; x++) {
            int surveyed = 36 + (int) Math.round(samples[radius + 12][radius + x] - samples[radius][radius]);
            helper.assertTrue(plan.groundAt(x, 12) == surveyed, "La rampe ferroviaire conserve son altitude à X=" + x);
        }
        helper.assertTrue(plan.groundAt(56, 12) > plan.groundAt(-15, 12),
            "La rampe s'élève au-dessus du niveau du faisceau.");
        helper.succeed();
    }

    @GameTest
    public void keepsRailClearAndPreservesNeighboringCanopy(GameTestHelper helper) {
        var area = new Area(47.47, -0.55, 32);
        var track = new Feature(1, Map.of("railway", "rail"), List.of(new Point(-24, 0), new Point(24, 0)));
        var yard = new Feature(2, Map.of("landuse", "railway"), List.of(
            new Point(-24, -6), new Point(24, -6), new Point(24, 12), new Point(-24, 12), new Point(-24, -6)));
        var landscape = new Landscape.Builder();
        landscape.polygon(yard, List.of());
        int radius = area.radius(), side = 2 * radius + 1;
        float[] heights = new float[side * side];
        var classes = new SurfaceModel.Kind[heights.length];
        var ortho = new BufferedImage(side, side, BufferedImage.TYPE_INT_RGB);
        for (int z = -radius; z <= radius; z++) {
            for (int x = -radius; x <= radius; x++) {
                int index = (z + radius) * side + x + radius;
                // The lidar misclassifies both the ballast and the rolling stock as tall vegetation.
                boolean ballast = Math.abs(x) <= 23 && Math.abs(z) <= 4;
                boolean verge = Math.abs(x) <= 3 && Math.abs(z - 8) <= 2;
                heights[index] = ballast || verge ? 8 : 0;
                classes[index] = ballast || verge ? SurfaceModel.Kind.VEGETATION : SurfaceModel.Kind.GROUND;
                // A short green patch projects onto the track itself. The vector corridor must still win.
                boolean green = verge || x > 12 && Math.abs(z) <= 1;
                ortho.setRGB(x + radius, z + radius, green ? 0x4a873a : 0x8c8984);
            }
        }
        var data = new MapData(List.of(track), List.of(), List.of(), new Elevation(radius, new double[2][2]),
            "fixture", new Imagery(ortho, radius, Map.of()), new SurfaceModel(radius, heights, classes), landscape.build());
        var plan = GenerationPlan.create(area, data, RegionalStyle.VAL_DE_LOIRE, 64, -64, 319);
        for (int x = -22; x <= 22; x++) {
            int railIndex = plan.index(x, 0);
            helper.assertTrue(plan.state(plan.columns[railIndex][plan.ground[railIndex] + 1 - plan.bottom]).is(BlockTags.RAILS),
                "Le rail OSM est présent à X=" + x);
            for (int z = -4; z <= 4; z++) {
                int i = plan.index(x, z);
                short[] column = plan.columns[i];
                for (int row = plan.ground[i] + 1 - plan.bottom; row < column.length; row++) {
                    var block = plan.state(column[row]);
                    helper.assertTrue(!block.is(BlockTags.LEAVES) && !block.is(BlockTags.LOGS),
                        "Végétation au-dessus des voies ou du ballast à X=" + x + ", Z=" + z);
                }
            }
        }
        int control = plan.index(0, 8);
        short[] column = plan.columns[control];
        int crown = plan.ground[control] + 8 - plan.bottom;
        helper.assertTrue(column.length > crown && plan.state(column[crown]).is(BlockTags.LEAVES),
            "La couronne mesurée à huit mètres du rail reste visible.");
        helper.succeed();
    }
}
