package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.Point;
import static ign.minecraft.fabric.Geography.lerp;

import java.util.ArrayList;
import java.util.List;

final class Raster {
    record Bounds(int minX, int maxX, int minZ, int maxZ) {}
    record Segment(Point a, Point b, double offset, double length, double clipStart, double clipEnd) {
        double projection(double x, double z) {
            return Math.clamp(((x - a.x()) * (b.x() - a.x()) + (z - a.z()) * (b.z() - a.z()))
                / (length * length), clipStart, clipEnd);
        }

        Point at(double fraction) {
            return new Point(lerp(fraction, a.x(), b.x()), lerp(fraction, a.z(), b.z()));
        }

        Bounds bounds(int radius, double padding) {
            Point start = at(clipStart);
            Point end = at(clipEnd);
            return new Bounds(Math.max(-radius, (int) Math.floor(Math.min(start.x(), end.x()) - padding)),
                Math.min(radius, (int) Math.ceil(Math.max(start.x(), end.x()) + padding)),
                Math.max(-radius, (int) Math.floor(Math.min(start.z(), end.z()) - padding)),
                Math.min(radius, (int) Math.ceil(Math.max(start.z(), end.z()) + padding)));
        }
    }

    static List<Segment> segments(List<Point> points, double extent) {
        List<Segment> result = new ArrayList<>();
        double offset = 0;
        for (int i = 1; i < points.size(); i++) {
            Point a = points.get(i - 1);
            Point b = points.get(i);
            double distance = a.distance(b);
            if (distance < 1e-6) {
                continue;
            }

            double[] x = clipAxis(a.x(), b.x(), extent);
            double[] z = clipAxis(a.z(), b.z(), extent);
            double start = Math.max(0, Math.max(x[0], z[0]));
            double end = Math.min(1, Math.min(x[1], z[1]));
            if (start <= end) {
                result.add(new Segment(a, b, offset, distance, start, end));
            }
            offset += distance;
        }
        return result;
    }

    private static double[] clipAxis(double a, double b, double extent) {
        if (a == b) {
            return Math.abs(a) <= extent ? new double[] {0, 1} : new double[] {1, 0};
        }
        double x = (-extent - a) / (b - a);
        double y = (extent - a) / (b - a);
        return new double[] {Math.min(x, y), Math.max(x, y)};
    }

    static double length(List<Point> points) {
        double length = 0;
        for (int i = 1; i < points.size(); i++) {
            length += points.get(i - 1).distance(points.get(i));
        }
        return length;
    }

    static Bounds bounds(List<Point> points, int radius) {
        double left = Double.POSITIVE_INFINITY;
        double right = Double.NEGATIVE_INFINITY;
        double top = Double.POSITIVE_INFINITY;
        double bottom = Double.NEGATIVE_INFINITY;
        for (Point point : points) {
            left = Math.min(left, point.x());
            right = Math.max(right, point.x());
            top = Math.min(top, point.z());
            bottom = Math.max(bottom, point.z());
        }
        return new Bounds(Math.max(-radius, (int) Math.floor(left)), Math.min(radius, (int) Math.ceil(right)),
            Math.max(-radius, (int) Math.floor(top)), Math.min(radius, (int) Math.ceil(bottom)));
    }

    static boolean inside(List<Point> ring, double x, double z) {
        boolean inside = false;
        for (int i = 0, j = ring.size() - 1; i < ring.size(); j = i++) {
            Point a = ring.get(i);
            Point b = ring.get(j);
            if ((a.z() > z) != (b.z() > z) && x < (b.x() - a.x()) * (z - a.z()) / (b.z() - a.z()) + a.x()) {
                inside = !inside;
            }
        }
        return inside;
    }

    private Raster() {}
}
