package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.Blocks;

import java.util.List;
import java.util.Map;

public final class SurfacePlatformGameTest {
    @GameTest
    public void elevatedTramAndStationUnderneathUseDifferentBoardingLevels(GameTestHelper helper) {
        var train =
                new Feature(
                        1, Map.of("railway", "rail"), List.of(new Point(-32, 0), new Point(32, 0)));
        var tram =
                new Feature(
                        2,
                        Map.of("railway", "tram", "bridge", "yes", "layer", "1"),
                        List.of(new Point(0, -32), new Point(0, 32)));
        var stop =
                new Feature(
                        3,
                        Map.of(
                                "railway",
                                "tram_stop",
                                "tram",
                                "yes",
                                "name",
                                "Les Gares",
                                "route_ref",
                                "A → Gare;C → Centre"),
                        List.of(new Point(0, -2)));
        var lower =
                new Feature(
                        4,
                        Map.of("railway", "platform", "ref", "A", "tactile_paving", "yes"),
                        List.of(
                                new Point(-25, 2),
                                new Point(25, 2),
                                new Point(25, 5),
                                new Point(-25, 5),
                                new Point(-25, 2)));
        var upper =
                new Feature(
                        5,
                        Map.of(
                                "public_transport",
                                "platform",
                                "name",
                                "Les Gares",
                                "shelter",
                                "yes",
                                "bridge",
                                "yes",
                                "layer",
                                "1",
                                "tactile_paving",
                                "yes"),
                        List.of(new Point(3, -14), new Point(3, 14)));
        var roof =
                new Feature(
                        6,
                        Map.of("building", "roof", "amenity", "shelter", "layer", "2"),
                        List.of(
                                new Point(2, -8),
                                new Point(5, -8),
                                new Point(5, 7),
                                new Point(2, 7),
                                new Point(2, -8)));
        var data =
                new MapData(
                        List.of(train, tram, stop, lower, upper, roof),
                        List.of(new Building(roof, List.of())),
                        List.of(),
                        new Elevation(32, new double[2][2]),
                        "test");
        var plan =
                GenerationPlan.create(
                        new Area(47, 0, 32), data, RegionalStyle.GENERAL, 80, -64, 319);
        int trainY = Integer.MIN_VALUE, tramY = Integer.MIN_VALUE;
        short[] col = plan.columns[plan.index(0, 0)];
        for (int h = 0; h < col.length; h++)
            if (plan.state(col[h]).getBlock() instanceof BaseRailBlock) {
                if (trainY == Integer.MIN_VALUE) trainY = h + plan.bottom;
                else tramY = h + plan.bottom;
            }
        helper.assertTrue(
                trainY != Integer.MIN_VALUE && tramY >= trainY + 4,
                "Les voies des deux niveaux restent en place.");
        helper.assertTrue(
                plan.roadLabels.stream().anyMatch(l -> l.lines().contains("Les Gares")),
                "Nom de l’arrêt sur le quai supérieur.");
        var overhead = plan.columns[plan.index(3, 2)];
        helper.assertTrue(
                overhead.length > tramY + 4 - plan.bottom
                        && plan.state(overhead[tramY + 4 - plan.bottom])
                                .is(Blocks.LIGHT_BLUE_STAINED_GLASS),
                "Marquise vitrée implantée au niveau du tram.");
        helper.succeed();
    }

    @GameTest
    public void sharedTramBridgeUsesOneSurveyedDeck(GameTestHelper helper) throws java.io.IOException {
        var zone = new Area(47, 0, 32);
        var tram = new Feature(21, Map.of("railway", "tram", "bridge", "yes", "layer", "1"),
                List.of(new Point(0,-24), new Point(0,24)));
        var survey = """
                {"type":"FeatureCollection","features":[{"properties":{"cleabs":"test-survey","nature":"Tramway","etat_de_l_objet":"En service",
                "position_par_rapport_au_sol":"1"},"geometry":{"type":"LineString","coordinates":[[0,%s,8],[0,%s,8]]}}]}
                """.formatted(zone.lat(-24),zone.lat(24));
        var sampled = RoadSurvey.attach(zone,List.of(tram),survey,true).getFirst();
        helper.assertTrue(sampled.roadSurvey() != null,"Tracé du tram associé à la cote mesurée.");
        var walk = new Feature(22,Map.of("highway","footway","bridge","yes","layer","1","surface","paving_stones","width","4"),
                List.of(new Point(4,-22),new Point(4,22)));
        var outline = new Feature(23,Map.of("man_made","bridge","layer","1"),
                List.of(new Point(-3,-25),new Point(8,-25),new Point(8,25),new Point(-3,25),new Point(-3,-25)));
        var lower = new Feature(24,Map.of("railway","rail"),List.of(new Point(-26,0),new Point(26,0)));
        var data = new MapData(List.of(sampled,walk,outline,lower),List.of(),List.of(),new Elevation(32,new double[2][2]),"test");
        var plan = GenerationPlan.create(zone,data,RegionalStyle.GENERAL,80,-64,319);
        helper.assertTrue(block(plan,0,89,0).getBlock() instanceof BaseRailBlock,"Rail du tram sur le tablier mesuré.");
        helper.assertTrue(block(plan,4,88,0).is(Blocks.STONE_BRICKS),"Chemin piéton au même niveau que le support du tram.");
        helper.assertTrue(block(plan,3,89,0).isAir() && block(plan,5,89,0).isAir(),"La rive intérieure du chemin reste libre.");
        helper.assertTrue(block(plan,4,81,0).getBlock() instanceof BaseRailBlock
                && block(plan,4,82,0).isAir() && block(plan,4,83,0).isAir(),"Voie inférieure et gabarit conservés.");
        helper.succeed();
    }

    private static net.minecraft.world.level.block.state.BlockState block(GenerationPlan plan,int x,int y,int z) {
        short[] col=plan.columns[plan.index(x,z)];
        int row=y-plan.bottom;
        return row<0 || row>=col.length ? Blocks.AIR.defaultBlockState() : plan.state(col[row]);
    }

    @GameTest
    public void concaveStationCanopyFollowsPlatformFootprint(GameTestHelper helper) {
        var platform =
                new Feature(
                        10,
                        Map.of("railway", "platform"),
                        List.of(
                                new Point(-26, -25),
                                new Point(-16, -25),
                                new Point(-16, 12),
                                new Point(25, 12),
                                new Point(25, 21),
                                new Point(-26, 21),
                                new Point(-26, -25)));
        var roofTags = Map.of("amenity", "shelter", "building", "roof");
        var roof =
                new Feature(
                        11,
                        roofTags,
                        List.of(
                                new Point(-25, -24),
                                new Point(-17, -24),
                                new Point(-17, 13),
                                new Point(24, 13),
                                new Point(24, 20),
                                new Point(-25, 20),
                                new Point(-25, -24)));
        var other =
                new Feature(
                        12,
                        roofTags,
                        List.of(
                                new Point(7, -15),
                                new Point(20, -15),
                                new Point(20, -7),
                                new Point(7, -7),
                                new Point(7, -15)));
        var features = List.of(platform, roof, other);
        var data =
                new MapData(
                        features,
                        List.of(),
                        List.of(),
                        new Elevation(32, new double[2][2]),
                        "test");
        var plan =
                GenerationPlan.create(
                        new Area(47, 0, 32), data, RegionalStyle.GENERAL, 80, -64, 319);
        var platforms = new SurfacePlatforms(plan, features);
        helper.assertTrue(
                platforms.hasShelter(roof),
                "Une marquise coudée portée par le quai reste ouverte.");
        helper.assertTrue(!platforms.hasShelter(other), "La toiture voisine reste indépendante.");
        helper.succeed();
    }
}
