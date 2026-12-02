package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;

public final class StationBuildingGameTest {
    @GameTest
    public void publicConcourseConnectsSurveyedDoorsAndRetainsClosedRooms(GameTestHelper helper) {
        Feature station = rectangle(21, Map.of("building", "train_station", "height", "13"), -14, -8, 14, 8);
        var hall = rectangle(31, Map.of("indoor", "area", "level", "0"), -14, -8, 14, 8);
        var privateRoom = rectangle(32, Map.of("indoor", "room", "level", "0", "access", "no"), -5, -2, 4, 6);
        var main =
            new Feature(41, Map.of("entrance", "main", "door", "sliding", "level", "0"), List.of(new Point(-9, -8)));
        var exit =
            new Feature(42, Map.of("entrance", "yes", "door", "sliding", "level", "0"), List.of(new Point(9, 8)));
        var platform = rectangle(45, Map.of("railway", "platform", "ref", "A"), -16, 8, 16, 14);
        var house = rectangle(51, Map.of("building", "house", "height", "8"), 18, -5, 25, 5);
        var data = new MapData(List.of(main, exit, hall, privateRoom, platform),
            List.of(new Building(station, List.of()), new Building(house, List.of())), List.of(),
            new Elevation(32, new double[2][2]), "fixture");
        var plan =
            GenerationPlan.create(new Area(47.4646, -0.5567, 32), data, RegionalStyle.VAL_DE_LOIRE, 64, -64, 319);
        helper.assertTrue(walkThrough(plan), "Le parvis et le quai communiquent par le hall, avec 2 blocs libres.");
        helper.assertTrue(!air(plan, 0, 66, -2), "La cloison du local technique reste fermée.");
        helper.assertTrue(air(plan, 10, 69, 0), "Le volume du hall conserve sa double hauteur.");
        var isolated =
            new MapData(List.of(), List.of(new Building(house, List.of())), List.of(), data.elevation(), "fixture");
        var reference =
            GenerationPlan.create(new Area(47.4646, -0.5567, 32), isolated, RegionalStyle.VAL_DE_LOIRE, 64, -64, 319);
        for (int z = -5; z < 5; z++) {
            for (int x = 18; x < 25; x++) {
                int i = plan.index(x, z);
                short[] actual = plan.columns[i], expected = reference.columns[i];
                helper.assertTrue(actual.length == expected.length, "L’immeuble voisin garde ses hauteurs de colonne.");
                for (int row = 0; row < actual.length; row++) {
                    helper.assertTrue(plan.state(actual[row]).equals(reference.state(expected[row])),
                        "L’immeuble ordinaire voisin conserve chaque bloc du rendu d’origine.");
                }
            }
        }
        helper.succeed();
    }

    @GameTest
    public void connectsMappedPassengerUnderpassWithoutRemovingTrackSupport(GameTestHelper helper) {
        Feature station = rectangle(100, Map.of("building", "train_station", "height", "9"), -14, -17, 14, -4);
        Feature gallery = rectangle(101, Map.of("indoor", "corridor", "level", "-1"), -3, -10, 3, 15);
        Feature entrance = new Feature(102, Map.of("entrance", "main", "level", "0"), List.of(new Point(8, -17)));
        Feature track = new Feature(103, Map.of("railway", "rail"), List.of(new Point(-30, 1), new Point(30, 1)));
        Feature platform = rectangle(104, Map.of("railway", "platform", "ref", "B"), -14, 7, 15, 17);
        Feature hallStairs = new Feature(105, Map.of("highway", "steps", "level", "-1;0", "incline", "up"),
            List.of(new Point(0, -8), new Point(8, -8)));
        Feature islandStairs = new Feature(106, Map.of("highway", "steps", "level", "-1;0", "incline", "up"),
            List.of(new Point(0, 12), new Point(8, 12)));
        var data = new MapData(List.of(gallery, entrance, track, platform, hallStairs, islandStairs),
            List.of(new Building(station, List.of())), List.of(), new Elevation(32, new double[2][2]), "fixture");
        var plan =
            GenerationPlan.create(new Area(47.4646, -0.5567, 32), data, RegionalStyle.VAL_DE_LOIRE, 64, -64, 319);
        for (int z = -8; z <= 12; z++) {
            helper.assertTrue(
                air(plan, 0, 60, z) && air(plan, 0, 61, z), "Le passage sous voies conserve son gabarit à Z=" + z);
        }
        short[] trackColumn = plan.columns[plan.index(0, 1)];
        helper.assertTrue(
            plan.state(trackColumn[65 - plan.bottom]).is(BlockTags.RAILS) && !air(plan, 0, 64, 1) && !air(plan, 0, 63, 1),
            "Le rail, son assise et le plafond du souterrain sont distincts et continus.");
        for (int x = 1; x < 8; x++) {
            int y = 59 + (int) Math.round(x * 5 / 8.0);
            helper.assertTrue(!air(plan, x, y, -8) && air(plan, x, y + 1, -8) && air(plan, x, y + 2, -8),
                "L’escalier du hall monte continûment jusqu’au niveau de la gare.");
        }
        for (int z : new int[] {-8, 12}) {
            short[] landing = plan.columns[plan.index(8, z)];
            var topStep = plan.state(landing[64 - plan.bottom]);
            helper.assertTrue(topStep.is(BlockTags.STAIRS) && topStep.getValue(StairBlock.FACING) == Direction.EAST,
                "La dernière contremarche conserve deux demi-pas, au hall comme au quai.");
        }
        short[] stairWall = plan.columns[plan.index(4, 14)];
        helper.assertTrue(plan.state(stairWall[63 - plan.bottom]).is(Blocks.SMOOTH_QUARTZ),
            "La terre exposée au bord de l’escalier est habillée au droit du quai.");
        helper.succeed();
    }

    private static boolean walkThrough(GenerationPlan plan) {
        var queue = new ArrayDeque<int[]>();
        queue.add(new int[] {-9, -9});
        boolean[] seen = new boolean[plan.ground.length];
        int[][] steps = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!queue.isEmpty()) {
            int[] p = queue.removeFirst();
            int x = p[0], z = p[1];
            if (x == 9 && z == 9) return true;
            for (int[] d : steps) {
                int nx = x + d[0], nz = z + d[1];
                // The only permitted exterior cells are the two thresholds.
                if (nx < -13 || nx > 13 || nz < -9 || nz > 9 || nz == -9 && nx != -9 || nz == 9 && nx != 9) continue;
                int index = plan.index(nx, nz);
                if (seen[index] || !air(plan, nx, 65, nz) || !air(plan, nx, 66, nz)) continue;
                seen[index] = true;
                queue.add(new int[] {nx, nz});
            }
        }
        return false;
    }

    private static boolean air(GenerationPlan plan, int x, int y, int z) {
        short[] col = plan.columns[plan.index(x, z)];
        return y - plan.bottom >= col.length || plan.state(col[y - plan.bottom]).is(Blocks.AIR);
    }

    private static Feature rectangle(long id, Map<String, String> tags, int l, int t, int r, int b) {
        return new Feature(
            id, tags, List.of(new Point(l, t), new Point(r, t), new Point(r, b), new Point(l, b), new Point(l, t)));
    }
}
