package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.WallSignBlock;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.entity.SignBlockEntity;

/** Linear roadside furniture from OSM and georeferenced, photo-interpreted observations. */
final class RoadFurniture {
    record Label(BlockPos local, List<String> lines) {
        void apply(ServerLevel level, BlockPos origin) {
            BlockPos pos = local.offset(origin.getX(), 0, origin.getZ());
            if (level.getBlockEntity(pos) instanceof SignBlockEntity sign) {
                var text = sign.getFrontText();
                for (int i = 0; i < Math.min(4, lines.size()); i++) {
                    text = text.setMessage(i, Component.literal(lines.get(i)));
                }
                sign.setText(text, true);
            }
        }
    }

    static boolean accepts(Feature feature) {
        return feature.tag("barrier").equals("jersey_barrier") || feature.tag("barrier").equals("guard_rail")
            || feature.tag("man_made").equals("gantry");
    }

    static List<Feature> addObservations(Area area, List<Feature> features) throws IOException {
        var result = new ArrayList<>(features);
        try (var stream = RoadFurniture.class.getResourceAsStream("/minalac/road-observations.geojson")) {
            if (stream == null) throw new IOException("Catalogue du mobilier routier introuvable.");
            var collection = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            for (var item : collection.getAsJsonArray("features")) {
                var object = item.getAsJsonObject();
                var properties = object.getAsJsonObject("properties");
                // Repairs to material tags are attached to the identified OSM structure.
                if (properties.has("osm:way")) {
                    long id = properties.get("osm:way").getAsLong();
                    for (int i = 0; i < features.size(); i++) {
                        Feature way = result.get(i);
                        if (way.id() != id || !way.tagged("bridge")) continue;
                        var tags = new HashMap<>(way.tags());
                        for (var entry : properties.entrySet()) {
                            if (!entry.getKey().equals("osm:way")) tags.putIfAbsent(entry.getKey(), entry.getValue().getAsString());
                        }
                        result.set(i, new Feature(id, Map.copyOf(tags), way.line(), way.holes(), way.roadSurvey()));
                    }
                    continue;
                }
                var geometry = object.getAsJsonObject("geometry");
                var coords = geometry.getAsJsonArray("coordinates");
                if (geometry.get("type").getAsString().equals("Polygon")) coords = coords.get(0).getAsJsonArray();
                List<Point> line = new ArrayList<>();
                for (JsonElement pair : coords) {
                    var p = pair.getAsJsonArray();
                    line.add(area.project(p.get(1).getAsDouble(), p.get(0).getAsDouble()));
                }
                if (Raster.segments(line, area.radius()).isEmpty()) continue;
                Map<String, String> tags = new HashMap<>();
                properties.entrySet().forEach(e -> tags.put(e.getKey(), e.getValue().getAsString()));
                result.add(new Feature(object.get("id").getAsLong(), Map.copyOf(tags), List.copyOf(line)));
            }
        }
        return List.copyOf(result);
    }

    static void render(GenerationPlan plan, List<Feature> features) {
        for (Feature f : features) {
            if (!accepts(f) || f.line().size() < 2 || f.numeric("layer", 0, -9, 9) != 0
                || f.tagged("tunnel") || f.tagged("bridge")) continue;
            if (f.tag("man_made").equals("gantry")) gantry(plan, f);
            else barrier(plan, f);
        }
    }

    private static void barrier(GenerationPlan plan, Feature f) {
        boolean metal = f.tag("barrier").equals("guard_rail");
        double length = Raster.length(f.line());
        int startHeight = f.numeric("height:start", f.numeric("height", 1, 1, 10), 1, 10);
        int endHeight = f.numeric("height:end", startHeight, 1, 10);
        var metalRail = Blocks.IRON_TRAPDOOR.defaultBlockState().setValue(BlockStateProperties.HALF, Half.TOP);
        for (var s : Raster.segments(f.line(), plan.radius)) {
            int steps = Math.max(1, (int) Math.ceil(2 * s.length() * (s.clipEnd() - s.clipStart())));
            for (int j = 0; j <= steps; j++) {
                double t = lerp(j / (double) steps, s.clipStart(), s.clipEnd());
                Point p = s.at(t);
                int x = (int) Math.round(p.x()), z = (int) Math.round(p.z());
                int i = plan.index(x, z);
                int y = plan.ground[i];
                if (plan.water[i] != Integer.MIN_VALUE || plan.columns[i].length > y - plan.bottom + 1) continue;
                double progress = s.offset() + t * s.length();
                if (metal) {
                    plan.put(i, y + 1, (int) Math.round(progress) % 4 == 0 ? Blocks.IRON_BARS.defaultBlockState() : metalRail);
                } else {
                    int road = y;
                    if (startHeight != endHeight) {
                        // The DTM sometimes follows the top of a retaining wall; build up from the adjacent carriageway.
                        for (int dz = -5; dz <= 5; dz++) {
                            for (int dx = -5; dx <= 5; dx++) {
                                if (!plan.contains(x+dx, z+dz) || dx*dx + dz*dz > 25) continue;
                                int deck = plan.roadDeck[plan.index(x+dx, z+dz)];
                                if (deck != Integer.MIN_VALUE) road = Math.min(road, deck);
                            }
                        }
                    }
                    int height = (int) Math.round(lerp(progress / length, startHeight, endHeight) * plan.reliefScale);
                    plan.fill(i, road + 1, Math.max(y + 1, road + height), Blocks.SMOOTH_STONE);
                }
            }
        }
    }

    private static void gantry(GenerationPlan plan, Feature f) {
        Point left = f.line().getFirst(), right = f.line().getLast();
        double length = left.distance(right);
        if (length < 4 || length > 80) return;
        // A gantry is indivisible: avoid hanging signs or unsupported beams at the map edge.
        for (Point foot : List.of(left, right)) {
            if (!plan.contains((int) Math.round(foot.x()), (int) Math.round(foot.z()))) return;
        }
        int steps = (int) Math.ceil(length * 2);
        int carriageway = Integer.MIN_VALUE;
        for (int j = 0; j <= steps; j++) {
            double t = j / (double) steps;
            int x = (int) Math.round(lerp(t, left.x(), right.x()));
            int z = (int) Math.round(lerp(t, left.z(), right.z()));
            carriageway = Math.max(carriageway, plan.roadDeck[plan.index(x, z)]);
        }
        if (carriageway == Integer.MIN_VALUE) return;
        int beam = carriageway + f.numeric("height", 6, 5, 12);
        if (beam + 2 > plan.ceiling) return;
        for (Point foot : List.of(left, right)) {
            int i = plan.index((int) Math.round(foot.x()), (int) Math.round(foot.z()));
            if (plan.water[i] != Integer.MIN_VALUE || plan.ground[i] >= beam) return;
        }
        for (Point foot : List.of(left, right)) {
            int i = plan.index((int) Math.round(foot.x()), (int) Math.round(foot.z()));
            plan.fill(i, plan.ground[i] + 1, beam, Blocks.IRON_BLOCK);
        }
        for (int j = 0; j <= steps; j++) {
            double t = j / (double) steps;
            int x = (int) Math.round(lerp(t, left.x(), right.x()));
            int z = (int) Math.round(lerp(t, left.z(), right.z()));
            int i = plan.index(x, z);
            plan.put(i, beam, Blocks.SMOOTH_STONE_SLAB);
            if (f.tag("panel:left").isEmpty()) continue;
            boolean first = t > .15 && t < .52, second = t > .57 && t < .92;
            if (first || second) {
                plan.put(i, beam + 1, Blocks.WHITE_CONCRETE);
                plan.put(i, beam + 2, first ? Blocks.GREEN_CONCRETE : Blocks.WHITE_CONCRETE);
            }
        }
        if (!f.tag("panel:left").isEmpty()) {
            Direction facing = Direction.fromYRot(f.numeric("panel:facing_yaw", 0, -180, 180));
            label(plan, left, right, .34, beam + 1, facing, f.tag("panel:left"));
            label(plan, left, right, .74, beam + 1, facing, f.tag("panel:right"));
        }
    }

    private static void label(GenerationPlan plan, Point a, Point b, double t, int y, Direction facing, String label) {
        int x = (int) Math.round(lerp(t, a.x(), b.x())) + facing.getStepX();
        int z = (int) Math.round(lerp(t, a.z(), b.z())) + facing.getStepZ();
        if (label.isEmpty() || !plan.contains(x, z)) return;
        plan.put(plan.index(x, z), y, Blocks.BIRCH_WALL_SIGN.defaultBlockState().setValue(WallSignBlock.FACING, facing));
        plan.roadLabels.add(new Label(new BlockPos(x, y, z), List.of(label.split("[|]"))));
    }

    private RoadFurniture() {}
}
