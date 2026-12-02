package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import java.util.Locale;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

record BuildingMaterials(Block wall, Block trim, Block foundation, Block floor, Block glass, Block door,
                         Block roof, Block stairs) {
    static BuildingMaterials resolve(GenerationPlan plan, Building building, String type, long seed, boolean flat) {
        Feature feature = building.feature();
        RegionalStyle style = plan.style;
        String roofMaterial = feature.tag("roof:material");
        Block roof = style.roof(roofMaterial, flat);
        if (roofMaterial.isEmpty()) {
            int color = taggedColor(feature.tag("roof:colour"));
            if (color == -1) color = plan.imagery.roofRgb(building);
            if (color != -1) roof = roofFromColor(color, flat);
        }
        Block wall = style.wall(seed, type, feature.tag("building:material"));
        if (feature.tag("building:material").isEmpty()) {
            int color = taggedColor(feature.tag("building:colour"));
            if (color == -1) color = plan.imagery.facadeRgb(feature);
            if (color != -1) wall = wallFromColor(color);
            else if (type.equals("train_station")) wall = Blocks.SMOOTH_STONE;
        }
        int photo = plan.imagery.facadeRgb(feature);
        Block trim = photo >= 0 ? wallFromColor(photo) : RegionalStyle.block(style.trim);
        return new BuildingMaterials(wall, trim, RegionalStyle.block(style.paving),
            RegionalStyle.block(style.wood + "_planks"), Blocks.LIGHT_GRAY_STAINED_GLASS,
            RegionalStyle.block(style.wood + "_door"), roof, stairsFor(roof));
    }

    static Block stairsFor(Block roof) {
        if (roof == Blocks.DEEPSLATE_TILES) return Blocks.DEEPSLATE_TILE_STAIRS;
        if (roof == Blocks.POLISHED_DEEPSLATE) return Blocks.POLISHED_DEEPSLATE_STAIRS;
        if (roof == Blocks.DEEPSLATE_BRICKS) return Blocks.DEEPSLATE_BRICK_STAIRS;
        if (roof == Blocks.BRICKS) return Blocks.BRICK_STAIRS;
        if (roof == Blocks.DARK_OAK_PLANKS) return Blocks.DARK_OAK_STAIRS;
        if (roof == Blocks.POLISHED_ANDESITE) return Blocks.POLISHED_ANDESITE_STAIRS;
        return null;
    }

    /** Local changes of covering must be supported by several nearby pixels inside this footprint. */
    Block coveringAt(GenerationPlan plan, BuildingFootprint footprint, BuildingFootprint.Cell cell, boolean flat) {
        int nearBlack = 0, nearWhite = 0, redTile = 0, count = 0;
        for (int dz = -2; dz <= 2; dz += 2) {
            for (int dx = -2; dx <= 2; dx += 2) {
                int x = cell.x() + dx, z = cell.z() + dz;
                if (!footprint.contains(x, z)) continue;
                int rgb = plan.imagery.rgbAt(x, z);
                if (rgb < 0) continue;
                int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
                if (g > r * 1.12 && g > b * 1.12) continue;
                count++;
                if (r > g * 1.26 && r > b + 28) redTile++;
                else if (Math.max(r, Math.max(g, b)) < 108) nearBlack++;
                else if (Math.min(r, Math.min(g, b)) > 188) nearWhite++;
            }
        }
        int threshold = Math.max(4, (count * 3 + 3) / 4);
        if (redTile >= threshold) return Blocks.BRICKS;
        if (nearBlack >= threshold) return flat ? Blocks.GRAY_CONCRETE : Blocks.DEEPSLATE_TILES;
        if (nearWhite >= threshold) return Blocks.SMOOTH_STONE;
        return roof;
    }

    private static Block roofFromColor(int rgb, boolean flat) {
        int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
        if (r > g * 1.16 && r - b > 23) return Blocks.BRICKS;
        if (g > r * 1.18 && g > b * 1.12) return Blocks.MOSS_BLOCK;
        int light = (r + 2 * g + b) / 4;
        if (light > 187) return Blocks.SMOOTH_STONE;
        if (light < 83) return Blocks.DEEPSLATE_TILES;
        if (light < 143 && !flat) return Blocks.POLISHED_DEEPSLATE;
        return flat ? Blocks.LIGHT_GRAY_CONCRETE : Blocks.POLISHED_ANDESITE;
    }

    private static Block wallFromColor(int rgb) {
        int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
        if (r > g * 1.32 && r - b > 34) return Blocks.BRICKS;
        if (r > b + 18 && g > b + 7) return r < 142 ? Blocks.TUFF_BRICKS : Blocks.SMOOTH_SANDSTONE;
        if (b > r + 22) return Blocks.LIGHT_BLUE_TERRACOTTA;
        if (g > r + 16) return Blocks.CYAN_TERRACOTTA;
        int light = (r + g + b) / 3;
        if (light > 208) return Blocks.WHITE_CONCRETE;
        if (light < 95) return Blocks.DEEPSLATE_BRICKS;
        return light > 163 ? Blocks.SMOOTH_STONE : Blocks.ANDESITE;
    }

    private static int taggedColor(String color) {
        if (color.matches("#[a-fA-F0-9]{6}")) return Integer.parseInt(color.substring(1), 16);
        return switch (color.toLowerCase(Locale.ROOT)) {
            case "slate", "anthracite", "darkgrey", "darkgray", "black" -> 0x44484e;
            case "gray", "grey", "silver" -> 0x9ca0a6;
            case "red", "maroon", "brown" -> 0x985e49;
            case "orange" -> 0xc07d58;
            case "beige", "cream", "sand" -> 0xe7d8b8;
            case "yellow", "ochre" -> 0xd5b370;
            case "white" -> 0xefeeeb;
            case "green" -> 0x497859;
            case "blue" -> 0x657c9b;
            default -> -1;
        };
    }
}
