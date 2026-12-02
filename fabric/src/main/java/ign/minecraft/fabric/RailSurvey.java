package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;
import java.util.List;

/** Some tram bridges share one BD TOPO survey axis between both OSM tracks. */
final class RailSurvey {
    static boolean tram(Feature f) {
        String mode = f.tag("railway");
        return f.line().size() >= 2 && (mode.equals("tram") || mode.equals("light_rail"));
    }

    static List<Feature> fetch(Area area, List<Feature> transport) throws InterruptedException {
        if (!RegionalStyle.inFrenchCoverage(area.latitude(),area.longitude()) || transport.stream().noneMatch(RailSurvey::tram)) return transport;
        return RoadSurvey.download(area,transport,true);
    }
}
