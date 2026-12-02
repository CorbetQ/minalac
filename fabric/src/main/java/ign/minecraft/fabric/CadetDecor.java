package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;

import java.util.List;

/** Observations specific to the public platforms of Cadet, Paris line 7. */
final class CadetDecor {
    private static final long STATION_NODE = 5528174520L;
    static final List<String> CREDITS =
            List.of(
                    "Cadet · tympan nord-est, Clicsouris, CC BY-SA 3.0 ·"
                        + " https://commons.wikimedia.org/wiki/File:M%C3%A9tro_de_Paris_-_Ligne_7_-_Cadet_05.jpg",
                    "Cadet · sièges, Chabe01, CC BY-SA 4.0 ·"
                        + " https://commons.wikimedia.org/wiki/File:Chaises_Station_Cadet_M%C3%A9tro_Paris_Ligne_7_-_Paris_IX_(FR75)_-_2022-06-24_-_1.jpg",
                    "Cadet · vue du tympan nord-est, Chabe01, CC BY-SA 4.0 ·"
                        + " https://commons.wikimedia.org/wiki/File:Station_Cadet_M%C3%A9tro_Paris_Ligne_7_-_Paris_IX_(FR75)_-_2026-01-24_-_12.jpg");
    private static final Block[] BACK = {
        Blocks.BLUE_CONCRETE,
        Blocks.WHITE_CONCRETE,
        Blocks.RED_CONCRETE,
        Blocks.WHITE_CONCRETE,
        Blocks.BLUE_CONCRETE
    };
    private static final Block[] SEAT = {
        Blocks.WARPED_STAIRS,
        Blocks.SMOOTH_QUARTZ_STAIRS,
        Blocks.RED_NETHER_BRICK_STAIRS,
        Blocks.SMOOTH_QUARTZ_STAIRS,
        Blocks.WARPED_STAIRS
    };
    // A block-scale outline of the white rider and horse on the blue, northwestern side.
    private static final String[] RIDER = {"..#..", "..##.", ".####", "##.#.", "#..#."};

    static boolean station(Feature f) {
        return f.id() == STATION_NODE && f.line().size() == 1 && f.tag("railway").equals("station");
    }

    static void render(GenerationPlan plan, MetroStationHall hall) {
        double eastSign = hall.ux >= 0 ? 1 : -1;
        double end = eastSign > 0 ? hall.to : hall.from;
        var bounds =
                Raster.bounds(
                        List.of(
                                hall.at(end - eastSign * 1.6, hall.left),
                                hall.at(end - eastSign * 1.6, hall.right),
                                hall.at(end + eastSign * 3, hall.left),
                                hall.at(end + eastSign * 3, hall.right)),
                        plan.radius);
        for (int z = bounds.minZ(); z <= bounds.maxZ(); z++)
            for (int x = bounds.minX(); x <= bounds.maxX(); x++) {
                Point p = new Point(x, z);
                double distance = eastSign * (hall.u(p) - end), v = hall.v(p);
                if (distance < -1.6 || distance > 3 || v < hall.left || v > hall.right) continue;
                Point inward = hall.at(hall.u(p) - eastSign * 1.6, v);
                int ix = (int) Math.round(inward.x()), iz = (int) Math.round(inward.z());
                if (!plan.contains(ix, iz)) continue;
                int index = plan.index(x, z);
                for (int y = hall.railY + 2; y <= hall.railY + 7; y++) {
                    var old = MetroStations.block(plan, index, y);
                    if (!old.isSolidRender() || old.is(Blocks.SEA_LANTERN)) continue;
                    boolean face = MetroStations.block(plan, plan.index(ix, iz), y).isAir();
                    boolean soffit =
                            distance < 1
                                    && MetroStations.block(plan, index, y - 1).isAir()
                                    && y >= hall.railY + 5;
                    if (!face && !soffit) continue;
                    double lateral = eastSign > 0 ? v - hall.left : hall.right - v;
                    double fraction = lateral / (hall.right - hall.left);
                    int height = y - hall.railY;
                    Block tile;
                    if (fraction <= 0.38 && height <= 6) {
                        int col = Math.clamp((int) (fraction / 0.38 * 5), 0, 4);
                        tile =
                                RIDER[6 - height].charAt(col) == '#'
                                        ? Blocks.WHITE_CONCRETE
                                        : Blocks.BLUE_CONCRETE;
                    } else if (height >= 5) {
                        int stripe = Math.floorMod((int) Math.floor(lateral + height - 5), 4);
                        tile = stripe < 2 ? Blocks.RED_CONCRETE : Blocks.WHITE_CONCRETE;
                    } else {
                        tile = fraction > 0.76 ? Blocks.BLUE_CONCRETE : Blocks.WHITE_CONCRETE;
                    }
                    plan.put(index, y, tile);
                }
            }
        for (Feature platform : hall.platforms) {
            if (!MetroStations.publicUse(platform)) continue;
            Point middle = MetroStationHall.centre(platform.line());
            double v = hall.v(middle);
            boolean lower = v < (hall.left + hall.right) / 2;
            double outer = lower ? hall.left : hall.right;
            double seatV = outer + (lower ? 2.05 : -2.05);
            Direction back =
                    MetroStationHall.direction(
                            (lower ? 1 : -1) * hall.uz, (lower ? -1 : 1) * hall.ux);
            for (int s = 0; s < 5; s++) {
                Point p = hall.at(hall.u(middle) + eastSign * 8 + (s - 2) * 1.12, seatV);
                int x = (int) Math.round(p.x()),
                        z = (int) Math.round(p.z()),
                        floor = hall.railY + 1;
                int bx = x + back.getStepX(), bz = z + back.getStepZ();
                if (!plan.contains(x, z) || !plan.contains(bx, bz)) continue;
                int index = plan.index(x, z), backing = plan.index(bx, bz);
                if (!MetroStations.block(plan, index, floor).is(Blocks.GRAY_CONCRETE)
                        || !MetroStations.block(plan, index, floor + 1).isAir()) continue;
                plan.put(
                        index,
                        floor + 1,
                        SEAT[s].defaultBlockState().setValue(StairBlock.FACING, back));
                plan.put(backing, floor + 1, BACK[s]);
            }
        }
    }

    private CadetDecor() {}
}
