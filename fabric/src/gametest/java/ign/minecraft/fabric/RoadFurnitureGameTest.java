package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;

public final class RoadFurnitureGameTest {
    @GameTest
    public void gantryKeepsRoadOpenAndUsesPhotographicLabels(GameTestHelper helper) {
        var road = new Feature(1, Map.of("highway","motorway_link","width","9"), List.of(new Point(-27, 0), new Point(27, 0)));
        var gantry = new Feature(2, Map.of("man_made","gantry","height","6","panel:left","Angers centre|C.H.U.",
            "panel:right","Centre de gros","panel:facing_yaw","-90"), List.of(new Point(0, 7), new Point(0, -7)));
        var median = new Feature(3, Map.of("barrier","jersey_barrier"), List.of(new Point(-24, 10), new Point(24, 10)));
        var data = new MapData(List.of(road, gantry, median), List.of(), List.of(), new Elevation(32, new double[2][2]), "test");
        var plan = GenerationPlan.create(new Area(48, 0, 32), data, RegionalStyle.GENERAL, 80, -64, 319);
        helper.assertTrue(plan.roadLabels.size() == 2, "Les deux directions photographiées sont lisibles sur panneaux.");
        for (int z = -3; z <= 3; z++) {
            var column = plan.columns[plan.index(0, z)];
            for (int y = 81; y <= 85; y++) {
                helper.assertTrue(plan.state(column[y-plan.bottom]).isAir(), "Gabarit libre sous le portique.");
            }
        }
        for (int x = -24; x <= 24; x++) {
            var column = plan.columns[plan.index(x, 10)];
            helper.assertTrue(plan.state(column[81-plan.bottom]).is(Blocks.SMOOTH_STONE), "Séparateur continu.");
        }
        helper.succeed();
    }
}
