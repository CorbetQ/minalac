package ign.minecraft.fabric;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/** Reconstruct freestanding surveyed buildings for which the vector import supplies no footprint. */
final class SurveyedStructures {
    private static final int[] DX = {0, 1, 0, -1};
    private static final int[] DZ = {-1, 0, 1, 0};

    static void render(GenerationPlan plan, Transport transport) {
        if (!plan.surface.available()) return;
        int total = plan.ground.length;
        boolean[] built = new boolean[total];
        boolean[] visited = new boolean[total];
        int[] queue = new int[total];
        for (int i = 0; i < total; i++) {
            int x = i % plan.size - plan.radius;
            int z = i / plan.size - plan.radius;
            built[i] = plan.surface.kindAt(x, z) == SurfaceModel.Kind.BUILDING
                && plan.surface.heightAt(x, z) >= 2.5;
        }

        for (int start = 0; start < total; start++) {
            if (!built[start] || visited[start]) continue;
            visited[start] = true;
            queue[0] = start;
            int length = 1;
            int covered = 0;
            for (int cursor = 0; cursor < length; cursor++) {
                int i = queue[cursor];
                if (occupied(plan, transport, i)) covered++;
                int x = i % plan.size - plan.radius;
                int z = i / plan.size - plan.radius;
                for (int direction = 0; direction < 4; direction++) {
                    int nx = x + DX[direction];
                    int nz = z + DZ[direction];
                    if (!plan.contains(nx, nz)) continue;
                    int next = plan.index(nx, nz);
                    if (built[next] && !visited[next]) {
                        visited[next] = true;
                        queue[length++] = next;
                    }
                }
            }
            // Small fragments and fringes of an existing OSM building are especially sensitive to registration error.
            if (length < 16 || covered * 5 > length) continue;
            for (int cursor = 0; cursor < length; cursor++) {
                int i = queue[cursor];
                if (occupied(plan, transport, i)) continue;
                int x = i % plan.size - plan.radius;
                int z = i / plan.size - plan.radius;
                int roof = roofY(plan, x, z);
                int wallBottom = roof;
                for (int direction = 0; direction < 4; direction++) {
                    int nx = x + DX[direction];
                    int nz = z + DZ[direction];
                    if (!plan.contains(nx, nz) || !built[plan.index(nx, nz)]) {
                        wallBottom = plan.ground[i];
                        break;
                    }
                    wallBottom = Math.min(wallBottom, roofY(plan, nx, nz));
                }
                plan.fill(i, Math.max(plan.ground[i], wallBottom), roof - 1, RegionalStyle.block(plan.style.wall));
                plan.put(i, roof, roofMaterial(plan.imagery.rgbAt(x, z), plan.style));
            }
        }
    }

    private static boolean occupied(GenerationPlan plan, Transport transport, int index) {
        return plan.water[index] != Integer.MIN_VALUE || transport.reservedForTrees(index)
            || plan.columns[index].length > plan.ground[index] - plan.bottom + 2;
    }

    private static int roofY(GenerationPlan plan, int x, int z) {
        return Math.min(plan.ceiling, plan.surveyGround(plan.index(x, z)) + (int) Math.round(plan.surface.heightAt(x, z) * plan.reliefScale));
    }

    private static Block roofMaterial(int rgb, RegionalStyle style) {
        if (rgb < 0) return RegionalStyle.block(style.roof);
        int red = rgb >> 16 & 255;
        int green = rgb >> 8 & 255;
        int blue = rgb & 255;
        if (red - blue > 20 && red > green + 10) return Blocks.TERRACOTTA;
        if (red + green + blue > 485) return Blocks.SMOOTH_STONE;
        return Blocks.DEEPSLATE_TILES;
    }

    private SurveyedStructures() {}
}
