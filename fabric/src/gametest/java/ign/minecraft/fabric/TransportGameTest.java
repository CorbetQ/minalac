package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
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
        helper.assertTrue(block(plan,0,81,-16).is(Blocks.RAIL), "Le quai conserve le rail parallèle.");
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
