package ign.minecraft.fabric;

import java.util.List;
import java.util.Map;

final class Geography {
    // One block per metre in a local east/south projection, centred on the command.
    private static final double METRES_PER_DEGREE = Math.PI * 6_371_008.8 / 180;
    static final int MAX_RADIUS = 256;

    record Point(double x, double z) {
        double distance(Point other) {
            return Math.hypot(x - other.x, z - other.z);
        }
    }

    record Area(double latitude, double longitude, int radius) {
        Area {
            if (!Double.isFinite(latitude) || !Double.isFinite(longitude) || Math.abs(latitude) > 80
                || radius < 32 || radius > MAX_RADIUS
                || Math.abs(longitude) + (radius + 12) / eastMetres(latitude) >= 180) {
                throw new IllegalArgumentException("Latitude −80 à 80, rayon 32 à 256 m et zone sans passage à l’antiméridien.");
            }
        }

        Point project(double lat, double lon) {
            return new Point((lon - longitude) * eastMetres(latitude), (latitude - lat) * METRES_PER_DEGREE);
        }

        double lat(double z) {
            return latitude - z / METRES_PER_DEGREE;
        }

        double lon(double x) {
            return longitude + x / eastMetres(latitude);
        }
    }

    record Feature(long id, Map<String, String> tags, List<Point> line, List<List<Point>> holes, RoadSurvey roadSurvey) {
        Feature(long id, Map<String, String> tags, List<Point> line, List<List<Point>> holes) {
            this(id, tags, line, holes, null);
        }

        Feature(long id, Map<String, String> tags, List<Point> line) {
            this(id, tags, line, List.of());
        }

        String tag(String key) {
            return tags.getOrDefault(key, "");
        }

        boolean tagged(String key) {
            return tags.containsKey(key) && !tag(key).equals("no");
        }

        int numeric(String key, int fallback, int minimum, int maximum) {
            return Quantity.read(tag(key), fallback, minimum, maximum);
        }
    }

    record Building(Feature feature, List<List<Point>> holes) {}

    record Water(Feature feature, boolean polygon, List<List<Point>> holes) {}

    record MapData(List<Feature> transport, List<Building> buildings, List<Water> water,
                   Elevation elevation, String source, Imagery imagery, SurfaceModel surface, Landscape landscape) {
        MapData(List<Feature> transport, List<Building> buildings, List<Water> water, Elevation elevation, String source) {
            this(transport, buildings, water, elevation, source, Imagery.NONE, SurfaceModel.NONE, Landscape.empty());
        }
    }

    record Elevation(int radius, double[][] samples) {
        double at(double x, double z) {
            int steps = samples.length - 1;
            double column = Math.clamp((x + radius) / (radius * 2.0) * steps, 0, steps);
            double row = Math.clamp((z + radius) / (radius * 2.0) * steps, 0, steps);
            int i = Math.min((int) column, steps - 1);
            int j = Math.min((int) row, steps - 1);
            double north = lerp(column - i, samples[j][i], samples[j][i + 1]);
            double south = lerp(column - i, samples[j + 1][i], samples[j + 1][i + 1]);
            return lerp(row - j, north, south);
        }
    }

    static double lerp(double fraction, double first, double last) {
        return first + (last - first) * fraction;
    }

    private static double eastMetres(double latitude) {
        return METRES_PER_DEGREE * Math.cos(Math.toRadians(latitude));
    }

    private static class Quantity {
        private static final java.util.regex.Pattern MEASUREMENT =
            java.util.regex.Pattern.compile("([+-]?\\d+(?:[.,]\\d+)?)\\s*(m|ft|')?");

        static int read(String text, int fallback, int minimum, int maximum) {
            var match = MEASUREMENT.matcher(text.strip());
            if (!match.matches()) {
                return fallback;
            }
            double value = Double.parseDouble(match.group(1).replace(',', '.'));
            String unit = match.group(2);
            if ("ft".equals(unit) || "'".equals(unit)) {
                value *= 0.3048;
            }
            return (int) Math.clamp(Math.round(value), minimum, maximum);
        }
    }

    private Geography() {}
}
