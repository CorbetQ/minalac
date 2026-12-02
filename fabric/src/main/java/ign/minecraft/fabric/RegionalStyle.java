package ign.minecraft.fabric;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

enum RegionalStyle {
    BASSIN_PARISIEN("Bassin parisien", "smooth_sandstone", "calcite", "polished_deepslate", "smooth_stone", "dark_oak", 1),
    BRETAGNE("Bretagne", "andesite", "polished_andesite", "deepslate_tiles", "cobblestone", "spruce", 2),
    NORMANDIE("Normandie", "white_terracotta", "stripped_dark_oak_log", "deepslate_tiles", "stone_bricks", "dark_oak", 2),
    NORD("Nord", "bricks", "smooth_sandstone", "deepslate_bricks", "stone_bricks", "dark_oak", 1),
    ALSACE("Alsace", "white_terracotta", "stripped_spruce_log", "bricks", "granite", "spruce", 2),
    VAL_DE_LOIRE("Val de Loire", "smooth_sandstone", "cut_sandstone", "deepslate_tiles", "andesite", "dark_oak", 2),
    ATLANTIQUE("Façade atlantique", "smooth_quartz", "calcite", "bricks", "smooth_sandstone", "oak", 1),
    SUD_OUEST("Sud-Ouest", "bricks", "terracotta", "orange_terracotta", "smooth_sandstone", "dark_oak", 1),
    PAYS_BASQUE("Pays basque", "white_concrete", "stripped_mangrove_log", "terracotta", "stone_bricks", "dark_oak", 1),
    BOURGOGNE("Bourgogne", "smooth_sandstone", "cut_sandstone", "bricks", "stone_bricks", "oak", 2),
    JURA("Jura", "calcite", "spruce_planks", "terracotta", "cobblestone", "spruce", 2),
    MASSIF_CENTRAL("Massif central", "tuff_bricks", "polished_andesite", "deepslate_tiles", "tuff", "spruce", 2),
    ALPES("Alpes", "spruce_planks", "stripped_dark_oak_log", "dark_oak_planks", "cobblestone", "spruce", 2),
    MEDITERRANEE("Méditerranée", "smooth_sandstone", "yellow_terracotta", "terracotta", "smooth_sandstone", "acacia", 1),
    CORSE("Corse", "polished_granite", "granite", "bricks", "stone_bricks", "oak", 1),
    ANTILLES("Antilles et Guyane", "cyan_terracotta", "white_concrete", "red_terracotta", "smooth_stone", "jungle", 1),
    OCEAN_INDIEN("Océan Indien", "white_concrete", "light_blue_terracotta", "blue_terracotta", "polished_blackstone", "jungle", 1),
    ATLANTIQUE_NORD("Saint-Pierre-et-Miquelon", "light_blue_concrete", "white_concrete", "gray_concrete", "andesite", "spruce", 2),
    GENERAL("Palette générale", "light_gray_terracotta", "stone_bricks", "deepslate_tiles", "cobblestone", "oak", 1);

    final String label;
    final String wall;
    final String trim;
    final String roof;
    final String paving;
    final String wood;
    final int pitch;

    RegionalStyle(String label, String wall, String trim, String roof, String paving, String wood, int pitch) {
        this.label = label;
        this.wall = wall;
        this.trim = trim;
        this.roof = roof;
        this.paving = paving;
        this.wood = wood;
        this.pitch = pitch;
    }

    private record Centre(double lat, double lon, RegionalStyle style) {}
    private static final Centre[] CENTRES = {
        new Centre(48.86, 2.35, BASSIN_PARISIEN), new Centre(47.90, 1.90, BASSIN_PARISIEN),
        new Centre(48.39, -4.49, BRETAGNE), new Centre(48.12, -1.68, BRETAGNE),
        new Centre(49.18, -0.37, NORMANDIE), new Centre(49.44, 1.10, NORMANDIE),
        new Centre(50.63, 3.06, NORD), new Centre(49.90, 2.30, NORD),
        new Centre(48.58, 7.75, ALSACE), new Centre(47.75, 7.34, ALSACE),
        new Centre(47.47, -0.55, VAL_DE_LOIRE), new Centre(47.26, -0.08, VAL_DE_LOIRE),
        new Centre(47.39, 0.69, VAL_DE_LOIRE), new Centre(47.22, -1.55, ATLANTIQUE), new Centre(46.16, -1.15, ATLANTIQUE),
        new Centre(44.84, -0.58, SUD_OUEST), new Centre(43.60, 1.44, SUD_OUEST),
        new Centre(43.71, -1.05, SUD_OUEST), new Centre(43.30, -0.37, SUD_OUEST),
        new Centre(43.49, -1.48, PAYS_BASQUE), new Centre(43.16, -1.24, PAYS_BASQUE),
        new Centre(43.22, -0.89, PAYS_BASQUE), new Centre(47.80, 3.57, BOURGOGNE),
        new Centre(47.32, 5.04, BOURGOGNE), new Centre(47.02, 4.84, BOURGOGNE),
        new Centre(46.68, 5.55, JURA), new Centre(46.71, 6.19, JURA), new Centre(46.39, 5.86, JURA),
        new Centre(45.78, 3.08, MASSIF_CENTRAL), new Centre(45.04, 3.88, MASSIF_CENTRAL),
        new Centre(45.19, 5.73, ALPES), new Centre(45.83, 6.86, ALPES),
        new Centre(43.30, 5.37, MEDITERRANEE), new Centre(43.61, 3.88, MEDITERRANEE),
        new Centre(42.70, 2.89, MEDITERRANEE), new Centre(43.71, 7.26, MEDITERRANEE)
    };

    static RegionalStyle at(double lat, double lon) {
        if (between(lat, 41.3, 43.1) && between(lon, 8.4, 9.7)) {
            return CORSE;
        }
        if (between(lat, 14, 17) && between(lon, -62, -60) || between(lat, 2, 6) && between(lon, -55, -51)) {
            return ANTILLES;
        }
        if (between(lat, -22, -20) && between(lon, 55, 56) || between(lat, -14, -12) && between(lon, 44, 46)) {
            return OCEAN_INDIEN;
        }
        if (between(lat, 46.7, 47.2) && between(lon, -56.6, -55.9)) {
            return ATLANTIQUE_NORD;
        }
        if (!between(lat, 42, 51.2) || !between(lon, -5.3, 8.3)) {
            return GENERAL;
        }
        RegionalStyle best = GENERAL;
        double distance = Double.POSITIVE_INFINITY;
        for (Centre centre : CENTRES) {
            double current = Math.hypot(lat - centre.lat(), (lon - centre.lon()) * Math.cos(Math.toRadians(lat)));
            if (current < distance) {
                best = centre.style();
                distance = current;
            }
        }
        return best;
    }

    static boolean inFrenchCoverage(double lat, double lon) {
        return at(lat, lon) != GENERAL || between(lat, 17.8, 18.2) && between(lon, -63.3, -62.7);
    }

    Block wall(long seed, String building, String material) {
        return switch (material) {
            case "brick", "bricks" -> Blocks.BRICKS;
            case "stone" -> Blocks.STONE_BRICKS;
            case "wood", "timber" -> block(wood + "_planks");
            case "concrete" -> Blocks.LIGHT_GRAY_CONCRETE;
            case "glass" -> Blocks.LIGHT_GRAY_STAINED_GLASS;
            default -> switch (building) {
                case "industrial", "warehouse", "retail" -> Blocks.LIGHT_GRAY_CONCRETE;
                case "greenhouse" -> Blocks.GLASS;
                case "barn", "shed" -> block(wood + "_planks");
                default -> Math.floorMod(seed, 5) == 0 ? block(accentWall()) : block(wall);
            };
        };
    }

    Block roof(String material, boolean flat) {
        return switch (material) {
            case "slate" -> Blocks.DEEPSLATE_TILES;
            case "roof_tiles", "tile" -> Blocks.TERRACOTTA;
            case "metal", "zinc" -> Blocks.LIGHT_GRAY_CONCRETE;
            case "glass" -> Blocks.GLASS;
            case "copper" -> Blocks.WAXED_OXIDIZED_CUT_COPPER;
            default -> flat ? Blocks.POLISHED_ANDESITE : block(roof);
        };
    }

    private String accentWall() {
        return switch (this) {
            case BASSIN_PARISIEN, MEDITERRANEE, ATLANTIQUE, VAL_DE_LOIRE, BOURGOGNE -> "white_terracotta";
            case BRETAGNE, ALPES, CORSE, MASSIF_CENTRAL -> "stone_bricks";
            case NORMANDIE, ALSACE -> "yellow_terracotta";
            case ANTILLES, OCEAN_INDIEN, ATLANTIQUE_NORD -> "light_blue_terracotta";
            case PAYS_BASQUE -> "calcite";
            case JURA -> "spruce_planks";
            case SUD_OUEST, NORD -> "terracotta";
            default -> "smooth_sandstone";
        };
    }

    static Block block(String id) {
        return net.minecraft.core.registries.BuiltInRegistries.BLOCK.getValue(net.minecraft.resources.Identifier.withDefaultNamespace(id));
    }

    private static boolean between(double value, double minimum, double maximum) {
        return value >= minimum && value <= maximum;
    }
}
