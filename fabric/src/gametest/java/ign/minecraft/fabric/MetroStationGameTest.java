package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

public final class MetroStationGameTest {
    @GameTest
    public void publicStairsServeBothPlatformsUnderAnIntactStreet(GameTestHelper helper) {
        var track = Map.of("railway", "subway", "tunnel", "yes", "level", "-2", "ref", "7");
        var platform =
                Map.of(
                        "railway",
                        "platform",
                        "location",
                        "underground",
                        "level",
                        "-2",
                        "name",
                        "République",
                        "network",
                        "Métro de Paris",
                        "bench",
                        "yes");
        var hall = Map.of("highway", "footway", "tunnel", "yes", "subway", "yes", "level", "-1");
        var stairs = Map.of("highway", "steps", "tunnel", "yes", "incline", "down");
        var entry = Map.of("railway", "subway_entrance", "name", "Place");
        var features =
                List.of(
                        line(1, track, -40, -1, 40, -1),
                        line(2, track, -40, 2, 40, 2),
                        line(3, platform, -22, -7, 22, -7, 22, -3, -22, -3, -22, -7),
                        line(4, platform, -22, 4, 22, 4, 22, 8, -22, 8, -22, 4),
                        line(5, entry, 28, -19),
                        line(6, entry, 27, 19),
                        line(7, stairs, 28, -19, 28, -8),
                        line(8, stairs, 27, 19, 27, 9),
                        line(9, hall, 28, -8, 28, 0, 27, 9),
                        line(
                                10,
                                Map.of(
                                        "highway", "footway", "tunnel", "yes", "level", "-1",
                                        "access", "private"),
                                28,
                                0,
                                38,
                                7),
                        line(
                                11,
                                Map.of(
                                        "highway",
                                        "residential",
                                        "surface",
                                        "asphalt",
                                        "sidewalk",
                                        "no"),
                                -40,
                                0,
                                40,
                                0));
        var plan =
                GenerationPlan.create(
                        new Area(48.88, 2.35, 40),
                        new MapData(
                                features,
                                List.of(),
                                List.of(),
                                new Elevation(40, new double[2][2]),
                                "fixture"),
                        RegionalStyle.GENERAL,
                        64,
                        -64,
                        319);
        int railY = MetroStations.railY(plan, features.getFirst(), new Point(0, -1));
        helper.assertTrue(
                MetroStations.block(plan, plan.index(0, -1), railY + 1).is(BlockTags.RAILS),
                "Rail conservé sous la voûte.");
        helper.assertTrue(
                MetroStations.block(plan, plan.index(0, 0), 64).is(Blocks.GRAY_CONCRETE),
                "Chaussée conservée au-dessus de la station.");
        helper.assertTrue(
                MetroStations.block(plan, plan.index(37, 6), 61).is(Blocks.STONE)
                        || MetroStations.block(plan, plan.index(37, 6), 61).is(Blocks.DIRT),
                "Accès privé exclu.");
        var walked = walk(plan, new BlockPos(28, 64, -19));
        for (int z : new int[] {-5, 6})
            helper.assertTrue(
                    walked.contains(new BlockPos(0, railY + 1, z)),
                    "Accès de rue relié au quai à Z=" + z + " sans marcher sur les voies.");
        helper.assertTrue(
                walked.contains(new BlockPos(27, 64, 19)), "Les deux accès publics communiquent.");
        helper.assertTrue(
                plan.roadLabels.stream().anyMatch(l -> l.lines().contains("République")),
                "Le nom de la station est inscrit.");
        helper.succeed();
    }

    @GameTest
    public void explicitDeepMetroRetainsItsRailElevationAndRespectsWorldFloor(
            GameTestHelper helper) {
        var track =
                line(
                        801,
                        Map.of("railway", "subway", "tunnel", "yes", "level", "-9", "depth", "43"),
                        -40,
                        0,
                        40,
                        0);
        var platform =
                line(
                        802,
                        Map.of(
                                "railway",
                                "platform",
                                "location",
                                "underground",
                                "level",
                                "-9",
                                "depth",
                                "43"),
                        -15,
                        3,
                        15,
                        3,
                        15,
                        6,
                        -15,
                        6,
                        -15,
                        3);
        var data =
                new MapData(
                        List.of(track, platform),
                        List.of(),
                        List.of(),
                        new Elevation(32, new double[2][2]),
                        "fixture");
        var area = new Area(48.88, 2.35, 32);
        var deep = GenerationPlan.create(area, data, RegionalStyle.GENERAL, 80, -64, 319);
        helper.assertTrue(
                deep.bottom == 34
                        && MetroStations.block(deep, deep.index(0, 0), 38).is(BlockTags.RAILS),
                "La voie du métro conserve les 43 m de profondeur déclarés sous la rue.");
        var limited = GenerationPlan.create(area, data, RegionalStyle.GENERAL, -37, -64, 319);
        helper.assertTrue(
                limited.bottom == -64
                        && MetroStations.block(limited, limited.index(0, 0), -61)
                                .is(BlockTags.RAILS),
                "La galerie profonde garde son radier dans les limites d'une dimension peu"
                        + " profonde.");
        var ordinary =
                line(
                        803,
                        Map.of("highway", "primary", "layer", "-5", "tunnel", "yes"),
                        -40,
                        0,
                        40,
                        0);
        helper.assertTrue(
                MetroStations.subsurfaceReserve(List.of(ordinary), 32) == 21,
                "Une route souterraine conserve la réserve de terrain ordinaire.");
        var unqualified = line(804, Map.of("railway", "subway"), -40, 0, 40, 0);
        var cutting =
                line(
                        805,
                        Map.of("railway", "subway", "cutting", "yes", "layer", "-1"),
                        -40,
                        0,
                        40,
                        0);
        helper.assertTrue(
                MetroStations.buriedRail(unqualified) && !MetroStations.buriedRail(cutting),
                "Les anciens axes métro restent souterrains et une tranchée ouverte garde son ciel"
                    + " libre.");
        helper.succeed();
    }

    private static HashSet<BlockPos> walk(GenerationPlan plan, BlockPos start) {
        var seen = new HashSet<BlockPos>();
        var next = new ArrayDeque<BlockPos>();
        next.add(start);
        seen.add(start);
        while (!next.isEmpty()) {
            var p = next.removeFirst();
            for (var dir : net.minecraft.core.Direction.Plane.HORIZONTAL)
                for (int d = -1; d <= 1; d++) {
                    var cell = p.relative(dir).offset(0, d, 0);
                    if (Math.abs(cell.getX()) > 38
                            || Math.abs(cell.getZ()) > 23
                            || seen.contains(cell)) continue;
                    int i = plan.index(cell.getX(), cell.getZ()), y = cell.getY();
                    var floor = MetroStations.block(plan, i, y);
                    if (floor.isAir()
                            || floor.is(BlockTags.RAILS)
                            || !MetroStations.block(plan, i, y + 1).isAir()
                            || !MetroStations.block(plan, i, y + 2).isAir()) continue;
                    seen.add(cell);
                    next.add(cell);
                }
        }
        return seen;
    }

    private static Feature line(long id, Map<String, String> tags, double... xy) {
        var pts = new java.util.ArrayList<Point>();
        for (int i = 0; i < xy.length; i += 2) pts.add(new Point(xy[i], xy[i + 1]));
        return new Feature(id, tags, List.copyOf(pts));
    }
}
