package ign.minecraft.fabric;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class MinalacMod implements ModInitializer {
    static final Logger LOGGER = LoggerFactory.getLogger("Minalac");
    private static final Map<MinecraftServer, GenerationJob> JOBS = new ConcurrentHashMap<>();
    private static final String[] STYLES = java.util.Arrays.stream(RegionalStyle.values())
        .map(style -> style.name().toLowerCase(Locale.ROOT)).toArray(String[]::new);

    @Override
    public void onInitialize() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, environment) -> dispatcher.register(
            literal("minalac")
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .executes(context -> tell(context.getSource(),
                    "Minalac · /minalac station <nom et ville> · /minalac importer <latitude> <longitude> <rayon> [style] · /minalac prolonger <direction> · /minalac demo [style] · /minalac statut"))
                .then(literal("station").then(argument("recherche", StringArgumentType.greedyString())
                    .executes(context -> StationSearch.search(context.getSource(), StringArgumentType.getString(context, "recherche")))))
                .then(literal("prolonger")
                    .then(literal("nord").executes(c -> extend(c.getSource(), Direction.NORTH)))
                    .then(literal("sud").executes(c -> extend(c.getSource(), Direction.SOUTH)))
                    .then(literal("est").executes(c -> extend(c.getSource(), Direction.EAST)))
                    .then(literal("ouest").executes(c -> extend(c.getSource(), Direction.WEST))))
                .then(literal("importer")
                    .then(argument("latitude", DoubleArgumentType.doubleArg(-80, 80))
                        .then(argument("longitude", DoubleArgumentType.doubleArg(-180, 180))
                            .then(argument("rayon", IntegerArgumentType.integer(32, Geography.MAX_RADIUS))
                                .executes(context -> importArea(context, null))
                                .then(styleArgument().executes(context -> importArea(context, readStyle(context))))))))
                .then(literal("demo").executes(context -> start(context.getSource(), Demo.AREA, null, true))
                    .then(styleArgument().executes(context -> start(context.getSource(), Demo.AREA, readStyle(context), true))))
                .then(literal("statut").executes(context -> {
                    var job = JOBS.get(context.getSource().getServer());
                    return tell(context.getSource(), job == null ? "Aucune génération Minalac en cours." : job.status());
                }))));
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            var job = JOBS.get(server);
            if (job != null && job.tick()) {
                JOBS.remove(server, job);
            }
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            var job = JOBS.remove(server);
            if (job != null) {
                job.stop();
            }
        });
        LOGGER.info("Minalac Fabric chargé");
    }

    private static com.mojang.brigadier.builder.RequiredArgumentBuilder<CommandSourceStack, String> styleArgument() {
        return argument("style", StringArgumentType.word())
            .suggests((context, builder) -> SharedSuggestionProvider.suggest(STYLES, builder));
    }

    private static RegionalStyle readStyle(CommandContext<CommandSourceStack> context)
        throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        String name = StringArgumentType.getString(context, "style");
        try {
            return RegionalStyle.valueOf(name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new com.mojang.brigadier.exceptions.SimpleCommandExceptionType(Component.literal("Style régional inconnu.")).create();
        }
    }

    private static int importArea(CommandContext<CommandSourceStack> context, RegionalStyle style) {
        double lat = DoubleArgumentType.getDouble(context, "latitude");
        double lon = DoubleArgumentType.getDouble(context, "longitude");
        int radius = IntegerArgumentType.getInteger(context, "rayon");
        try {
            return start(context.getSource(), new Geography.Area(lat, lon, radius), style, false);
        } catch (IllegalArgumentException e) {
            context.getSource().sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
    }

    private static int start(CommandSourceStack source, Geography.Area area, RegionalStyle override, boolean demo) {
        return startAt(source,area,override,demo,BlockPos.containing(source.getPosition()),null);
    }

    private static int extend(CommandSourceStack source, Direction direction) {
        var server = source.getServer();
        if (!source.getLevel().dimension().equals(Level.OVERWORLD) || JOBS.containsKey(server)) {
            source.sendFailure(Component.literal("Place-toi dans le monde principal et attends la fin de l’import en cours."));
            return 0;
        }
        var world = server.getWorldPath(LevelResource.ROOT);
        var at = BlockPos.containing(source.getPosition());
        Thread.ofVirtual().name("minalac-secteur-voisin").start(() -> {
            try {
                var tile = ImportGrid.next(world,at,direction);
                server.execute(() -> startAt(source,tile.area(),null,false,tile.centre(),tile.datum()));
            } catch (java.io.IOException | RuntimeException e) {
                server.execute(() -> source.sendFailure(Component.literal("Extension du secteur · " + e.getMessage())));
            }
        });
        return tell(source,"Recherche du secteur voisin…");
    }

    private static int startAt(CommandSourceStack source, Geography.Area area, RegionalStyle override, boolean demo,
                               BlockPos at, ImportGrid.Datum datum) {
        var server = source.getServer();
        var level = source.getLevel();
        if (!level.dimension().equals(Level.OVERWORLD)) {
            source.sendFailure(Component.literal("Lance Minalac dans le monde principal."));
            return 0;
        }
        BlockPos corner = at.offset(area.radius(), 0, area.radius());
        BlockPos other = at.offset(-area.radius(), 0, -area.radius());
        if (!level.getWorldBorder().isWithinBounds(corner) || !level.getWorldBorder().isWithinBounds(other)) {
            source.sendFailure(Component.literal("La zone dépasse la bordure du monde."));
            return 0;
        }
        int minY = level.getMinY();
        int maxY = level.getMaxY();
        int anchor = Math.clamp(at.getY() - 1, minY + 27, maxY - 38);
        RegionalStyle style = override == null ? RegionalStyle.at(area.latitude(), area.longitude()) : override;
        GenerationJob job = new GenerationJob(source, at, area, style, anchor, demo, datum);
        if (JOBS.putIfAbsent(server, job) != null) {
            source.sendFailure(Component.literal("Une génération est déjà en cours. Consulte /minalac statut."));
            return 0;
        }
        job.start();
        return tell(source, "Minalac prépare " + (area.radius() * 2 + 1) + " × " + (area.radius() * 2 + 1)
            + " blocs, centre X " + at.getX() + " Z " + at.getZ() + ", altitude demandée Y " + anchor + " · " + style.label + ".");
    }

    static int tell(CommandSourceStack source, String text) {
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }
}
