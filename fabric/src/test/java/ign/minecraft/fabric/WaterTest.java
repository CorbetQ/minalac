package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class WaterTest {
    @Test
    void surveyedShorePreservesAnIslandAndClipsAtMapEdge() throws Exception {
        var area = new Area(0, 0, 32);
        var polygons = WaterSurfaces.parse("""
            {"type":"FeatureCollection","numberMatched":1,"features":[
              {"type":"Feature","id":"water.1","properties":{"position_par_rapport_au_sol":"0"},
               "geometry":{"type":"MultiPolygon","coordinates":[[
                 [[-0.001,-0.0002,5],[0.001,-0.0002,5],[0.001,0.0002,5],[-0.001,0.0002,5],[-0.001,-0.0002,5]],
                 [[-0.00005,-0.00005],[-0.00005,0.00005],[0.00005,0.00005],[0.00005,-0.00005],[-0.00005,-0.00005]]
               ]]}}]}
            """, area);
        var shape = polygons.getFirst();
        assertEquals("IGN BD TOPO", shape.feature().tag("source"));
        var mask = WaterRaster.mask(shape.feature().line(), shape.holes(), area.radius());
        int size = 65;
        assertFalse(mask.get(32 * size + 32));
        assertTrue(mask.get(32 * size));
        assertTrue(mask.get(32 * size + size - 1));
        assertFalse(mask.get(32));
        assertEquals(65 * 45 - 11 * 11, mask.cardinality());
        assertThrows(IOException.class, () -> WaterSurfaces.parse("""
            {"type":"FeatureCollection","numberMatched":2,"features":[]}
            """, area));
    }

    @Test
    void mappedNodesOpenPlatformsAndBuildingPartsReachTheRenderers() throws Exception {
        String xml = """
            <osm>
              <node id="1" lat="48" lon="2"><tag k="highway" v="crossing"/></node>
              <node id="2" lat="48" lon="2.0001"/>
              <node id="3" lat="48.0001" lon="2.0001"/>
              <way id="10"><nd ref="1"/><nd ref="2"/><tag k="railway" v="platform"/></way>
              <way id="11"><nd ref="1"/><nd ref="2"/><nd ref="3"/><nd ref="1"/><tag k="building:part" v="tower"/></way>
              <way id="12"><nd ref="1"/><nd ref="2"/><nd ref="3"/><nd ref="1"/><tag k="man_made" v="bridge"/></way>
            </osm>
            """;
        var features = OpenStreetMap.read(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)), new Area(48, 2, 32));
        assertEquals(3, features.transport().size());
        assertEquals(1, features.transport().getFirst().line().size());
        assertEquals("tower", features.buildings().getFirst().feature().tag("building:part"));
    }
}
