package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

public final class TransportGameTest {
    @GameTest
    public void bridgeExtentPlatformAndCurb(GameTestHelper helper) {
        var road = new Feature(1, Map.of("highway","secondary", "bridge","yes","layer","1", "width","5"),
            List.of(new Point(-24,0), new Point(24,0)));
        var outline = rectangle(2, Map.of("man_made","bridge","layer","1"), -24, -6.5, 24, 6.5);
        var street = new Feature(3, Map.of("highway","residential", "width","5", "sidewalk","both"),
            List.of(new Point(-20,17), new Point(20,17)));
        var platform = rectangle(4, Map.of("railway","platform", "tactile_paving","yes"), -18, -23, 18, -17);
        var track = new Feature(5, Map.of("railway","rail"), List.of(new Point(-20,-16), new Point(20,-16)));
        var data = new MapData(List.of(road, outline, street, platform, track), List.of(), List.of(),
            new Elevation(32, new double[2][2]), "test");
        var plan = GenerationPlan.create(new Area(48, 0, 32), data, RegionalStyle.ATLANTIQUE, 80, -64, 319);
        var rail = block(plan,0,86,6);
        helper.assertTrue(rail.is(Blocks.IRON_BARS) && rail.getValue(BlockStateProperties.WEST)
            && rail.getValue(BlockStateProperties.EAST), "Le parapet suit le contour indépendant du tablier.");
        helper.assertTrue(block(plan,0,85,5).is(Blocks.SMOOTH_STONE_SLAB), "Le trottoir se prolonge sur le tablier.");
        helper.assertTrue(block(plan,0,81,20).is(Blocks.SMOOTH_STONE_SLAB), "Bordure urbaine franchissable en demi-dalle.");
        helper.assertTrue(block(plan,0,81,-20).is(Blocks.POLISHED_ANDESITE_SLAB), "Une surface de quai remplit son emprise.");
        helper.assertTrue(block(plan,0,81,-18).is(Blocks.SMOOTH_SANDSTONE_SLAB), "Bande de vigilance côté voie.");
        helper.assertTrue(block(plan,0,81,-16).is(BlockTags.RAILS), "Le quai conserve le rail parallèle.");
        helper.succeed();
    }

    @GameTest
    public void tunnelFollowsRoadThroughCutAndInternalOsmSplit(GameTestHelper helper) {
        int radius = 48;
        int n = 2 * radius + 1;
        double[][] terrain = new double[n][n];
        for (int z = -radius; z <= radius; z++) {
            for (int x = -radius; x <= radius; x++) {
                terrain[z + radius][x + radius] = x < 4 ? 30 : 38;
            }
        }
        var outside = new Feature(10, Map.of("highway","motorway","width","10","lanes","2"),
            List.of(new Point(-40,0), new Point(0,0)));
        var tags = Map.of("highway","motorway", "width","10", "lanes","2", "tunnel","yes", "layer","-5");
        var first = new Feature(11, tags, List.of(new Point(0,0),new Point(18,0)));
        var second = new Feature(12, tags, List.of(new Point(18,0),new Point(180,0)));
        var data = new MapData(List.of(outside, first, second), List.of(), List.of(),
            new Elevation(radius, terrain), "fixture");
        var plan = GenerationPlan.create(new Area(48,0,radius), data, RegionalStyle.ATLANTIQUE, 64, -64, 319);
        int previous = 64;
        int lampsLeft = 0, lampsRight = 0;
        double lastSurface = 64;
        boolean foundRamp = false;
        for (int x = -18; x <= 40; x++) {
            int floor = previous - 2;
            while (floor <= previous + 2 && !block(plan,x,floor,2).is(Blocks.GRAY_CONCRETE)) floor++;
            helper.assertTrue(Math.abs(floor - previous) <= 1, "Chaussée continue à X=" + x);
            boolean ramp = block(plan,x,floor+1,2).is(Blocks.POLISHED_DEEPSLATE_SLAB);
            double walkSurface = floor + (ramp ? 0.5 : 0);
            helper.assertTrue(Math.abs(lastSurface - walkSurface) <= 0.5, "Accès sans saut à X=" + x);
            lastSurface = walkSurface;
            foundRamp |= ramp;
            for (int z = -4; z <= 4; z++) {
                for (int height = 1; height <= 5; height++) {
                    helper.assertTrue(block(plan,x,floor+height+(ramp ? 1 : 0),z).isAir(),
                        "Gabarit libre sur les deux voies à X=" + x);
                }
            }
            if (x == 0) helper.assertTrue(block(plan,x,floor+6,0).isAir(), "Rampe ouverte avant le ressaut du MNT.");
            if (x >= 4) {
                helper.assertTrue(!block(plan,x,floor+6+(ramp ? 1 : 0),0).isAir(), "Dalle continue après le front de couverture.");
                helper.assertTrue(!block(plan,x,floor+3,7).isAir(), "Paroi latérale continue.");
                for (int dz = 4; dz <= 6; dz++) {
                    if (block(plan,x,floor+6,dz).getLightEmission() > 0) lampsLeft++;
                    if (block(plan,x,floor+6,-dz).getLightEmission() > 0) lampsRight++;
                }
            }
            previous = floor;
        }
        helper.assertTrue(foundRamp, "Une demi-dalle raccorde les deux altitudes de la chaussée.");
        helper.assertTrue(lampsLeft >= 3 && lampsRight >= 3, "Deux rangées de luminaires encastrées éclairent l'intérieur.");
        helper.succeed();
    }

    @GameTest
    public void neighboringOneWayTubesShareAContinuousWall(GameTestHelper helper) {
        var tags = Map.of("highway","motorway","oneway","yes","ref","A 1","width","10","tunnel","yes");
        var east = new Feature(21, tags, List.of(new Point(-40,-5), new Point(40,-5)));
        var west = new Feature(22, tags, List.of(new Point(40,6), new Point(-40,6)));
        var data = new MapData(List.of(east,west), List.of(), List.of(), new Elevation(48,new double[2][2]), "fixture");
        var plan = GenerationPlan.create(new Area(48,0,48), data, RegionalStyle.ATLANTIQUE, 64, -64, 319);
        for (int x = -26; x <= 26; x++) {
            int floor = 53;
            while (floor < 64 && !(block(plan,x,floor,-5).is(Blocks.GRAY_CONCRETE)
                || block(plan,x,floor,-5).is(Blocks.WHITE_CONCRETE))) floor++;
            boolean wall = false;
            for (int z = -4; z < 6; z++) wall |= !block(plan,x,floor+3,z).isAir();
            helper.assertTrue(wall && block(plan,x,floor+3,-5).isAir() && block(plan,x,floor+3,6).isAir(),
                "Les deux tubes séparés de onze mètres conservent leur voile central à X=" + x);
        }
        helper.succeed();
    }

    private static Feature rectangle(long id, Map<String,String> tags, double left, double top, double right, double bottom) {
        return new Feature(id, tags, List.of(new Point(left,top), new Point(right,top), new Point(right,bottom),
            new Point(left,bottom), new Point(left,top)));
    }

    private static BlockState block(GenerationPlan plan, int x, int y, int z) {
        short[] column = plan.columns[plan.index(x,z)];
        int row = y - plan.bottom;
        return row < 0 || row >= column.length ? Blocks.AIR.defaultBlockState() : plan.state(column[row]);
    }
}
