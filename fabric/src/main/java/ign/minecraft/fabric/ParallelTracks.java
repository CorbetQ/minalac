package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;
import java.util.ArrayList;
import java.util.List;

/** OSM permits either individually surveyed tracks or one centreline tagged tracks=2. */
final class ParallelTracks {
    static boolean representedByOneWay(Feature way, List<Feature> features, int radius) {
        if (way.numeric("tracks",1,1,16) != 2) return false;
        int count = 0, paired = 0;
        var others = features.stream().filter(f -> f != way && f.line().size() >= 2 && f.tag("railway").equals(way.tag("railway"))
            && f.tag("layer").equals(way.tag("layer")) && f.tagged("bridge") == way.tagged("bridge")
            && f.tagged("tunnel") == way.tagged("tunnel")).flatMap(f -> Raster.segments(f.line(),radius+8).stream()).toList();
        if (others.isEmpty()) return true;
        for (var s : Raster.segments(way.line(),radius+4)) {
            int steps = Math.max(1,(int)Math.ceil((s.clipEnd()-s.clipStart())*s.length()/10));
            for (int i = 0; i < steps; i++) {
                Point p = s.at(lerp((i + 0.5)/steps,s.clipStart(),s.clipEnd()));
                count++;
                for (var other : others) {
                    double distance = other.at(other.projection(p.x(),p.z())).distance(p);
                    double dot = (s.b().x()-s.a().x())*(other.b().x()-other.a().x()) + (s.b().z()-s.a().z())*(other.b().z()-other.a().z());
                    if (distance >= 1.5 && distance <= 6 && Math.abs(dot) > 0.94*s.length()*other.length()) {
                        paired++;
                        break;
                    }
                }
            }
        }
        return count != 0 && paired * 2 < count;
    }

    static List<Point> offset(List<Point> line, double distance) {
        var result = new ArrayList<Point>(line.size());
        for (int i = 0; i < line.size(); i++) {
            var a = line.get(Math.max(0,i-1));
            var b = line.get(Math.min(line.size()-1,i+1));
            var p = line.get(i);
            double length = a.distance(b);
            result.add(length < 0.01 ? p : new Point(p.x()-(b.z()-a.z())*distance/length,p.z()+(b.x()-a.x())*distance/length));
        }
        return List.copyOf(result);
    }
}
