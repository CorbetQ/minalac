package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Longitudinal deck elevation on the OSM centreline, in the same datum as the terrain. */
final class BridgeProfile {
    private record Station(double distance, double y) {}

    private final List<Station> survey;
    private final List<Station> lidar;
    private final double nominalRise;

    private BridgeProfile(List<Station> survey, List<Station> lidar, double nominalRise) {
        this.survey = survey;
        this.lidar = lidar;
        this.nominalRise = nominalRise;
    }

    static BridgeProfile sample(GenerationPlan plan, Feature feature, int layer, boolean viaduct) {
        var survey = new ArrayList<Station>();
        var lidar = new ArrayList<Station>();
        for (var segment : Raster.segments(feature.line(), plan.radius + 2)) {
            double from = segment.offset() + segment.clipStart() * segment.length();
            double to = segment.offset() + segment.clipEnd() * segment.length();
            // Include polygon edges and OSM way endpoints as well as regular intermediate stations.
            int steps = Math.max(1, (int) Math.ceil((to - from) / 4));
            for (int step = 0; step <= steps; step++) {
                double d = lerp((double) step / steps, from, to);
                Point p = segment.at((d - segment.offset()) / segment.length());
                if (feature.roadSurvey() != null) {
                    double metres = feature.roadSurvey().elevationAt(p);
                    if (Double.isFinite(metres)) {
                        add(survey, d, plan.worldElevation(metres));
                        continue;
                    }
                }
                if (!plan.surface.available()) continue;
                double nx = (segment.a().z() - segment.b().z()) / segment.length();
                double nz = (segment.b().x() - segment.a().x()) / segment.length();
                double[] section = new double[5];
                int n = 0;
                for (int side = -2; side <= 2; side++) {
                    int x = (int) Math.round(p.x() + nx * side);
                    int z = (int) Math.round(p.z() + nz * side);
                    if (!plan.contains(x, z)) continue;
                    var kind = plan.surface.kindAt(x, z);
                    if (kind == SurfaceModel.Kind.VEGETATION || kind == SurfaceModel.Kind.BUILDING) continue;
                    float h = plan.surface.heightAt(x,z);
                    if (Float.isFinite(h) && h >= 0.3 && h <= 55)
                        section[n++] = plan.surveyGround(plan.index(x,z)) + h * plan.reliefScale;
                }
                if (n >= 3) {
                    Arrays.sort(section, 0, n);
                    add(lidar, d, section[n / 2]);
                }
            }
        }
        // Suppress isolated vehicles and overhead features before interpolating LiDAR-only spans.
        var filtered = new ArrayList<Station>();
        for (int i = 0; i < lidar.size(); i++) {
            var s = lidar.get(i);
            if (i > 0 && i < lidar.size() - 1) {
                var a = lidar.get(i - 1);
                var b = lidar.get(i + 1);
                if (b.distance - a.distance <= 12 && (s.y > Math.max(a.y,b.y) + 1 || s.y < Math.min(a.y,b.y) - 1)) continue;
            }
            filtered.add(s);
        }
        return new BridgeProfile(survey, filtered, (viaduct ? 8 : 4) + (layer - 1) * 3);
    }

    private static void add(List<Station> stations, double distance, double y) {
        if (stations.isEmpty() || distance > stations.getLast().distance + 0.001) stations.add(new Station(distance,y));
    }

    private static double interpolate(List<Station> stations, double d) {
        if (stations.size() < 2) return Double.NaN;
        int low = 0, high = stations.size() - 1;
        if (d < stations.getFirst().distance || d > stations.getLast().distance) return Double.NaN;
        while (high - low > 1) {
            int mid = (low + high) >>> 1;
            if (stations.get(mid).distance < d) low = mid;
            else high = mid;
        }
        var a = stations.get(low);
        var b = stations.get(high);
        if (d == a.distance) return a.y;
        if (d == b.distance) return b.y;
        return b.distance - a.distance <= 40 ? lerp((d - a.distance) / (b.distance - a.distance), a.y, b.y) : Double.NaN;
    }

    int deck(double progress, double abutmentGrade, double fromEnd, boolean rail) {
        double y = interpolate(survey, progress);
        if (!Double.isFinite(y)) y = interpolate(lidar, progress);
        if (Double.isFinite(y)) return (int) Math.round(y);
        double ramp = Math.min(1, Math.max(0, fromEnd) / Math.max(6, nominalRise * (rail ? 5 : 3)));
        return (int) Math.round(abutmentGrade + nominalRise * ramp);
    }
}
