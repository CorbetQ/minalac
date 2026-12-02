package ign.minecraft.fabric;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RailBlock;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.phys.Vec3;

public final class GenerationGameTest {
    @GameTest(maxTicks = 1600)
    public void demoPlacesPlayableBlocks(GameTestHelper helper) {
        BlockPos at = helper.absolutePos(BlockPos.ZERO).offset(112, 0, 0).atY(91);
        var level = helper.getLevel();
        var server = level.getServer();
        var source = server.createCommandSourceStack().withPosition(Vec3.atCenterOf(at));
        server.getCommands().performPrefixedCommand(source, "minalac demo alsace");

        helper.succeedWhen(() -> {
            boolean foundRail = false;
            boolean foundBridge = false;
            boolean foundWater = false;
            boolean foundRoof = false;
            boolean foundTunnel = false;
            boolean foundCorner = false;
            for (int dy = -14; dy <= 30; dy++) {
                var rail = level.getBlockState(at.offset(-35, dy, 27));
                foundRail |= rail.is(Blocks.RAIL) && rail.getValue(RailBlock.SHAPE) == RailShape.EAST_WEST;
                var deck = level.getBlockState(at.offset(0, dy, 0));
                foundBridge |= dy > 5 && (deck.is(Blocks.GRAY_CONCRETE) || deck.is(Blocks.WHITE_CONCRETE));
                foundWater |= level.getBlockState(at.offset(0, dy, 10)).is(Blocks.WATER);
                foundCorner |= level.getBlockState(at.offset(48, dy, 48)).is(Blocks.GRASS_BLOCK) && dy > -10;
                var roof = level.getBlockState(at.offset(-42, dy, -36));
                foundRoof |= roof.is(Blocks.BRICKS) || roof.is(Blocks.BRICK_STAIRS);
                var inside = level.getBlockState(at.offset(18, dy, 5));
                var below = level.getBlockState(at.offset(18, dy - 1, 5));
                foundTunnel |= dy < 0 && inside.isAir() && (below.is(Blocks.GRAY_CONCRETE) || below.is(Blocks.WHITE_CONCRETE));
            }
            helper.assertTrue(foundRail, "La voie ferrée droite est présente.");
            helper.assertTrue(foundBridge, "Le tablier du viaduc est surélevé.");
            helper.assertTrue(foundWater, "La rivière est en eau.");
            helper.assertTrue(foundRoof, "Le bâtiment possède un toit en brique.");
            helper.assertTrue(foundTunnel, "Le tunnel possède une chaussée et un passage excavé.");
            helper.assertTrue(foundCorner, "La génération atteint la dernière colonne de la zone.");
        });
    }
}
