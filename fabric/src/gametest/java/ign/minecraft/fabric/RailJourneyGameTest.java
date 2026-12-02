package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.PoweredRailBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

public final class RailJourneyGameTest {
    @GameTest(maxTicks = 320, padding = 32)
    public void minecartRidesSplitWaysCurveAndGradient(GameTestHelper helper) {
        var zone = new Area(47, 0, 32);
        var tags = Map.of("railway","tram","surface","asphalt");
        var a = new Point(-18,-8);
        var b = new Point(-5,-8);
        var c = new Point(5,2);
        var d = new Point(15,2);
        var e = new Point(15,12);
        // OSM digitisation direction reverses at b. The final right turn sits exactly at a way boundary.
        var features = List.of(new Feature(2,tags,List.of(a,b)),new Feature(1,tags,List.of(c,b)),
            new Feature(3,tags,List.of(c,d)),new Feature(4,tags,List.of(d,e)));
        var terrain = new Elevation(32,new double[][]{{97,103},{97,103}});
        var plan = GenerationPlan.create(zone, new MapData(features,List.of(),List.of(),terrain,"test"),
            RegionalStyle.ATLANTIQUE,80,-64,319);
        var origin = helper.absolutePos(new BlockPos(0,12,0));
        var level = helper.getLevel();
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE;
        int boosters = 0, curves = 0;
        for (int z = -11; z <= 15; z++) for (int x = -21; x <= 18; x++) {
            for (int y = 75; y <= 86; y++) {
                var state = state(plan,x,y,z);
                level.setBlock(origin.offset(x,y-80,z),state,flags);
                if (state.is(Blocks.POWERED_RAIL)) boosters++;
                if (state.is(Blocks.RAIL)) {
                    String shape = state.getValue(net.minecraft.world.level.block.RailBlock.SHAPE).getSerializedName();
                    if (shape.contains("_east") || shape.contains("_west")) curves++;
                }
            }
        }
        helper.assertTrue(boosters > 4 && curves > 2, "Les tronçons droits alimentent les virages de la diagonale.");
        int railY = Integer.MIN_VALUE;
        for (int y = 75; y < 86; y++) if (state(plan,-16,y,-8).is(BlockTags.RAILS)) railY = y;
        helper.assertTrue(railY != Integer.MIN_VALUE, "Le départ est sur rail.");
        for (int x = -18; x < -5; x++) for (int y = 75; y < 86; y++) {
            if (state(plan,x,y,-8).is(Blocks.POWERED_RAIL)) {
                var pos = origin.offset(x,y-80,-8);
                helper.assertTrue(level.hasNeighborSignal(pos) && level.getBlockState(pos).getValue(PoweredRailBlock.POWERED),
                    "Le levier sous la traverse alimente réellement le rail.");
            }
        }
        var cart = helper.spawn(EntityType.MINECART, new Vec3(-15.5, 12 + railY - 80 + 0.1, -7.5));
        cart.setDeltaMovement(0.35,0,0);
        // A GameTest's tiny structure does not keep its outlying chunks entity-ticking.
        // Advance the actual vanilla entity against the generated ServerLevel blocks deterministically.
        double nearest = Double.POSITIVE_INFINITY;
        for (int tick = 0; tick < 320; tick++) {
            cart.tick();
            double distance = Math.hypot(cart.getX()-(origin.getX()+15.5), cart.getZ()-(origin.getZ()+10.5));
            nearest = Math.min(nearest,distance);
            if (distance < 1.8 && cart.isOnRails()) {
                cart.discard();
                helper.succeed();
                return;
            }
        }
        helper.fail("Wagonnet à " + nearest + " m de l’arrivée, position locale "
            + (cart.getX()-origin.getX()) + "," + (cart.getY()-origin.getY()) + "," + (cart.getZ()-origin.getZ()));

    }

    @GameTest
    public void preservesRailsAtTheEndsOfAnElevatedTramStop(GameTestHelper helper) {
        var zone = new Area(47,0,32);
        var shared = new Point(0,-6);
        var tram = new Feature(5,Map.of("railway","tram","surface","asphalt"),List.of(new Point(0,-28),shared));
        var onDeck = new Feature(6,Map.of("railway","tram","bridge","yes","layer","1","surface","asphalt"),
            List.of(shared,new Point(0,22)));
        var stop = new Feature(7,Map.of("railway","tram_stop","name","Test"),List.of(new Point(0,5)));
        var map = new MapData(List.of(tram,onDeck,stop),List.of(),List.of(),new Elevation(32,new double[2][2]),"test");
        var plan = GenerationPlan.create(zone,map,RegionalStyle.ATLANTIQUE,80,-64,319);
        for (int z = -15; z <= 15; z++) {
            boolean rail = false;
            for (int y = 81; y <= 87; y++) if (state(plan,0,y,z).is(BlockTags.RAILS)) {
                helper.assertTrue(state(plan,0,y+1,z).isAir() && state(plan,0,y+2,z).isAir(),"Gabarit du tram dégagé.");
                helper.assertTrue(state(plan,0,y-1,z).is(Blocks.LIGHT_GRAY_CONCRETE),"Voie urbaine noyée dans le revêtement.");
                rail = true;
            }
            helper.assertTrue(rail,"Rail préservé à la transition entre les deux couches, Z=" + z);
        }
        helper.succeed();
    }

    private static BlockState state(GenerationPlan plan, int x, int y, int z) {
        short[] col = plan.columns[plan.index(x,z)];
        return y-plan.bottom < col.length ? plan.state(col[y-plan.bottom]) : Blocks.AIR.defaultBlockState();
    }
}
