package ign.minecraft.fabric;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Resolve a French passenger station by name through the IGN public POI index. */
final class StationSearch {
    record Result(String name, String city, String mode, double latitude, double longitude) {
        String command() {
            return String.format(
                    Locale.ROOT,
                    "/minalac importer %.6f %.6f %d",
                    latitude,
                    longitude,
                    mode.equals("Train") ? 192 : 128);
        }
    }

    private static final Set<MinecraftServer> PENDING = ConcurrentHashMap.newKeySet();

    static int search(CommandSourceStack source, String text) {
        String query = text.strip();
        if (query.length() < 2 || query.length() > 160) {
            source.sendFailure(
                    Component.literal(
                            "Indique un nom de gare ou de station et sa commune (2 à 160"
                                + " caractères)."));
            return 0;
        }
        var server = source.getServer();
        if (!PENDING.add(server))
            return MinalacMod.tell(source, "Une recherche de station est en cours.");
        Thread.ofVirtual()
                .name("minalac-stations")
                .start(
                        () -> {
                            try {
                                List<Result> found = lookup(query);
                                server.execute(
                                        () -> {
                                            if (found.isEmpty()) {
                                                MinalacMod.tell(
                                                        source,
                                                        "Aucune gare ou station trouvée dans"
                                                            + " l’index IGN. Précise le nom et la"
                                                            + " ville.");
                                                return;
                                            }
                                            MinalacMod.tell(
                                                    source,
                                                    "Stations IGN · Clique sur une ligne pour"
                                                        + " préparer sa commande d’import.");
                                            for (Result result : found) {
                                                var label =
                                                        Component.literal(
                                                                        result.mode
                                                                                + " · "
                                                                                + result.name
                                                                                + " · "
                                                                                + result.city
                                                                                + "   "
                                                                                + result.command())
                                                                .withStyle(
                                                                        s ->
                                                                                s.withUnderlined(
                                                                                                true)
                                                                                        .withClickEvent(
                                                                                                new ClickEvent
                                                                                                        .SuggestCommand(
                                                                                                        result
                                                                                                                .command())));
                                                source.sendSuccess(() -> label, false);
                                            }
                                        });
                            } catch (IOException | RuntimeException e) {
                                server.execute(
                                        () ->
                                                source.sendFailure(
                                                        Component.literal(
                                                                "La recherche IGN est indisponible."
                                                                    + " Réessaie ou utilise"
                                                                    + " /minalac importer avec les"
                                                                    + " coordonnées.")));
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            } finally {
                                PENDING.remove(server);
                            }
                        });
        return MinalacMod.tell(source, "Recherche de la station en France…");
    }

    static List<Result> lookup(String query) throws IOException, InterruptedException {
        URI uri =
                URI.create(
                        "https://data.geopf.fr/geocodage/search?index=poi&limit=18&q="
                                + URLEncoder.encode(query, StandardCharsets.UTF_8));
        return parse(new String(GeoHttp.get(uri, 512 * 1024), StandardCharsets.UTF_8));
    }

    static List<Result> parse(String json) {
        List<Result> results = new ArrayList<>();
        for (JsonElement element :
                JsonParser.parseString(json).getAsJsonObject().getAsJsonArray("features")) {
            var object = element.getAsJsonObject();
            var attributes = object.getAsJsonObject("properties");
            var geometry = object.getAsJsonObject("geometry");
            if (attributes == null
                    || geometry == null
                    || !attributes.has("category")
                    || !attributes.has("toponym")
                    || !"Point".equals(geometry.get("type").getAsString())) continue;
            String mode = "";
            for (var c : attributes.getAsJsonArray("category")) {
                mode =
                        switch (c.getAsString()) {
                            case "station de métro" -> "Métro";
                            case "station de tramway" -> "Tram";
                            case "gare voyageurs", "gare voyageurs et fret", "halte ferroviaire" ->
                                    "Train";
                            default -> "";
                        };
                if (!mode.isEmpty()) break;
            }
            if (mode.isEmpty()) continue;
            var coordinates = geometry.getAsJsonArray("coordinates");
            var cities = attributes.getAsJsonArray("city");
            if (coordinates.size() < 2) continue;
            var result =
                    new Result(
                            attributes.get("toponym").getAsString(),
                            cities == null || cities.isEmpty() ? "" : cities.get(0).getAsString(),
                            mode,
                            coordinates.get(1).getAsDouble(),
                            coordinates.get(0).getAsDouble());
            if (!Double.isFinite(result.latitude())
                    || !Double.isFinite(result.longitude())
                    || Math.abs(result.latitude()) > 80
                    || Math.abs(result.longitude()) >= 180
                    || results.contains(result)) continue;
            results.add(result);
            if (results.size() == 5) break;
        }
        return List.copyOf(results);
    }

    private StationSearch() {}
}
