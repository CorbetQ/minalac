package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RoadSurveyTest {
    private static String road(String id, int level, int z, double width, boolean reverse) {
        String coords = reverse ? "[0.0002,0,%d],[-0.0002,0,%d]" : "[-0.0002,0,%d],[0.0002,0,%d]";
        return """
            {"type":"Feature","properties":{"cleabs":"%s","etat_de_l_objet":"En service","nature":"Type autoroutier",
            "position_par_rapport_au_sol":"%d","sens_de_circulation":"Sens direct","cpx_numero":"A11","largeur_de_chaussee":%s},
            "geometry":{"type":"LineString","coordinates":[%s]}}
            """.formatted(id, level, width, coords.formatted(z, z + 2));
    }

    @Test
    void matchesLevelTravelDirectionAndRoadNumberBeforeInterpolatingHeight() throws Exception {
        var zone = new Area(0, 0, 32);
        var line = List.of(new Point(-20, 0), new Point(20, 0));
        var tunnel = new Feature(1, Map.of("highway","motorway","ref","A 11","tunnel","yes","layer","-5"), line);
        var bridge = new Feature(2, Map.of("highway","motorway","ref","A11","bridge","yes"), line);
        var differentRoute = new Feature(3, Map.of("highway","motorway","ref","A10","bridge","yes"), line);
        String json = "{\"type\":\"FeatureCollection\",\"features\":[" + road("opposite", -1, 50, 8, true)
            + "," + road("under", -1, 20, 10, false) + "," + road("over", 1, 40, 9, false) + "]}";
        var features = RoadSurvey.attach(zone, List.of(tunnel, bridge, differentRoute), json);
        var survey = features.getFirst().roadSurvey();
        assertEquals(List.of("under"), survey.sourceIds());
        assertEquals(10, survey.width());
        assertEquals(21, survey.elevationAt(new Point(0, 1)), 0.01);
        assertTrue(Double.isNaN(survey.elevationAt(new Point(0, 8))));
        assertEquals(41, features.get(1).roadSurvey().elevationAt(new Point(0, 0)), 0.01);
        assertNull(features.get(2).roadSurvey());
    }

    @Test
    void discardsIgnNoDataHeightsAndKeepsTheObservedWidth() throws Exception {
        var area = new Area(0, 0, 32);
        var road = new Feature(5, Map.of("highway","motorway"), List.of(new Point(-15, 0), new Point(15, 0)));
        String json = "{\"type\":\"FeatureCollection\",\"features\":[" + road("no-z", 0, -1000, 8, false) + "]}";
        var survey = RoadSurvey.attach(area, List.of(road), json).getFirst().roadSurvey();
        assertTrue(Double.isNaN(survey.elevationAt(new Point(0, 0))));
        assertEquals(8, survey.width());
    }
}
