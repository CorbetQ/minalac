package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Source coverage and geographic frame of a completed import in the overworld. */
record ImportRecord(String modVersion, String retrievedAtUtc, Area area, Frame frame, ImportGrid.Datum verticalDatum, String regionalStyle,
                    String mapCredit, boolean includesIgnBdTopoWater, List<String> ignRoadSectionIds, List<String> ignRailSectionIds, String terrainSource,
                    double terrainSampleSpacingMetres, Coverage coverage, List<String> sourceCredits,
                    List<String> photographCredits) {
    record Frame(int centreBlockX, int centreGroundY, int centreBlockZ, double centreTerrainElevationMetres,
                 double horizontalMetresPerBlock, String positiveX, String positiveZ, double verticalBlocksPerMetre) {}
    record Coverage(int columns, int lidarSurfaceColumns, int classifiedColumns, int orthophotoColumns) {}
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    static ImportRecord from(Area area, MapData data, int x, int y, int z, double reliefScale,
                             String style, String version, Instant retrievedAt) {
        return from(area,data,x,y,z,reliefScale,style,version,retrievedAt,null);
    }

    static ImportRecord from(Area area, MapData data, int x, int y, int z, double reliefScale,
                             String style, String version, Instant retrievedAt, ImportGrid.Datum datum) {
        int lidar = 0, classified = 0, aerial = 0;
        int radius = area.radius();
        for (int dz = -radius; dz <= radius; dz++) {
            for (int dx = -radius; dx <= radius; dx++) {
                if (Float.isFinite(data.surface().heightAt(dx, dz))) lidar++;
                if (data.surface().kindAt(dx, dz) != SurfaceModel.Kind.UNKNOWN) classified++;
                if (data.imagery().rgbAt(dx, dz) >= 0) aerial++;
            }
        }
        int size = 2 * radius + 1;
        var frame = new Frame(x, y, z, data.elevation().at(0, 0), 1.0, "east", "south", reliefScale);
        boolean bdTopo = data.water().stream().anyMatch(w -> w.polygon() && w.feature().tag("source").equals("IGN BD TOPO")
            && !WaterRaster.mask(w.feature().line(), w.holes(), radius).isEmpty());
        var roadSections = sectionIds(data, false);
        var railSections = sectionIds(data, true);
        var sources = new ArrayList<String>();
        if (lidar > 0 || data.source().contains("LiDAR")) sources.add("IGN LiDAR HD · https://geoservices.ign.fr/lidarhd");
        if (aerial > 0) sources.add("IGN orthophotographies · https://geoservices.ign.fr/bdortho");
        if (bdTopo || !roadSections.isEmpty() || !railSections.isEmpty()) sources.add("IGN BD TOPO · https://geoservices.ign.fr/bdtopo");
        if (data.source().contains("RGE ALTI")) sources.add("IGN RGE ALTI · https://geoservices.ign.fr/rgealti");
        if (data.source().contains("Mapzen")) sources.add("Mapzen Terrain Tiles · https://registry.opendata.aws/terrain-tiles/");
        data.transport().stream().map(f -> f.tag("source:observation")).filter(s -> !s.isEmpty())
            .distinct().sorted().forEach(sources::add);
        var photos = new ArrayList<>(data.imagery().photoCredits());
        if (data.transport().stream().anyMatch(f -> CadetDecor.station(f)
            && Math.abs(f.line().getFirst().x()) <= radius && Math.abs(f.line().getFirst().z()) <= radius)) photos.addAll(CadetDecor.CREDITS);
        return new ImportRecord(version, retrievedAt.toString(), area, frame, datum, style,
            "© les contributeurs d’OpenStreetMap · ODbL · https://www.openstreetmap.org/copyright",
            bdTopo, roadSections, railSections, data.source(), 2.0 * radius / (data.elevation().samples().length - 1),
            new Coverage(size * size, lidar, classified, aerial), List.copyOf(sources), List.copyOf(photos));
    }

    private static List<String> sectionIds(MapData data, boolean rail) {
        return data.transport().stream().filter(f -> f.roadSurvey() != null).flatMap(f -> f.roadSurvey().sourceIds().stream())
            .filter(id -> id.startsWith("TRONFERR") == rail).distinct().sorted().toList();
    }

    static ImportRecord read(Path path) throws IOException {
        try (var reader = Files.newBufferedReader(path)) {
            var record = JSON.fromJson(reader, ImportRecord.class);
            if (record == null) throw new IOException("Fiche d’import vide : " + path.getFileName());
            return record;
        } catch (com.google.gson.JsonParseException e) {
            throw new IOException("Fiche d’import illisible : " + path.getFileName(),e);
        }
    }

    Path write(Path world) throws IOException {
        Path directory = Files.createDirectories(world.resolve("minalac/imports"));
        Path destination = directory.resolve(UUID.randomUUID() + ".json");
        Path temporary = Files.createTempFile(directory, ".import-", ".tmp");
        try {
            Files.writeString(temporary, JSON.toJson(this) + System.lineSeparator());
            try {
                return Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException unsupported) {
                return Files.move(temporary, destination);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
