package ign.minecraft.fabric;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class GeographyTest {
    @Test
    void projectionAndClippingKeepCrossingsWithOffMapEndpoints() {
        var area = new Geography.Area(48.85, 2.35, 32);
        var southEast = area.project(area.lat(19), area.lon(14));
        assertEquals(14, southEast.x(), 0.00001);
        assertEquals(19, southEast.z(), 0.00001);
        var clipped = Raster.segments(List.of(new Geography.Point(-1000, 0), new Geography.Point(1000, 0)), 32);
        assertEquals(1, clipped.size());
        var segment = clipped.getFirst();
        assertEquals(-32, segment.at(segment.clipStart()).x(), 0.001);
        assertEquals(32, segment.at(segment.clipEnd()).x(), 0.001);
    }

    @Test
    void stitchesReversedOsmMembersAndPreservesCourtyards() throws Exception {
        String osm = """
            <osm>
              <node id="1" lat="48.8500" lon="2.3500"/>
              <node id="2" lat="48.8500" lon="2.3504"/>
              <node id="3" lat="48.8504" lon="2.3504"/>
              <node id="4" lat="48.8504" lon="2.3500"/>
              <node id="5" lat="48.8501" lon="2.3501"/>
              <node id="6" lat="48.8501" lon="2.3503"/>
              <node id="7" lat="48.8503" lon="2.3503"/>
              <node id="8" lat="48.8503" lon="2.3501"/>
              <way id="10"><nd ref="1"/><nd ref="2"/><nd ref="3"/></way>
              <way id="11"><nd ref="1"/><nd ref="4"/><nd ref="3"/></way>
              <way id="12"><nd ref="5"/><nd ref="6"/><nd ref="7"/><nd ref="8"/><nd ref="5"/></way>
              <way id="13"><nd ref="1"/><nd ref="2"/><tag k="railway" v="rail"/></way>
              <relation id="20">
                <member type="way" ref="10" role="outer"/><member type="way" ref="11" role="outer"/>
                <member type="way" ref="12" role="inner"/>
                <tag k="type" v="multipolygon"/><tag k="building" v="apartments"/><tag k="height" v="30 ft"/>
              </relation>
            </osm>
            """;
        var area = new Geography.Area(48.85, 2.35, 64);
        var features = OpenStreetMap.read(new ByteArrayInputStream(osm.getBytes(StandardCharsets.UTF_8)), area);
        assertEquals(1, features.transport().size());
        var building = features.buildings().getFirst();
        assertEquals(5, building.feature().line().size());
        assertEquals(1, building.holes().size());
        assertEquals(9, building.feature().numeric("height", 0, 3, 64));
        var courtyard = area.project(48.8502, 2.3502);
        assertTrue(Raster.inside(building.feature().line(), courtyard.x(), courtyard.z()));
        assertTrue(Raster.inside(building.holes().getFirst(), courtyard.x(), courtyard.z()));
    }

    @Test
    void regionalStylesCoverMetropolitanAndOverseasLocations() {
        assertEquals(RegionalStyle.ALSACE, RegionalStyle.at(48.58, 7.75));
        assertEquals(RegionalStyle.BRETAGNE, RegionalStyle.at(48.39, -4.49));
        assertEquals(RegionalStyle.PAYS_BASQUE, RegionalStyle.at(43.36, -1.60)); // Saint-Jean-de-Luz
        assertEquals(RegionalStyle.SUD_OUEST, RegionalStyle.at(43.30, -0.37)); // Pau
        assertEquals(RegionalStyle.BOURGOGNE, RegionalStyle.at(47.15, 4.95)); // Nuits-Saint-Georges
        assertEquals(RegionalStyle.JURA, RegionalStyle.at(46.49, 6.06)); // Les Rousses
        assertEquals(RegionalStyle.ALPES, RegionalStyle.at(45.92, 6.87)); // Chamonix
        assertEquals(RegionalStyle.VAL_DE_LOIRE, RegionalStyle.at(47.47152, -0.55665)); // Angers centre
        assertEquals(RegionalStyle.VAL_DE_LOIRE, RegionalStyle.at(47.4646, -0.5567)); // Angers Saint-Laud
        assertEquals(RegionalStyle.CORSE, RegionalStyle.at(41.92, 8.73));
        assertEquals(RegionalStyle.ANTILLES, RegionalStyle.at(14.60, -61.07));
        assertEquals(RegionalStyle.OCEAN_INDIEN, RegionalStyle.at(-20.88, 55.45));
        assertEquals(RegionalStyle.GENERAL, RegionalStyle.at(40.75, -74));
    }
}
