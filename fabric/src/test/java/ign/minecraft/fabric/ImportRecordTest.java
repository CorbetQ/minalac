package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;
import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ImportRecordTest {
    @Test
    void retainsReferenceGridAndPartialCoverageForEachCompletedImport(@TempDir Path world) throws Exception {
        var area = new Area(47.47152, -0.55665, 32);
        float[] heights = new float[65 * 65];
        Arrays.fill(heights, Float.NaN);
        heights[0] = 4;
        var terrain = new Elevation(32, new double[][] {{10, 20}, {20, 30}});
        var ring = List.of(new Point(0, 0), new Point(5, 0), new Point(5, 5), new Point(0, 5), new Point(0, 0));
        var shore = new Water(new Feature(1, Map.of("source", "IGN BD TOPO"), ring), true, List.of());
        var data = new MapData(List.of(), List.of(), List.of(shore), terrain, "test",
            Imagery.NONE, new SurfaceModel(32, heights, null), Landscape.empty());
        var record = ImportRecord.from(area, data, 22, 36, -4, 0.75, "Val de Loire", "test", Instant.EPOCH);
        Path first = record.write(world);
        Path second = record.write(world);
        assertNotEquals(first, second);
        assertEquals(first.getParent(), world.resolve("minalac/imports"));
        var saved = JsonParser.parseString(Files.readString(first)).getAsJsonObject();
        assertEquals(1, saved.getAsJsonObject("coverage").get("lidarSurfaceColumns").getAsInt());
        assertEquals(0, saved.getAsJsonObject("coverage").get("orthophotoColumns").getAsInt());
        assertEquals(20, saved.getAsJsonObject("frame").get("centreTerrainElevationMetres").getAsDouble());
        assertEquals(0.75, saved.getAsJsonObject("frame").get("verticalBlocksPerMetre").getAsDouble());
        assertTrue(saved.get("includesIgnBdTopoWater").getAsBoolean());
        assertTrue(saved.get("mapCredit").getAsString().contains("contributeurs"));
    }
}
