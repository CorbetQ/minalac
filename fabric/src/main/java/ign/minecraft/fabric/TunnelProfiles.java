package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** An OSM split between underground ways is continuous. Only a genuine surface connection gets a portal. */
final class TunnelProfiles {
    private record End(Feature feature, boolean start) {
        Point node() { return start ? feature.line().getFirst() : feature.line().getLast(); }
        Point inward(double distance) {
            var line = feature.line();
            Point node = node();
            int step = start ? 1 : -1;
            for (int i = start ? 1 : line.size() - 2; i >= 0 && i < line.size(); i += step) {
                Point next = line.get(i);
                double length = node.distance(next);
                if (length < 0.001) continue;
                if (distance <= length) {
                    return new Point(lerp(distance / length, node.x(), next.x()), lerp(distance / length, node.z(), next.z()));
                }
                distance -= length;
                node = next;
            }
            return node;
        }
    }

    record Portal(double floor, double gradient, int coverStart, boolean entrance, boolean visible, int clearance) {}
    record Profile(Feature way, Portal start, Portal end, double length, int clearance) {}
    record Approach(Portal portal, boolean start, double length) {
        double distance(double progress) { return start ? progress : length - progress; }
    }

    private final GenerationPlan plan;
    private final Map<Long, Profile> profiles = new HashMap<>();
    private final Map<Long, List<Approach>> approaches = new HashMap<>();

    TunnelProfiles(GenerationPlan plan, List<Feature> ways) {
        this.plan = plan;
        Map<Point, List<End>> ends = new HashMap<>();
        for (Feature way : ways) {
            if (way.line().size() < 2 || !(way.tagged("highway") || way.tagged("railway"))
                    || TransportSurfaces.isPavedArea(way) || TransportSurfaces.isPlatform(way)) continue;
            for (boolean first : new boolean[]{true, false}) {
                End end = new End(way, first);
                ends.computeIfAbsent(end.node(), key -> new ArrayList<>()).add(end);
            }
        }
        for (Feature way : ways) {
            if (way.line().size() < 2 || !below(way)) continue;
            int clearance = way.numeric("maxheight:physical", way.numeric("maxheight",
                way.tagged("railway") || way.tag("highway").startsWith("motorway") ? 5 : 4, 2, 12), 2, 12);
            End start = new End(way, true), end = new End(way, false);
            profiles.put(way.id(), new Profile(way, portal(start, ends, clearance), portal(end, ends, clearance),
                Raster.length(way.line()), clearance));
        }
    }

    private static boolean below(Feature f) {
        return !f.tag("tunnel").equals("culvert") && (f.tagged("tunnel") || f.tag("location").equals("underground")
            || f.tag("railway").equals("subway") && !f.tagged("bridge") && f.numeric("layer", 0, -9, 9) <= 0
            || f.numeric("layer", 0, -9, 9) < 0 && !f.tagged("bridge"));
    }

    private Portal portal(End end, Map<Point,List<End>> ends, int clearance) {
        var neighbors = ends.getOrDefault(end.node(), List.of()).stream()
            .filter(other -> other.feature != end.feature && other.feature.tagged("railway") == end.feature.tagged("railway")).toList();
        boolean entrance = neighbors.stream().noneMatch(other -> below(other.feature));
        boolean visible = plan.contains((int) Math.round(end.node().x()), (int) Math.round(end.node().z()));
        End open = neighbors.stream().filter(other -> !below(other.feature) && !other.feature.tagged("bridge"))
            .max(java.util.Comparator.comparingDouble(other -> alignment(end, other))).orElse(null);
        double floor = plan.terrainY(end.node());
        double gradient = 0;
        if (entrance && open != null && visible) {
            double near = plan.terrainY(open.inward(5));
            double far = plan.terrainY(open.inward(22));
            gradient = Math.clamp((near - far) / 17, -0.07, 0.07);
            floor = near + gradient * 5;
        } else if (!entrance) {
            floor -= clearance + 2;
        }
        int cover = 0;
        if (entrance && visible) {
            // Centreline DTM often climbs onto the cover a few metres past the mapped node.
            for (int d = 0; d <= 9; d++) {
                if (plan.terrainY(end.inward(d)) - floor >= clearance - 0.5
                        && plan.terrainY(end.inward(d + 2)) - floor >= clearance - 0.5) {
                    cover = d;
                    break;
                }
            }
        }
        var result = new Portal(floor, gradient, cover, entrance, visible, clearance);
        if (entrance && open != null && visible) {
            approaches.computeIfAbsent(open.feature.id(), key -> new ArrayList<>())
                .add(new Approach(result, open.start, Raster.length(open.feature.line())));
        }
        return result;
    }

    private static double alignment(End first, End second) {
        Point p = first.node(), a = first.inward(5), b = second.inward(5);
        return -((a.x()-p.x())*(b.x()-p.x()) + (a.z()-p.z())*(b.z()-p.z())) / Math.max(0.01,p.distance(a)*p.distance(b));
    }

    Profile profile(Feature f) { return profiles.get(f.id()); }

    boolean hasApproach(Feature way) { return approaches.containsKey(way.id()); }

    Approach approach(Feature way, double progress) {
        Approach nearest = null;
        for (var candidate : approaches.getOrDefault(way.id(), List.of())) {
            double d = candidate.distance(progress);
            if (d <= 24 && (nearest == null || d < nearest.distance(progress))) nearest = candidate;
        }
        return nearest;
    }

    int floor(Profile profile, Point p, double distance) {
        Portal a = profile.start, b = profile.end;
        double toEnd = Math.max(0, profile.length - distance);
        double surveyed = profile.way.roadSurvey() == null ? Double.NaN : profile.way.roadSurvey().elevationAt(p);
        double y;
        if (Double.isFinite(surveyed)) {
            y = plan.worldElevation(surveyed);
            if (a.entrance && a.visible && distance < 12) y = lerp(distance / 12, a.floor, y);
            if (b.entrance && b.visible && toEnd < 12) y = lerp(toEnd / 12, b.floor, y);
        } else {
            if (a.visible && b.visible) y = lerp(distance / Math.max(1,profile.length), a.floor, b.floor);
            else if (a.visible) y = a.floor + Math.clamp(distance * a.gradient, -8, 8);
            else if (b.visible) y = b.floor + Math.clamp(toEnd * b.gradient, -8, 8);
            else y = lerp(distance / Math.max(1,profile.length), a.floor, b.floor);
            // A flat unsurveyed underpass needs an approach gradient appropriate to its traffic.
            double fromPortal = Math.min(a.entrance ? distance : Double.POSITIVE_INFINITY,
                b.entrance ? toEnd : Double.POSITIVE_INFINITY);
            double missing = Math.max(0, y + profile.clearance + 1 - plan.terrainY(p));
            double maxGrade = profile.way.tagged("railway") ? 0.045
                : profile.way.tag("highway").startsWith("motorway") ? 0.08 : 0.15;
            y -= Math.min(Math.min(missing, profile.clearance + 2), fromPortal * maxGrade);
        }
        return Math.max(plan.bottom + 1, (int) Math.round(y));
    }

    /** Signed distance from the nearest opening. Negative values belong to the open trench. */
    double fromHead(Profile profile, double progress) {
        double a = profile.start.entrance ? progress - profile.start.coverStart : Double.POSITIVE_INFINITY;
        double b = profile.end.entrance ? profile.length - progress - profile.end.coverStart : Double.POSITIVE_INFINITY;
        return Math.min(a,b);
    }

    static boolean outsideEnd(Raster.Segment segment, double fraction, double x, double z, boolean atStart) {
        if (atStart ? fraction != 0 : fraction != 1) return false;
        Point end = atStart ? segment.a() : segment.b();
        double along = (x - end.x()) * (segment.b().x() - segment.a().x()) + (z - end.z()) * (segment.b().z() - segment.a().z());
        return atStart ? along < -0.0001 : along > 0.0001;
    }
}
