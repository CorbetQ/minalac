package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

public final class InterchangeGameTest {
    @GameTest
    public void surveyedDeckAndThreeLaneRamp(GameTestHelper helper) throws IOException {
        var zone = new Area(0, 0, 32);
        var deck = new Feature(12, Map.of("highway","motorway","bridge","yes","lanes","2","oneway","yes",
            "bridge:structure","beam","bridge:material","steel","bridge:colour","blue"),
            List.of(new Point(-32,0), new Point(32,0)));
        var ramp = new Feature(13, Map.of("highway","motorway_link","lanes","3","oneway","yes"),
            List.of(new Point(0,-32), new Point(0,32)));
        String surveys = """
            {"type":"FeatureCollection","features":[
            {"type":"Feature","properties":{"cleabs":"upper","nature":"Type autoroutier","etat_de_l_objet":"En service",
              "position_par_rapport_au_sol":"1","largeur_de_chaussee":10},"geometry":{"type":"LineString",
              "coordinates":[[-0.00029,0,105],[0,0,109],[0.00029,0,106]]}},
            {"type":"Feature","properties":{"cleabs":"lower","nature":"Bretelle","etat_de_l_objet":"En service",
              "position_par_rapport_au_sol":"0","largeur_de_chaussee":9},"geometry":{"type":"LineString",
              "coordinates":[[0,0.00029,102],[0,-0.00029,102]]}}]}
            """;
        var data = new MapData(RoadSurvey.attach(zone, List.of(deck, ramp), surveys), List.of(), List.of(),
            new Elevation(32, new double[][]{{100,100},{100,100}}), "test");
        var plan = GenerationPlan.create(zone, data, RegionalStyle.ATLANTIQUE, 80, -64, 319);
        helper.assertTrue(plan.roadDeck[plan.index(0,0)] == 82 && asphalt(block(plan,0,89,0)),
            "Les chaussées utilisent leurs altitudes XYZ respectives au croisement.");
        for (int y = 83; y <= 86; y++) helper.assertTrue(block(plan,0,y,0).isAir(), "Gabarit libre sous les poutres.");
        helper.assertTrue(block(plan,0,88,0).is(Blocks.BLUE_CONCRETE), "Poutre métallique bleue sous la dalle.");
        helper.assertTrue(asphalt(block(plan,-24,86,0)) && asphalt(block(plan,24,87,0)),
            "Le profil longitudinal suit les deux pentes distinctes du tablier.");
        int deckWidth = 0;
        for (int z = -7; z <= 7; z++) if (asphalt(block(plan,0,89,z))) deckWidth++;
        helper.assertTrue(deckWidth == 10, "La chaussée mesurée à dix mètres occupe dix colonnes.");
        // The dash starts at z = -32 and repeats every twelve metres. Only two offsets delimit three lanes.
        for (int x = -2; x <= 2; x++) {
            helper.assertTrue(block(plan,x,82,17).is(Blocks.WHITE_CONCRETE) == (Math.abs(x) == 2),
                "Les deux séparations de la bretelle laissent le centre de la voie médiane libre.");
        }
        helper.succeed();
    }

    @GameTest
    public void upperSupportsClearTheLowerBridge(GameTestHelper helper) {
        var lower = new Feature(1, Map.of("highway","secondary","bridge","yes","width","7","layer","1"),
            List.of(new Point(0,-26), new Point(0,26)));
        var upper = new Feature(2, Map.of("highway","primary","bridge","yes","width","6","layer","2"),
            List.of(new Point(-26,0), new Point(26,0)));
        var zone = new Area(0, 0, 32);
        var data = new MapData(List.of(lower,upper), List.of(), List.of(), new Elevation(32, new double[2][2]), "test");
        var plan = GenerationPlan.create(zone, data, RegionalStyle.ATLANTIQUE, 80, -64, 319);
        helper.assertTrue(asphalt(block(plan,0,84,0)), "Le tablier inférieur reste présent.");
        helper.assertTrue(block(plan,0,85,0).isAir() && block(plan,0,86,0).isAir() && block(plan,0,87,0).isAir(),
            "Ni les arcs ni les piles du tablier supérieur ne traversent celui du dessous.");
        helper.succeed();
    }

    @GameTest
    public void medianOnlyBetweenOpposingMotorwaysOnOneDeck(GameTestHelper helper) {
        var zone = new Area(0, 0, 32);
        var road = Map.of("highway","motorway","oneway","yes","bridge","yes","width","10","lanes","2");
        var eastbound = new Feature(31, road, List.of(new Point(-25,5), new Point(25,5)));
        var westbound = new Feature(32, road, List.of(new Point(25,-5), new Point(-25,-5)));
        var sameDirection = new Feature(32, road, List.of(new Point(-25,-5), new Point(25,-5)));
        var outline = new Feature(33, Map.of("man_made","bridge","layer","1"),
            List.of(new Point(-25,-10), new Point(25,-10), new Point(25,10), new Point(-25,10), new Point(-25,-10)));
        for (Feature other : List.of(westbound, sameDirection)) {
            var data = new MapData(List.of(eastbound,other,outline), List.of(), List.of(),
                new Elevation(32, new double[2][2]), "test");
            var plan = GenerationPlan.create(zone, data, RegionalStyle.ATLANTIQUE, 80, -64, 319);
            for (int x = -10; x <= 10; x++) {
                int median = 0;
                for (int z = -8; z <= 8; z++) {
                    if (block(plan,x,85,z).is(Blocks.ANDESITE_WALL)) {
                        helper.assertTrue(Math.abs(z) <= 1, "Le séparateur se trouve à la frontière des deux sens.");
                        median++;
                    }
                }
                helper.assertTrue(median == (other == westbound ? 1 : 0), "Un séparateur fin entre sens opposés seulement.");
                for (int z : new int[]{-7,-3,3,7}) {
                    helper.assertTrue(asphalt(block(plan,x,84,z)) && block(plan,x,85,z).isAir(), "Les quatre voies restent libres.");
                }
            }
        }
        helper.succeed();
    }

    private static boolean asphalt(BlockState state) {
        return state.is(Blocks.GRAY_CONCRETE) || state.is(Blocks.WHITE_CONCRETE) || state.is(Blocks.LIGHT_GRAY_CONCRETE);
    }

    private static BlockState block(GenerationPlan plan, int x, int y, int z) {
        short[] c = plan.columns[plan.index(x,z)];
        return y - plan.bottom < c.length ? plan.state(c[y - plan.bottom]) : Blocks.AIR.defaultBlockState();
    }
}
