package ign.minecraft.fabric;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

class SurfaceModelTest {
    @Test
    void firstAndLastPixelCentresMatchTheGameColumns() {
        var area = new Geography.Area(47.47152, -0.55665, 256);
        String query = SurfaceModel.request(area, "MNH").getQuery();
        assertTrue(query.contains("WIDTH=513&HEIGHT=513"));
        double[] edges = Arrays.stream(query.split("&BBOX=")[1].split(","))
            .mapToDouble(Double::parseDouble).toArray();
        double cellLat = (edges[2] - edges[0]) / 513;
        double cellLon = (edges[3] - edges[1]) / 513;
        assertEquals(area.lat(-256), edges[2] - cellLat / 2, 1e-8);
        assertEquals(area.lat(256), edges[0] + cellLat / 2, 1e-8);
        assertEquals(area.lon(-256), edges[1] + cellLon / 2, 1e-8);
        assertEquals(area.lon(256), edges[3] - cellLon / 2, 1e-8);
    }

    @Test
    void classColoursRespectTransparencyAndVegetationHeight() {
        assertEquals(SurfaceModel.Kind.UNKNOWN, SurfaceModel.classify(0x00b41414, 20));
        assertEquals(SurfaceModel.Kind.BUILDING, SurfaceModel.classify(0xffb41414, 20));
        assertEquals(SurfaceModel.Kind.VEGETATION, SurfaceModel.classify(0xff46963c, 16));
        assertEquals(SurfaceModel.Kind.LOW_VEGETATION, SurfaceModel.classify(0xff46963c, 0.2f));
        assertEquals(SurfaceModel.Kind.UNKNOWN, SurfaceModel.NONE.kindAt(0, 0));
    }

    @Test
    void rawBilValuesUseLittleEndianFloats() {
        // A 37.5 m roof and the IGN no-data marker in the north row of a tiny BIL.
        assertArrayEquals(new float[]{37.5f, -9999f}, SurfaceModel.decode(new byte[]{
            0, 0, 22, 66, 0, 60, 28, (byte) 198}));
        assertFalse(SurfaceModel.NONE.available());
        assertTrue(Float.isNaN(SurfaceModel.NONE.heightAt(0, 0)));
    }
}
