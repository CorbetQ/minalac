package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.Area;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Locate adjacent geographic tiles using the completed imports persisted in the player's save. */
final class ImportGrid {
    record Datum(int blockY, double terrainMetres, double scale) {
        double y(double metres) {
            return blockY + (metres - terrainMetres) * scale;
        }
    }

    record Tile(Area area, BlockPos centre, Datum datum) {}

    static Tile next(Path world, BlockPos at, Direction direction) throws IOException {
        var directory = world.resolve("minalac/imports");
        List<ImportRecord> records = new ArrayList<>();
        if (Files.isDirectory(directory)) {
            try (var stream = Files.newDirectoryStream(directory, "*.json")) {
                for (Path path : stream) {
                    var record = ImportRecord.read(path);
                    if (record.frame() != null && record.area() != null) records.add(record);
                }
            }
        }
        return next(records, at, direction);
    }

    static Tile next(List<ImportRecord> records, BlockPos at, Direction direction) {
        var current =
                records.stream()
                        .filter(r -> overlaps(r, at.getX(), at.getZ(), 0))
                        .max(Comparator.comparing(ImportRecord::retrievedAtUtc))
                        .orElseThrow(
                                () ->
                                        new IllegalArgumentException(
                                                "Place-toi dans un secteur géographique déjà"
                                                    + " importé."));
        Area area = current.area();
        var frame = current.frame();
        int side = 2 * area.radius() + 1;
        int dx = side * direction.getStepX(), dz = side * direction.getStepZ();
        int x = frame.centreBlockX() + dx, z = frame.centreBlockZ() + dz;
        if (records.stream().anyMatch(r -> overlaps(r, x, z, area.radius()))) {
            throw new IllegalArgumentException(
                    "Le secteur voisin a déjà été importé, en tout ou en partie. Son centre est en"
                        + " X "
                            + x
                            + " Z "
                            + z
                            + ".");
        }
        var datum =
                current.verticalDatum() != null
                        ? current.verticalDatum()
                        : new Datum(
                                frame.centreGroundY(),
                                frame.centreTerrainElevationMetres(),
                                frame.verticalBlocksPerMetre());
        return new Tile(
                new Area(area.lat(dz), area.lon(dx), area.radius()),
                new BlockPos(x, frame.centreGroundY(), z),
                datum);
    }

    private static boolean overlaps(ImportRecord r, int x, int z, int radius) {
        int limit = r.area().radius() + radius;
        return Math.abs((long) x - r.frame().centreBlockX()) <= limit
                && Math.abs((long) z - r.frame().centreBlockZ()) <= limit;
    }

    private ImportGrid() {}
}
