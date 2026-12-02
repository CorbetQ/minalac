package ign.minecraft.fabric;

import java.io.IOException;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelResource;

final class GenerationJob {
    private static final int PLACEMENT_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE
        | Block.UPDATE_SKIP_ON_PLACE | Block.UPDATE_SUPPRESS_DROPS;
    private static final int BLOCKS_PER_TICK = 8_192;
    private static final long NANOS_PER_TICK = 8_000_000;
    private final CommandSourceStack source;
    private final ServerLevel level;
    private final BlockPos origin;
    private record Prepared(GenerationPlan plan, ImportRecord record) {}
    private final CompletableFuture<Prepared> prepared = new CompletableFuture<>();
    private final Thread worker;
    private final BlockPos.MutableBlockPos position = new BlockPos.MutableBlockPos();

    private GenerationPlan plan;
    private ImportRecord record;
    private int chunkX;
    private int chunkZ;
    private int x;
    private int z;
    private int minX;
    private int maxX;
    private int maxZ;
    private int y;
    private int top;
    private int completed;
    private short[] column;

    GenerationJob(CommandSourceStack source, BlockPos origin, Geography.Area area, RegionalStyle style, int anchor, boolean demo) {
        this(source,origin,area,style,anchor,demo,null);
    }

    GenerationJob(CommandSourceStack source, BlockPos origin, Geography.Area area, RegionalStyle style, int anchor,
                  boolean demo, ImportGrid.Datum datum) {
        this.source = source;
        level = source.getLevel();
        this.origin = origin;
        int minY = level.getMinY();
        int maxY = level.getMaxY();
        worker = Thread.ofVirtual().name("minalac-preparation").unstarted(() -> {
            try {
                var data = demo ? Demo.data() : GeoData.fetch(area);
                Instant retrievedAt = Instant.now();
                var result = GenerationPlan.create(area, data, style, anchor, minY, maxY, datum);
                var metadata = demo ? null : ImportRecord.from(area, data, origin.getX(), result.anchorY,
                    origin.getZ(), result.reliefScale, style.label, FabricLoader.getInstance()
                        .getModContainer("minalac").orElseThrow().getMetadata().getVersion().getFriendlyString(), retrievedAt, result.datum);
                prepared.complete(new Prepared(result, metadata));
            } catch (Exception failure) {
                prepared.completeExceptionally(failure);
            } catch (Error error) {
                prepared.completeExceptionally(error);
                throw error;
            }
        });
    }

    void start() {
        worker.start();
    }

    void stop() {
        worker.interrupt();
    }

    String status() {
        if (plan == null) {
            return "Minalac prépare les données et le plan de génération.";
        }
        return "Minalac place les blocs · " + (completed * 100 / plan.columns.length) + " %.";
    }

    // Only the server thread reads or writes the level. Visit a chunk at a time.
    boolean tick() {
        try {
            if (plan == null) {
                if (!prepared.isDone()) {
                    return false;
                }
                Prepared result = prepared.join();
                plan = result.plan();
                record = result.record();
                if (plan.reliefScale < 0.999) {
                    MinalacMod.tell(source, "Relief ajusté à " + Math.round(plan.reliefScale * 100)
                        + " % de sa hauteur pour tenir dans le monde.");
                }
                chunkZ = (origin.getZ() - plan.radius) >> 4;
                chunkX = (origin.getX() - plan.radius) >> 4;
                beginChunk();
                MinalacMod.tell(source, "Minalac commence la construction · sol central Y " + plan.anchorY
                    + " · " + plan.source + (record == null ? "" : " · " + plan.imagery.attribution())
                    + (plan.surface.available() ? " · hauteurs LiDAR IGN" : "") + ".");
            }
            return place();
        } catch (RuntimeException failure) {
            Throwable cause = failure instanceof CompletionException && failure.getCause() != null ? failure.getCause() : failure;
            MinalacMod.LOGGER.error("Échec de la génération Minalac", cause);
            String reason = cause instanceof java.io.IOException || cause instanceof IllegalArgumentException
                ? cause.getMessage() : "consulte le journal du jeu";
            source.sendFailure(Component.literal("Échec Minalac · " + reason + (plan == null ? "" : " · génération interrompue en cours d’écriture.")));
            return true;
        }
    }

    private boolean place() {
        long deadline = System.nanoTime() + NANOS_PER_TICK;
        int remaining = BLOCKS_PER_TICK;
        while (remaining > 0 && System.nanoTime() < deadline) {
            if (column == null) {
                beginColumn();
            }
            while (y <= top && remaining > 0) {
                int row = y - plan.bottom;
                var state = row < 0 ? Blocks.STONE.defaultBlockState()
                    : row < column.length ? plan.state(column[row]) : Blocks.AIR.defaultBlockState();
                position.set(x, y++, z);
                if (level.getBlockState(position) != state) {
                    level.setBlock(position, state, PLACEMENT_FLAGS);
                }
                remaining--;
            }
            if (y <= top) {
                break;
            }
            column = null;
            completed++;
            if (++x > maxX) {
                x = minX;
                if (++z > maxZ) {
                    if (nextChunk()) {
                        beginChunk();
                        return false;
                    }
                    for (var label : plan.roadLabels) label.apply(level, origin);
                    String attribution = plan.source;
                    if (record != null) {
                        attribution = "© les contributeurs d’OpenStreetMap (ODbL) · altitude " + plan.source
                            + (record.includesIgnBdTopoWater() ? " · hydrographie IGN BD TOPO" : "")
                            + (record.ignRoadSectionIds().isEmpty() ? "" : " · tronçons routiers IGN BD TOPO")
                            + (record.ignRailSectionIds().isEmpty() ? "" : " · profil du tramway IGN BD TOPO");
                        try {
                            record.write(level.getServer().getWorldPath(LevelResource.ROOT));
                        } catch (IOException failure) {
                            MinalacMod.LOGGER.warn("Écriture de la fiche de provenance impossible", failure);
                            MinalacMod.tell(source, "La construction est terminée. La fiche de provenance n’a pas pu être enregistrée.");
                        }
                    }
                    MinalacMod.tell(source, "Minalac a terminé autour de X " + origin.getX() + " Z " + origin.getZ()
                        + " · " + plan.style.label + " · " + attribution + ".");
                    return true;
                }
            }
        }
        return false;
    }

    private boolean nextChunk() {
        if (++chunkX > (origin.getX() + plan.radius) >> 4) {
            chunkX = (origin.getX() - plan.radius) >> 4;
            chunkZ++;
        }
        return chunkZ <= (origin.getZ() + plan.radius) >> 4;
    }

    private void beginChunk() {
        level.getChunk(chunkX, chunkZ);
        minX = Math.max(origin.getX() - plan.radius, chunkX << 4);
        maxX = Math.min(origin.getX() + plan.radius, (chunkX << 4) + 15);
        maxZ = Math.min(origin.getZ() + plan.radius, (chunkZ << 4) + 15);
        x = minX;
        z = Math.max(origin.getZ() - plan.radius, chunkZ << 4);
    }

    private void beginColumn() {
        int index = plan.index(x - origin.getX(), z - origin.getZ());
        column = plan.columns[index];
        int oldSurface = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
        y = Math.max(Math.max(level.getMinY() + 1, plan.bottom - 32), Math.min(oldSurface, plan.bottom));
        top = Math.max(oldSurface - 1, plan.bottom + column.length - 1);
    }
}
