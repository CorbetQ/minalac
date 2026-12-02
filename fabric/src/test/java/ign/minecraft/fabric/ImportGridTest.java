package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonParser;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

class ImportGridTest {
    @Test
    void extendsLegacyWorldByOneSectorAndKeepsTheOriginalVerticalReference(@TempDir Path world)
            throws Exception {
        var area = new Area(48.87704, 2.34879, 128);
        var data =
                new MapData(
                        List.of(),
                        List.of(),
                        List.of(),
                        new Elevation(128, new double[][] {{62.3, 62.3}, {62.3, 62.3}}),
                        "IGN");
        var record =
                ImportRecord.from(
                        area, data, 0, 36, 0, 1.0, "Île-de-France", "0.3.0", Instant.EPOCH);
        Path legacy = record.write(world);
        var json = JsonParser.parseString(Files.readString(legacy)).getAsJsonObject();
        json.remove("verticalDatum");
        json.remove("ignRailSectionIds");
        Files.writeString(legacy, json.toString());
        var tile = ImportGrid.next(world, new BlockPos(23, 44, -30), Direction.WEST);
        assertEquals(-257, tile.centre().getX());
        assertEquals(area.lon(-257), tile.area().longitude());
        assertEquals(38.1, tile.datum().y(64.4), 1e-10);
        assertThrows(
                IllegalArgumentException.class,
                () -> ImportGrid.next(world, new BlockPos(600, 36, 0), Direction.WEST));
        ImportRecord.from(
                        tile.area(),
                        data,
                        -257,
                        38,
                        0,
                        1.0,
                        "Île-de-France",
                        "0.4.0",
                        Instant.now(),
                        tile.datum())
                .write(world);
        assertThrows(
                IllegalArgumentException.class,
                () -> ImportGrid.next(world, BlockPos.ZERO, Direction.WEST));
        assertEquals(tile.datum(), ImportGrid.next(world, tile.centre(), Direction.WEST).datum());
    }
}
