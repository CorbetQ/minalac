package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/** Measured planimetric outlines which complement transport centrelines. */
final class TransportSurfaces {
    private final GenerationPlan plan;
    private final List<Feature> decks = new ArrayList<>();
    private final List<Feature> platforms = new ArrayList<>();
    private final List<Feature> plazas = new ArrayList<>();
    private final boolean[] reserved;

    TransportSurfaces(GenerationPlan plan, List<Feature> features) {
        this.plan = plan;
        reserved = new boolean[plan.ground.length];
        for (Feature feature : features) {
            if (isBridgeOutline(feature)) {
                decks.add(feature);
            } else if (isPlatform(feature)) {
                if (!MetroStations.buriedPlatform(feature) && feature.line().size() > 1) platforms.add(feature);
            } else if (isPavedArea(feature)) {
                plazas.add(feature);
            }
        }
    }

    static boolean isBridgeOutline(Feature feature) {
        return "bridge".equals(feature.tag("man_made")) && closed(feature);
    }

    static boolean isPlatform(Feature feature) {
        return "platform".equals(feature.tag("railway")) || "platform".equals(feature.tag("public_transport"));
    }

    static boolean isPavedArea(Feature feature) {
        return closed(feature) && (feature.tagged("area:highway") || feature.tag("area").equals("yes") && feature.tagged("highway"));
    }

    static boolean closed(Feature feature) {
        return feature.line().size() >= 4 && feature.line().getFirst().equals(feature.line().getLast());
    }

    static boolean inside(Feature feature, double x, double z) {
        return Raster.inside(feature.line(), x, z) && feature.holes().stream().noneMatch(ring -> Raster.inside(ring, x, z));
    }

    boolean reserved(int i) {
        return reserved[i];
    }

    Feature deckFor(Feature road, int layer) {
        for (Feature deck : decks) {
            if (deck.numeric("layer", 1, -3, 3) != layer) continue;
            for (var segment : Raster.segments(road.line(), plan.radius + 3)) {
                Point p = segment.at((segment.clipStart() + segment.clipEnd()) / 2);
                if (inside(deck, (int) Math.round(p.x()), (int) Math.round(p.z()))) return deck;
            }
        }
        return null;
    }

    void mark(int index) {
        reserved[index] = true;
    }

    // Before the building pass, so an awning can subsequently stand above a mapped platform.
    void prepareGround(boolean[] tracks) {
        for (Feature feature : plazas) {
            if (feature.numeric("layer", 0, -3, 3) != 0) continue;
            boolean road = Set.of("motorway", "trunk", "primary", "secondary", "tertiary", "residential", "service")
                .contains(feature.tag("area:highway"));
            Block surface = paving(feature, road);
            paint(feature, (x, z) -> {
                int i = plan.index(x, z);
                reserved[i] = true;
                if (plan.water[i] == Integer.MIN_VALUE) plan.put(i, plan.ground[i], surface);
            });
        }
        for (Feature feature : platforms) {
            if (feature.tagged("bridge") || feature.numeric("layer", 0, -9, 9) > 0) {
                paint(feature, (x, z) -> mark(plan.index(x, z)));
                continue;
            }
            if (feature.tag("location").equals("underground") || feature.numeric("level", 0, -10, 10) < 0
                    || "bus".equals(feature.tag("platform")) || feature.tag("bus").equals("yes") && !feature.tagged("railway")) continue;
            boolean tactile = feature.tag("tactile_paving").equals("yes");
            paint(feature, (x, z) -> {
                int i = plan.index(x,z);
                reserved[i] = true;
                if (tracks[i] || plan.roadDeck[i] != Integer.MIN_VALUE || plan.water[i] != Integer.MIN_VALUE) return;
                int y = plan.ground[i];
                plan.put(i, y, Blocks.STONE_BRICKS);
                boolean rim = nearTrack(x,z,tracks);
                plan.put(i, y + 1, rim && tactile ? Blocks.SMOOTH_SANDSTONE_SLAB
                    : rim ? Blocks.SMOOTH_STONE_SLAB : Blocks.POLISHED_ANDESITE_SLAB);
            });
        }
    }

    private boolean nearTrack(int x, int z, boolean[] tracks) {
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                if (dx * dx + dz * dz <= 5 && plan.contains(x + dx, z + dz) && tracks[plan.index(x + dx, z + dz)]) return true;
            }
        }
        return false;
    }

    static Block paving(Feature feature, boolean road) {
        return switch (feature.tag("surface")) {
            case "asphalt" -> Blocks.GRAY_CONCRETE;
            case "cobblestone", "sett" -> Blocks.COBBLESTONE;
            case "paving_stones" -> Blocks.STONE_BRICKS;
            case "gravel", "fine_gravel" -> Blocks.GRAVEL;
            case "unpaved", "ground", "dirt" -> Blocks.COARSE_DIRT;
            case "sand" -> Blocks.SANDSTONE;
            case "wood" -> Blocks.OAK_PLANKS;
            default -> road ? Blocks.GRAY_CONCRETE : Blocks.POLISHED_ANDESITE;
        };
    }

    interface Pixel { void accept(int x, int z); }

    void paint(Feature feature, Pixel pixel) {
        if (closed(feature)) {
            var b = Raster.bounds(feature.line(), plan.radius);
            for (int z = b.minZ(); z <= b.maxZ(); z++) {
                for (int x = b.minX(); x <= b.maxX(); x++) {
                    if (inside(feature, x, z)) pixel.accept(x, z);
                }
            }
        } else {
            double width = feature.numeric("width", 3, 1, 12) / 2.0;
            for (var s : Raster.segments(feature.line(), plan.radius + width)) {
                var b = s.bounds(plan.radius, width);
                for (int z = b.minZ(); z <= b.maxZ(); z++) {
                    for (int x = b.minX(); x <= b.maxX(); x++) {
                        if (s.at(s.projection(x,z)).distance(new Point(x,z)) <= width) pixel.accept(x,z);
                    }
                }
            }
        }
    }
}
