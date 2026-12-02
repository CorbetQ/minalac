package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;
import static org.junit.jupiter.api.Assertions.*;

import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ImageryTest {
    @Test
    void blockCentresMatchPhotoPixelsWithNorthAndWestAtTheOrigin() {
        var pixels = new BufferedImage(3, 3, BufferedImage.TYPE_INT_ARGB);
        pixels.setRGB(0, 0, 0xff885533);
        pixels.setRGB(2, 2, 0xff446677);
        var imagery = new Imagery(pixels, 1, Map.of());
        assertEquals(0x885533, imagery.rgbAt(-1, -1));
        assertEquals(0x446677, imagery.rgbAt(1, 1));
        assertEquals(-1, imagery.rgbAt(0, 0));
        assertEquals(-1, imagery.rgbAt(2, 0));
        assertEquals(-1, Imagery.NONE.rgbAt(0, 0));
    }

    @Test
    void roofSamplingExcludesLargeCourtyardsAndGroundOutsideTheFootprint() {
        var pixels = new BufferedImage(31, 31, BufferedImage.TYPE_INT_RGB);
        var roof = new Feature(17, Map.of(), square(13));
        var courtyard = square(8);
        for (int z = -15; z <= 15; z++) {
            for (int x = -15; x <= 15; x++) {
                boolean onRoof = Raster.inside(roof.line(), x, z) && !Raster.inside(courtyard, x, z);
                pixels.setRGB(x + 15, z + 15, onRoof ? 0x70585D : 0xDED4A0);
            }
        }
        var imagery = new Imagery(pixels, 15, Map.of());
        assertEquals(0x70585D, imagery.roofRgb(new Building(roof, List.of(courtyard))));
    }

    @Test
    void excludesBlueSkyAndGreenFoliageFromFacadeSwatch() {
        var photo = new BufferedImage(80, 80, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 80; y++) {
            for (int x = 0; x < 80; x++) {
                photo.setRGB(x, y, x < 30 ? 0x5494C4 : y < 45 ? 0x55954A : 0xBEA384);
            }
        }
        assertEquals(0xBEA384, CommonsPhotos.masonryColour(photo));
    }

    private static List<Point> square(int radius) {
        return List.of(new Point(-radius, -radius), new Point(radius, -radius), new Point(radius, radius),
            new Point(-radius, radius), new Point(-radius, -radius));
    }
}
