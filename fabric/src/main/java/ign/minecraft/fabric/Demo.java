package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class Demo {
    static final Area AREA = new Area(48.584, 7.748, 48);

    static MapData data() {
        var routes = List.of(
            feature(1, Map.of("highway", "residential", "sidewalk", "both"), -48, -19, 9, -19, 30, -18, 53, -7),
            feature(2, Map.of("highway", "residential", "sidewalk", "both"), -26, -48, -26, -19, -25, -5),
            feature(3, Map.of("highway", "secondary", "bridge", "viaduct", "layer", "2", "sidewalk", "both"),
                -48, 0, -21, 0, 0, 0, 25, 0, 48, 0),
            feature(4, Map.of("highway", "unclassified", "tunnel", "yes", "sidewalk", "no", "width", "6"),
                20, -35, 18, -18, 18, 6, 20, 28, 20, 41),
            feature(5, Map.of("railway", "rail"), -48, 27, -17, 27, -4, 20, 5, 20),
            feature(6, Map.of("railway", "rail", "bridge", "yes"), 5, 20, 25, 20, 48, 20),
            feature(7, Map.of("highway", "footway", "surface", "sett"), -48, -1, -35, -1, -31, -8));
        var water = List.of(new Water(feature(20, Map.of("natural", "water"),
            -3, -11, 6, -11, 8, 24, 6, 49, -4, 49, -2, 22, -3, -11), true, List.of()));
        var buildings = new ArrayList<Building>();
        for (int i = 0; i < 5; i++) {
            int x = -46 + i * 11;
            buildings.add(new Building(feature(100 + i, Map.of("building", "house", "building:levels", i % 2 == 0 ? "2" : "3",
                "roof:shape", i % 2 == 0 ? "gabled" : "hipped"), x, -42, x + 8, -42, x + 8, -29, x, -29, x, -42), List.of()));
        }
        buildings.add(new Building(feature(106, Map.of("building", "apartments", "building:levels", "5", "roof:shape", "flat"),
            27, -42, 44, -42, 44, -26, 27, -26, 27, -42),
            List.of(List.of(new Point(32, -38), new Point(39, -38), new Point(39, -31), new Point(32, -31), new Point(32, -38)))));
        buildings.add(new Building(feature(107, Map.of("building", "industrial", "building:material", "brick"),
            -42, 35, -18, 35, -18, 47, -42, 47, -42, 35), List.of()));
        double[][] samples = new double[13][13];
        for (int z = 0; z < samples.length; z++) {
            for (int x = 0; x < samples[z].length; x++) {
                samples[z][x] = -3 * Math.exp(-Math.pow((x - 6) / 1.5, 2)) + 0.6 * Math.cos(z * 0.5);
            }
        }
        return new MapData(routes, buildings, water, new Elevation(AREA.radius(), samples), "démonstration hors ligne");
    }

    private static Feature feature(long id, Map<String, String> tags, double... coordinates) {
        List<Point> points = new ArrayList<>();
        for (int i = 0; i < coordinates.length; i += 2) {
            points.add(new Point(coordinates[i], coordinates[i + 1]));
        }
        return new Feature(id, tags, points);
    }

    private Demo() {}
}
