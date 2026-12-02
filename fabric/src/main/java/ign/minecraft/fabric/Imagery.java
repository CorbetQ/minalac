package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** One orthophoto pixel per block and independent, object-linked ground photographs. */
final class Imagery {
    static final Logger LOG = LoggerFactory.getLogger("Minalac/Imagerie");
    static final Imagery NONE = new Imagery(null, 0, Map.of());
    private final BufferedImage aerial;
    private final int radius;
    private final Map<Long, CommonsPhotos.Observation> photos;

    Imagery(BufferedImage aerial, int radius, Map<Long, CommonsPhotos.Observation> photos) {
        this.aerial = aerial;
        this.radius = radius;
        this.photos = Map.copyOf(photos);
    }

    static Imagery fetch(Area area, List<Building> buildings, List<Feature> roads) throws InterruptedException {
        BufferedImage aerial = null;
        if (RegionalStyle.inFrenchCoverage(area.latitude(), area.longitude())) {
            try {
                aerial = orthophoto(area);
            } catch (IOException e) {
                LOG.warn("Orthophoto IGN indisponible : {}", e.getMessage());
            }
        }
        var imagery = new Imagery(aerial, area.radius(), CommonsPhotos.fetch(buildings, roads, area.radius()));
        LOG.info("{}", imagery.attribution());
        imagery.photoCredits().forEach(credit -> LOG.info("Photographie utilisée : {}", credit));
        return imagery;
    }

    static BufferedImage orthophoto(Area area) throws IOException, InterruptedException {
        // WMS 1.3 CRS:84 uses longitude,latitude. Match pixel centres to the integer block centres.
        int size = 2 * area.radius() + 1;
        double edge = area.radius() + 0.5;
        String bbox = String.format(Locale.ROOT, "%.9f,%.9f,%.9f,%.9f",
            area.lon(-edge), area.lat(edge), area.lon(edge), area.lat(-edge));
        var uri = URI.create("https://data.geopf.fr/wms-r/wms?SERVICE=WMS&VERSION=1.3.0&REQUEST=GetMap"
            + "&LAYERS=ORTHOIMAGERY.ORTHOPHOTOS&STYLES=&CRS=CRS:84&FORMAT=image/png&TRANSPARENT=TRUE"
            + "&BBOX=" + bbox + "&WIDTH=" + size + "&HEIGHT=" + size);
        var raster = decode(GeoHttp.get(uri, 3 * 1024 * 1024), size * size);
        if (raster.getWidth() != size || raster.getHeight() != size) {
            throw new IOException("Dimensions du raster IGN inattendues");
        }
        // An out-of-coverage WMS response can be a valid but transparent or constant raster.
        int reference = -1;
        for (int z = 0; z < size; z += 3) {
            for (int x = 0; x < size; x += 3) {
                int rgb = pixel(raster.getRGB(x, z));
                if (rgb >= 0) {
                    if (reference >= 0 && reference != rgb) return raster;
                    reference = rgb;
                }
            }
        }
        return null;
    }

    static BufferedImage decode(byte[] data, int maxPixels) throws IOException {
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IOException("Format d’image inconnu");
            var reader = readers.next();
            try {
                reader.setInput(input, true, true);
                if ((long) reader.getWidth(0) * reader.getHeight(0) > maxPixels) {
                    throw new IOException("Dimensions d’image trop grandes");
                }
                return reader.read(0);
            } finally {
                reader.dispose();
            }
        }
    }

    boolean available() {
        return aerial != null;
    }

    String attribution() {
        String aerialCredit = available() ? "Orthophoto IGN (Géoplateforme)" : "Orthophoto indisponible";
        return aerialCredit + " · " + photos.size() + " objet(s) avec photographie Wikimedia Commons";
    }

    List<String> photoCredits() {
        return photos.values().stream().map(CommonsPhotos.Observation::credit).distinct().sorted().toList();
    }

    int facadeRgb(Feature feature) {
        var photo = photos.get(feature.id());
        return photo == null ? -1 : photo.rgb();
    }

    /** Packed sRGB, -1 for no observation. Local axes are east and south. */
    int rgbAt(int x, int z) {
        if (aerial == null || x < -radius || x > radius || z < -radius || z > radius) return -1;
        return pixel(aerial.getRGB(x + radius, z + radius));
    }

    private static int pixel(int argb) {
        int rgb = argb & 0xFFFFFF;
        return (argb >>> 24) < 128 || rgb == 0 || rgb == 0xFFFFFF ? -1 : rgb;
    }

    int roofRgb(Building building) {
        if (aerial == null) return -1;
        var ring = building.feature().line();
        var bounds = Raster.bounds(ring, radius);
        var samples = new Colours();
        int step = Math.max(1, Math.max(bounds.maxX() - bounds.minX(), bounds.maxZ() - bounds.minZ()) / 30);
        for (int z = bounds.minZ(); z <= bounds.maxZ(); z += step) {
            for (int x = bounds.minX(); x <= bounds.maxX(); x += step) {
                if (interior(building, x, z) && interior(building, x + 1, z) && interior(building, x - 1, z)
                    && interior(building, x, z + 1) && interior(building, x, z - 1)) {
                    samples.addSurface(rgbAt(x, z));
                }
            }
        }
        return samples.dominant(3);
    }

    private static boolean interior(Building building, int x, int z) {
        if (!Raster.inside(building.feature().line(), x, z)) return false;
        for (var hole : building.holes()) {
            if (Raster.inside(hole, x, z)) return false;
        }
        return true;
    }

    int roadRgb(Feature feature) {
        if (aerial == null) return -1;
        var samples = new Colours();
        for (var segment : Raster.segments(feature.line(), radius)) {
            double length = (segment.clipEnd() - segment.clipStart()) * segment.length();
            int steps = Math.max(1, (int) Math.ceil(length / 3));
            for (int i = 0; i < steps; i++) {
                Point point = segment.at(lerp((i + 0.5) / steps, segment.clipStart(), segment.clipEnd()));
                int rgb = rgbAt((int) Math.round(point.x()), (int) Math.round(point.z()));
                if (rgb >= 0 && ((rgb >>> 16) < 205 || (rgb >>> 8 & 255) < 205 || (rgb & 255) < 205)) {
                    samples.addSurface(rgb);
                }
            }
        }
        return samples.dominant(3);
    }

    /** Coarse colour mode suppresses small objects and cast shadows before estimating the mean. */
    static final class Colours {
        private final int[] count = new int[512];
        private final int[] reds = new int[512];
        private final int[] greens = new int[512];
        private final int[] blues = new int[512];
        private int total;

        void addSurface(int rgb) {
            if (rgb < 0) return;
            int red = rgb >>> 16;
            int green = rgb >>> 8 & 255;
            int blue = rgb & 255;
            if (Math.max(red, Math.max(green, blue)) < 30 || green > red * 1.12 && green > blue * 1.12) return;
            add(rgb);
        }

        void add(int rgb) {
            int red = rgb >>> 16;
            int green = rgb >>> 8 & 255;
            int blue = rgb & 255;
            int bin = (red >> 5) * 64 + (green >> 5) * 8 + (blue >> 5);
            count[bin]++;
            reds[bin] += red;
            greens[bin] += green;
            blues[bin] += blue;
            total++;
        }

        int dominant(int minimum) {
            if (total < minimum) return -1;
            int best = 0;
            for (int i = 1; i < count.length; i++) {
                if (count[i] > count[best]) best = i;
            }
            int n = count[best];
            return (reds[best] / n << 16) | (greens[best] / n << 8) | blues[best] / n;
        }
    }
}
