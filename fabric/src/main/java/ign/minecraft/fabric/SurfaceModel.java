package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.Area;
import static ign.minecraft.fabric.Geography.Elevation;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Locale;
import javax.imageio.ImageIO;

/** IGN LiDAR HD rasters sampled at the centre of each one-metre Minecraft column. */
final class SurfaceModel {
    enum Kind { UNKNOWN, GROUND, LOW_VEGETATION, VEGETATION, BUILDING }

    static final SurfaceModel NONE = new SurfaceModel(-1, new float[0], null);
    private static final System.Logger LOG = System.getLogger(SurfaceModel.class.getName());
    private final int radius;
    private final float[] heights;

    private final Kind[] classes;

    SurfaceModel(int radius, float[] heights, Kind[] classes) {
        this.radius = radius;
        this.heights = heights;
        this.classes = classes;
    }

    /** Height of the top surface above local bare earth, in metres; missing samples are NaN. */
    float heightAt(int x, int z) {
        if (x < -radius || x > radius || z < -radius || z > radius) {
            return Float.NaN;
        }
        return heights[(z + radius) * (radius * 2 + 1) + x + radius];
    }

    Kind kindAt(int x, int z) {
        if (classes == null || x < -radius || x > radius || z < -radius || z > radius) {
            return Kind.UNKNOWN;
        }
        return classes[(z + radius) * (radius * 2 + 1) + x + radius];
    }

    boolean available() {
        return heights.length != 0;
    }

    static SurfaceModel fetch(Area area) throws InterruptedException {
        float[] samples = download(area, "MNH");
        if (samples == null) {
            return NONE;
        }
        boolean covered = false;
        for (int i = 0; i < samples.length; i++) {
            // The IGN MNH is MNS minus MNT. Interpolation can produce sub-metre negative residuals.
            float value = samples[i];
            if (Float.isFinite(value) && value >= -1 && value <= 1000) {
                samples[i] = Math.max(0, value);
                covered = true;
            } else {
                samples[i] = Float.NaN;
            }
        }
        return covered ? new SurfaceModel(area.radius(), samples, classes(area, samples)) : NONE;
    }

    /** Absolute terrain heights in the local IGN altimetric reference system (NGF-IGN69 in Angers). */
    static Elevation terrain(Area area) throws InterruptedException {
        float[] samples = download(area, "MNT");
        if (samples == null) {
            return null;
        }
        int size = 2 * area.radius() + 1;
        double[][] rows = new double[size][size];
        for (int i = 0; i < samples.length; i++) {
            float value = samples[i];
            // Use one coherent DTM for the whole map; a missing tile or pixel selects the existing relief fallback.
            if (!Float.isFinite(value) || value <= -1000 || value > 9000) {
                return null;
            }
            rows[i / size][i % size] = value;
        }
        return new Elevation(area.radius(), rows);
    }

    private static float[] download(Area area, String product) throws InterruptedException {
        if (!RegionalStyle.inFrenchCoverage(area.latitude(), area.longitude())) {
            return null;
        }
        int size = 2 * area.radius() + 1;
        int bytes = size * size * Float.BYTES;
        try {
            byte[] bil = raster(request(area, product), bytes);
            if (bil.length != bytes) {
                throw new IOException("Taille BIL inattendue (" + bil.length + " octets)");
            }
            return decode(bil);
        } catch (IOException e) {
            LOG.log(System.Logger.Level.WARNING, "IGN LiDAR HD " + product + " indisponible : " + e.getMessage());
            return null;
        }
    }

    private static byte[] raster(URI uri, int limit) throws IOException, InterruptedException {
        try {
            return GeoHttp.get(uri, limit);
        } catch (SocketTimeoutException slowTile) {
            // Rendering a new WMS tile can take longer than a cached tile of the same size.
            LOG.log(System.Logger.Level.INFO, "Nouvel essai pour une tuile LiDAR IGN lente.");
            return GeoHttp.get(uri, limit, 35_000);
        }
    }

    private static Kind[] classes(Area area, float[] heights) throws InterruptedException {
        int size = 2 * area.radius() + 1;
        double edge = area.radius() + 0.5;
        String bbox = String.format(Locale.ROOT, "%.5f,%.5f,%.5f,%.5f",
            mercatorX(area.lon(-edge)), mercatorY(area.lat(edge)), mercatorX(area.lon(edge)), mercatorY(area.lat(-edge)));
        URI uri = URI.create("https://data.geopf.fr/wms-r?SERVICE=WMS&VERSION=1.3.0&REQUEST=GetMap"
            + "&LAYERS=IGNF_LIDAR-HD_CLASS&STYLES=cartes-classes&CRS=EPSG:3857&FORMAT=image%2Fpng"
            + "&WIDTH=" + size + "&HEIGHT=" + size + "&BBOX=" + bbox);
        try {
            byte[] png = raster(uri, size * size * 4 + 16_384);
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(png));
            if (image == null || image.getWidth() != size || image.getHeight() != size) {
                throw new IOException("Format inattendu pour la classification LiDAR.");
            }
            Kind[] result = new Kind[size * size];
            for (int z = 0; z < size; z++) {
                for (int x = 0; x < size; x++) {
                    int i = z * size + x;
                    result[i] = classify(image.getRGB(x, z), heights[i]);
                }
            }
            return result;
        } catch (IOException e) {
            LOG.log(System.Logger.Level.WARNING, "Classification IGN LiDAR HD indisponible : " + e.getMessage());
            return null;
        }
    }

    // Only interpret colours in the IGN classes style. Transparent/unclassified pixels retain UNKNOWN.
    static Kind classify(int argb, float height) {
        return switch (argb) {
            case 0xffcf9646 -> Kind.GROUND;
            case 0xffb41414 -> Kind.BUILDING;
            case 0xff5a6e46 -> Kind.LOW_VEGETATION;
            case 0xff5a6e28, 0xff46963c -> height <= 0.5f ? Kind.LOW_VEGETATION : Kind.VEGETATION;
            default -> Kind.UNKNOWN;
        };
    }

    private static double mercatorX(double lon) {
        return 6_378_137 * Math.toRadians(lon);
    }

    private static double mercatorY(double lat) {
        return 6_378_137 * Math.log(Math.tan(Math.PI / 4 + Math.toRadians(lat) / 2));
    }

    static URI request(Area area, String product) {
        int size = area.radius() * 2 + 1;
        double edge = area.radius() + 0.5;
        // EPSG:4326 in WMS 1.3.0 has latitude first. BBOX encloses pixel edges, rows start at the north.
        String bbox = String.format(Locale.ROOT, "%.9f,%.9f,%.9f,%.9f",
            area.lat(edge), area.lon(-edge), area.lat(-edge), area.lon(edge));
        return URI.create("https://data.geopf.fr/wms-r?SERVICE=WMS&VERSION=1.3.0&REQUEST=GetMap"
            + "&LAYERS=IGNF_LIDAR-HD_" + product + "_ELEVATION.ELEVATIONGRIDCOVERAGE.WGS84G"
            + "&STYLES=normal&CRS=EPSG:4326&FORMAT=image%2Fx-bil%3Bbits%3D32"
            + "&WIDTH=" + size + "&HEIGHT=" + size + "&BBOX=" + bbox);
    }

    static float[] decode(byte[] bil) {
        float[] result = new float[bil.length / Float.BYTES];
        ByteBuffer.wrap(bil).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(result);
        return result;
    }
}
