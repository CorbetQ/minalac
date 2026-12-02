package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Fits the vaulted volume to the mapped platform footprints; separate levels do not share a
 * concourse.
 */
final class MetroStationHall {
    private final GenerationPlan plan;
    final List<Feature> platforms = new ArrayList<>();
    final int level;
    private final Point origin;
    final double ux, uz;
    double from, to, left, right;
    int railY, hallY;
    String name, line = "";
    boolean paris;
    private boolean cadet;

    MetroStationHall(GenerationPlan plan, Feature first) {
        this.plan = plan;
        origin = centre(first.line());
        Point direction = axis(first);
        ux = direction.x();
        uz = direction.z();
        level = MetroStations.level(first, -2);
        name = first.tag("name");
        add(first);
    }

    static Point centre(List<Point> line) {
        double x = 0, z = 0;
        int n = line.size();
        if (n > 1 && line.getFirst().equals(line.getLast())) n--;
        for (int i = 0; i < n; i++) {
            x += line.get(i).x();
            z += line.get(i).z();
        }
        return new Point(x / Math.max(1, n), z / Math.max(1, n));
    }

    private static Point axis(Feature f) {
        double max = 0, dx = 1, dz = 0;
        for (int i = 1; i < f.line().size(); i++) {
            var a = f.line().get(i - 1);
            var b = f.line().get(i);
            double length = a.distance(b);
            if (length > max) {
                max = length;
                dx = (b.x() - a.x()) / length;
                dz = (b.z() - a.z()) / length;
            }
        }
        return new Point(dx, dz);
    }

    double u(Point p) {
        return (p.x() - origin.x()) * ux + (p.z() - origin.z()) * uz;
    }

    double v(Point p) {
        return -(p.x() - origin.x()) * uz + (p.z() - origin.z()) * ux;
    }

    Point at(double u, double v) {
        return new Point(origin.x() + u * ux - v * uz, origin.z() + u * uz + v * ux);
    }

    Point centre() {
        return at((from + to) / 2, (left + right) / 2);
    }

    double distance(Point p) {
        double longitudinal = u(p), lateral = v(p);
        return Math.hypot(
                longitudinal - Math.clamp(longitudinal, from, to),
                lateral - Math.clamp(lateral, left, right));
    }

    boolean compatible(Feature f) {
        Point p = centre(f.line()), a = axis(f);
        return level == MetroStations.level(f, -2)
                && (name.isBlank() || f.tag("name").isBlank() || name.equals(f.tag("name")))
                && Math.abs(ux * a.x() + uz * a.z()) > 0.80
                && distance(p) < 28
                && Math.abs(v(p)) < 28;
    }

    void add(Feature f) {
        if (platforms.isEmpty()) {
            from = left = Double.POSITIVE_INFINITY;
            to = right = Double.NEGATIVE_INFINITY;
        }
        platforms.add(f);
        if (name.isEmpty()) name = f.tag("name");
        double margin =
                TransportSurfaces.closed(f) ? 0 : Math.max(1, f.numeric("width", 3, 1, 12) / 2.0);
        for (Point p : f.line()) {
            from = Math.min(from, u(p));
            to = Math.max(to, u(p));
            left = Math.min(left, v(p) - margin);
            right = Math.max(right, v(p) + margin);
        }
    }

    static MetroStationHall infer(GenerationPlan p, Feature station, List<Feature> rails) {
        Point centre = station.line().getFirst();
        double nearest = 15;
        Raster.Segment candidate = null;
        Feature track = null;
        Point middle = null;
        for (Feature rail : rails)
            for (var s : Raster.segments(rail.line(), p.radius + 20)) {
                Point foot = s.at(s.projection(centre.x(), centre.z()));
                double d = foot.distance(centre);
                if (d < nearest) {
                    nearest = d;
                    middle = foot;
                    candidate = s;
                    track = rail;
                }
            }
        if (candidate == null) return null;
        double dx = (candidate.b().x() - candidate.a().x()) / candidate.length();
        double dz = (candidate.b().z() - candidate.a().z()) / candidate.length();
        double span = station.numeric("length", 60, 20, 180) / 2.0;
        MetroStationHall result = null;
        for (int side : new int[] {-1, 1}) {
            List<Point> ring = new ArrayList<>();
            for (double[] uv :
                    new double[][] {{-span, 3.8}, {span, 3.8}, {span, 7}, {-span, 7}, {-span, 3.8}})
                ring.add(
                        new Point(
                                middle.x() + uv[0] * dx - side * uv[1] * dz,
                                middle.z() + uv[0] * dz + side * uv[1] * dx));
            var platform =
                    new Feature(
                            station.id(),
                            Map.of(
                                    "railway",
                                    "platform",
                                    "location",
                                    "underground",
                                    "layer",
                                    Integer.toString(MetroStations.level(track, -2)),
                                    "name",
                                    station.tag("name"),
                                    "network",
                                    station.tag("network")),
                            ring);
            if (result == null) result = new MetroStationHall(p, platform);
            else result.add(platform);
        }
        return result;
    }

    void finish(List<Feature> rails, List<Feature> stations) {
        int depth =
                platforms.getFirst().numeric("depth", 3 + 4 * Math.max(1, Math.abs(level)), 5, 60);
        for (Feature station : stations) {
            if (station.line().getFirst().distance(centre()) > 65) continue;
            if (name.isBlank()) name = station.tag("name");
            cadet |= CadetDecor.station(station);
            depth = station.numeric("depth", depth, 5, 60);
            paris |= station.tag("network").contains("Métro de Paris");
        }
        for (Feature platform : platforms)
            paris |= platform.tag("network").contains("Métro de Paris");
        double[] terrain = new double[15];
        for (int i = 0; i < terrain.length; i++)
            terrain[i] = plan.terrainY(at(lerp(i / 14.0, from, to), (left + right) / 2));
        Arrays.sort(terrain);
        railY = Math.max(plan.bottom + 2, (int) Math.round(terrain[7] - depth));
        hallY = Math.max(railY + 4, (int) Math.round(terrain[7]) - 4);
        Point centre = centre();
        for (Feature rail : rails)
            for (var s : Raster.segments(rail.line(), plan.radius + 16)) {
                Point foot = s.at(s.projection(centre.x(), centre.z()));
                if (foot.distance(centre) > 18
                        || Math.abs((s.b().x() - s.a().x()) * ux + (s.b().z() - s.a().z()) * uz)
                                        / s.length()
                                < 0.8) continue;
                double cross = v(foot);
                left = Math.min(left, cross - 2);
                right = Math.max(right, cross + 2);
                if (line.isEmpty()) line = rail.tag("ref");
            }
        left -= 1.4;
        right += 1.4;
        from -= 1;
        to += 1;
    }

    private boolean containsPlatform(Feature f, Point p) {
        if (TransportSurfaces.closed(f))
            return Raster.inside(f.line(), p.x(), p.z())
                    && f.holes().stream().noneMatch(r -> Raster.inside(r, p.x(), p.z()));
        double width = f.numeric("width", 3, 1, 12) / 2.0;
        for (var segment : Raster.segments(f.line(), plan.radius + width))
            if (segment.at(segment.projection(p.x(), p.z())).distance(p) <= width) return true;
        return false;
    }

    void render() {
        var bounds =
                Raster.bounds(
                        List.of(at(from, left), at(from, right), at(to, left), at(to, right)),
                        plan.radius);
        for (int z = bounds.minZ(); z <= bounds.maxZ(); z++)
            for (int x = bounds.minX(); x <= bounds.maxX(); x++) {
                Point p = new Point(x, z);
                double u = u(p), v = v(p);
                if (u < from || u > to || v < left || v > right) continue;
                int i = plan.index(x, z);
                double outer = Math.min(v - left, right - v);
                double relative = (2 * v - left - right) / (right - left);
                int ceiling =
                        railY
                                + 4
                                + (int)
                                        Math.round(
                                                3.2
                                                        * Math.sqrt(
                                                                Math.max(
                                                                        0,
                                                                        1 - relative * relative)));
                int rail = MetroStations.railAt(plan, i, railY);
                if (outer < 0.92 && rail == Integer.MIN_VALUE) {
                    plan.fill(
                            i, railY, ceiling, paris ? Blocks.QUARTZ_BRICKS : Blocks.SMOOTH_STONE);
                    plan.put(i, railY + 1, Blocks.POLISHED_ANDESITE);
                    continue;
                }
                Feature platform = null;
                for (Feature f : platforms)
                    if (containsPlatform(f, p)) {
                        platform = f;
                        break;
                    }
                int floor = platform == null ? railY : railY + 1;
                if (rail != Integer.MIN_VALUE) floor = rail;
                else if (platform != null) {
                    plan.put(i, railY, Blocks.POLISHED_ANDESITE);
                    double toward = v < (left + right) / 2 ? 1 : -1;
                    Point inner = at(u, v + toward * 1.35);
                    plan.put(
                            i,
                            floor,
                            containsPlatform(platform, inner)
                                    ? Blocks.GRAY_CONCRETE
                                    : Blocks.SMOOTH_SANDSTONE);
                } else plan.put(i, railY, Blocks.ANDESITE);
                plan.fill(i, floor + 1, ceiling - 1, Blocks.AIR);
                boolean lights =
                        outer >= 1.8
                                && outer <= 2.8
                                && Math.floorMod((int) Math.floor(u - from), 9) < 7;
                plan.put(
                        i,
                        ceiling,
                        lights
                                ? Blocks.SEA_LANTERN
                                : paris ? Blocks.SMOOTH_QUARTZ : Blocks.SMOOTH_STONE);
                if (platform != null
                        && rail == Integer.MIN_VALUE
                        && platform.tag("bench").equals("yes")
                        && outer >= 1.25
                        && outer < 2.2
                        && Math.floorMod((int) Math.floor(u - from), 18) < 3) {
                    Direction back = inward(v).getOpposite();
                    plan.put(
                            i,
                            floor + 1,
                            Blocks.BAMBOO_MOSAIC_STAIRS
                                    .defaultBlockState()
                                    .setValue(StairBlock.FACING, back));
                }
            }
        if (!name.isBlank())
            for (double u = from + 9; u < to - 4; u += 19)
                for (double v : new double[] {left + 1.6, right - 1.6}) {
                    Point sign = at(u, v);
                    MetroStations.label(
                            plan,
                            (int) Math.round(sign.x()),
                            railY + 3,
                            (int) Math.round(sign.z()),
                            inward(v),
                            List.of("", name, line.isBlank() ? "" : "Métro " + line),
                            Blocks.BLUE_CONCRETE);
                }
        if (cadet) CadetDecor.render(plan,this);
    }

    private Direction inward(double v) {
        double sign = v < (left + right) / 2 ? 1 : -1;
        return direction(-uz * sign, ux * sign);
    }

    static Direction direction(double dx, double dz) {
        return Math.abs(dx) > Math.abs(dz)
                ? dx > 0 ? Direction.EAST : Direction.WEST
                : dz > 0 ? Direction.SOUTH : Direction.NORTH;
    }
}
