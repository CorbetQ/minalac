package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Estimate deck clearance above the chord between abutments using the surface-height raster. */
record BridgeProfile(double rise, boolean measured) {
    static BridgeProfile sample(GenerationPlan plan, Feature feature, double length,
                                int startY, int endY, int layer, boolean viaduct) {
        List<Double> residuals = new ArrayList<>();
        for (var s : Raster.segments(feature.line(), plan.radius)) {
            double from = s.offset() + s.clipStart() * s.length();
            double to = s.offset() + s.clipEnd() * s.length();
            double nx = (s.a().z() - s.b().z()) / s.length();
            double nz = (s.b().x() - s.a().x()) / s.length();
            for (double d = Math.ceil(from / 4) * 4; d <= to; d += 4) {
                if (d < 5 || length - d < 5) continue;
                Point p = s.at((d - s.offset()) / s.length());
                double[] section = new double[5];
                int n = 0;
                for (int side = -2; side <= 2; side++) {
                    int x = (int) Math.round(p.x() + nx * side);
                    int z = (int) Math.round(p.z() + nz * side);
                    if (!plan.contains(x, z)) continue;
                    float h = plan.surface.heightAt(x,z);
                    if (Float.isFinite(h) && h >= 0.3 && h <= 55)
                        section[n++] = plan.groundAt(x,z) + h * plan.reliefScale;
                }
                if (n >= 3) {
                    Arrays.sort(section, 0, n);
                    residuals.add(section[n / 2] - lerp(d / length, startY, endY));
                }
            }
        }
        if (residuals.size() >= 3) {
            Collections.sort(residuals);
            double clearance = residuals.get(residuals.size() / 2);
            return new BridgeProfile(Math.clamp(clearance, 0, 40), true);
        }
        int nominal = viaduct ? 8 : 4;
        return new BridgeProfile(nominal + (layer - 1) * 3, false);
    }

    int deck(double abutmentGrade, double fromEnd, boolean rail) {
        double ramp = Math.min(1, Math.max(0, fromEnd) / Math.max(6, rise * (rail ? 5 : 3)));
        return (int) Math.round(abutmentGrade + rise * ramp);
    }
}
