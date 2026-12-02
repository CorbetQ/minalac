package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RailSurveyTest {
    @Test
    void twoTramRailsCanShareAnIgnSurveyAcrossABridge() throws Exception {
        var zone = new Area(0,0,32);
        var tram = new Feature(12,Map.of("railway","tram","bridge","yes","layer","1"),
            List.of(new Point(-22,2),new Point(22,2)));
        var train = new Feature(13,Map.of("railway","rail"),List.of(new Point(0,-22),new Point(0,22)));
        String data = """
            {"type":"FeatureCollection","features":[
            {"type":"Feature","properties":{"cleabs":"tram","nature":"Tramway","etat_de_l_objet":"En service",
              "position_par_rapport_au_sol":"0"},"geometry":{"type":"LineString","coordinates":[[-0.00020,0,46],[0.0002,0,47]]}},
            {"type":"Feature","properties":{"cleabs":"rail","nature":"Voie ferrée principale","etat_de_l_objet":"En service",
              "position_par_rapport_au_sol":"0"},"geometry":{"type":"LineString","coordinates":[[-0.00020,0,39],[0.0002,0,40]]}}]}
            """;
        var features = RoadSurvey.attach(zone,List.of(tram,train),data,true);
        assertEquals(List.of("tram"),features.getFirst().roadSurvey().sourceIds());
        assertEquals(46.5,features.getFirst().roadSurvey().elevationAt(new Point(0,2)),0.01);
        assertNull(features.get(1).roadSurvey());
    }

    @Test
    void duplicatesOnlyACentrelineWithoutASeparatelyMappedParallelTrack() {
        var line = new Feature(1,Map.of("railway","rail","tracks","2"),List.of(new Point(-30,0),new Point(30,0)));
        var parallel = new Feature(2,Map.of("railway","rail"),List.of(new Point(30,3.8),new Point(-30,3.8)));
        assertTrue(ParallelTracks.representedByOneWay(line,List.of(line),32));
        assertFalse(ParallelTracks.representedByOneWay(line,List.of(line,parallel),32));
        assertEquals(4,ParallelTracks.offset(line.line(),2).getFirst().distance(ParallelTracks.offset(line.line(),-2).getFirst()),0.001);
    }
}
