package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import com.google.gson.JsonParser;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;
import javax.imageio.ImageIO;

final class GeoData {
    private static final int GRID_SPACING = 16;
    private static final int TILE_ZOOM = 12;
    private static final int TILE_SIZE = 256;
    private static final int WORLD_SIZE = TILE_SIZE << TILE_ZOOM;

    record Relief(Elevation elevation, String source) {}

    static MapData fetch(Area area) throws IOException, InterruptedException {
        var features = OpenStreetMap.download(area);
        var terrain = SurfaceModel.terrain(area);
        var relief = terrain != null ? new Relief(terrain, "IGN LiDAR HD (MNT)") : relief(area);
        var surface = SurfaceModel.fetch(area);
        var imagery = Imagery.fetch(area, features.buildings(), features.transport());
        var roads = RoadFurniture.addObservations(area, RoadSurvey.fetch(area, features.transport()));
        var transport = RailSurvey.fetch(area, roads);
        return new MapData(transport, features.buildings(), features.water(), relief.elevation(),
            relief.source(), imagery, surface, features.landscape());
    }

    private static Relief relief(Area area) throws IOException, InterruptedException {
        int steps = (area.radius() * 2 + GRID_SPACING - 1) / GRID_SPACING;
        var samples = new double[steps + 1][steps + 1];
        IOException ignFailure = null;
        if (RegionalStyle.inFrenchCoverage(area.latitude(), area.longitude())) {
            try {
                ign(area, samples);
                return new Relief(new Elevation(area.radius(), samples), "IGN RGE ALTI®");
            } catch (IOException e) {
                ignFailure = e;
            }
        }
        try {
            terrarium(area, samples);
            return new Relief(new Elevation(area.radius(), samples), "Terrain Tiles (Mapzen/AWS)");
        } catch (IOException e) {
            if (ignFailure != null) {
                e.addSuppressed(ignFailure);
            }
            throw new IOException("Les services d’altimétrie sont indisponibles.", e);
        }
    }

    private static void ign(Area area, double[][] samples) throws IOException, InterruptedException {
        int size = samples.length;
        int total = size * size;
        for (int start = 0; start < total; start += 128) {
            var lat = new StringJoiner("%7C");
            var lon = new StringJoiner("%7C");
            int end = Math.min(start + 128, total);
            for (int index = start; index < end; index++) {
                lat.add(format(area.lat(gridPosition(index / size, size, area.radius()))));
                lon.add(format(area.lon(gridPosition(index % size, size, area.radius()))));
            }
            URI url = URI.create("https://data.geopf.fr/altimetrie/1.0/calcul/alti/rest/elevation.json?resource=ign_rge_alti_wld"
                + "&indent=false&lon=" + lon + "&lat=" + lat);
            byte[] data = GeoHttp.get(url, 256 * 1024);
            try {
                var elevations = JsonParser.parseString(new String(data, java.nio.charset.StandardCharsets.UTF_8))
                    .getAsJsonObject().getAsJsonArray("elevations");
                if (elevations.size() != end - start) {
                    throw new IOException("Nombre de points IGN inattendu.");
                }
                for (int index = start; index < end; index++) {
                    double altitude = elevations.get(index - start).getAsJsonObject().get("z").getAsDouble();
                    if (!Double.isFinite(altitude) || altitude <= -999) {
                        throw new IOException("Le RGE ALTI ne couvre pas toute la zone.");
                    }
                    samples[index / size][index % size] = altitude;
                }
            } catch (RuntimeException e) {
                throw new IOException("Réponse IGN illisible.", e);
            }
        }
    }

    private static void terrarium(Area area, double[][] samples) throws IOException, InterruptedException {
        Map<Long, BufferedImage> tiles = new HashMap<>();
        int size = samples.length;
        for (int z = 0; z < size; z++) {
            double latitude = Math.toRadians(area.lat(gridPosition(z, size, area.radius())));
            double y = WORLD_SIZE * (1 - Math.log(Math.tan(latitude) + 1 / Math.cos(latitude)) / Math.PI) / 2 - 0.5;
            for (int x = 0; x < size; x++) {
                double east = WORLD_SIZE * (area.lon(gridPosition(x, size, area.radius())) + 180) / 360 - 0.5;
                int col = (int) Math.floor(east);
                int row = (int) Math.floor(y);
                double north = lerp(east - col, pixel(tiles, col, row), pixel(tiles, col + 1, row));
                double south = lerp(east - col, pixel(tiles, col, row + 1), pixel(tiles, col + 1, row + 1));
                samples[z][x] = lerp(y - row, north, south);
            }
        }
    }

    private static double pixel(Map<Long, BufferedImage> tiles, int x, int y) throws IOException, InterruptedException {
        x = Math.floorMod(x, WORLD_SIZE);
        int tileX = x / TILE_SIZE;
        int tileY = y / TILE_SIZE;
        long key = ((long) tileX << 32) | tileY;
        BufferedImage tile = tiles.get(key);
        if (tile == null) {
            URI uri = URI.create("https://s3.amazonaws.com/elevation-tiles-prod/terrarium/" + TILE_ZOOM + "/" + tileX + "/" + tileY + ".png");
            tile = ImageIO.read(new ByteArrayInputStream(GeoHttp.get(uri, 1024 * 1024)));
            if (tile == null || tile.getWidth() != TILE_SIZE || tile.getHeight() != TILE_SIZE) {
                throw new IOException("Tuile d’altitude illisible.");
            }
            tiles.put(key, tile);
        }
        int rgb = tile.getRGB(x % TILE_SIZE, y % TILE_SIZE);
        return ((rgb >>> 16) & 255) * 256 + ((rgb >>> 8) & 255) + (rgb & 255) / 256.0 - 32768;
    }

    private static double gridPosition(int index, int size, int radius) {
        return index * (radius * 2.0) / (size - 1) - radius;
    }

    private static String format(double value) {
        return String.format(Locale.ROOT, "%.7f", value);
    }

    private GeoData() {}
}
