package ign.minecraft.fabric;

import static ign.minecraft.fabric.Geography.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.WallSignBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.properties.SlabType;

/** Ground-floor passenger halls. Room outlines, public entrances and platform exits come from OSM indoor mapping. */
final class StationBuildings {
    private static final Set<String> PRIVATE = Set.of("no", "private", "employees", "staff", "emergency");
    private static final byte HALL = 1, ROOM = 2, ENCLOSED = 3;
    private static final long ANGERS_BUILDING = 126922630L;

    private record Axis(Point start, double dx, double dz, double length) {
        double along(double x, double z) {
            return (x - start.x()) * dx + (z - start.z()) * dz;
        }
        double across(double x, double z) {
            return (z - start.z()) * dx - (x - start.x()) * dz;
        }
        Point point(double along, double across) {
            return new Point(start.x() + dx * along - dz * across, start.z() + dz * along + dx * across);
        }
    }

    private final GenerationPlan plan;
    private final Building building;
    private final BuildingFootprint footprint;
    private final List<Feature> details;
    private final byte[] usage;
    private final int[] room;
    private final List<Feature> doors;
    private final int floor;
    private final Axis facade;
    private final List<Feature> platforms;
    private final Point clock;

    static boolean isStation(Feature f) {
        return !f.tag("location").equals("underground") && f.numeric("level", 0, -20, 20) >= 0
            && (f.tag("building").equals("train_station")
                || f.tagged("building") && f.tag("railway").equals("station"));
    }

    static void render(GenerationPlan plan, Transport transport, List<Building> buildings) {
        for (Building b : buildings) {
            if (!isStation(b.feature())) continue;
            var footprint = new BuildingFootprint(b, plan, transport, true);
            if (footprint.cells.isEmpty()) continue;
            var d = details(b, transport.features(), plan.radius);
            if (d.stream().noneMatch(f -> entrance(f) || f.tag("indoor").equals("area"))) continue;
            var station = new StationBuildings(plan, b, footprint, d, transport.features());
            station.render();
            StationPassages.render(plan, b, transport.features(), station.floor);
        }
    }

    private static List<Feature> details(Building building, List<Feature> features, int radius) {
        var outline = building.feature().line();
        var box = Raster.bounds(outline, radius + 3);
        List<Feature> result = new ArrayList<>();
        for (Feature f : features) {
            if (f.line().isEmpty()) continue;
            boolean stationMezzanine = f.tag("level").equals("2") && (f.tag("indoor").equals("area") || entrance(f));
            if (!floorZero(f) && !stationMezzanine) continue;
            boolean splitLevelStairs = f.tag("highway").equals("steps") && f.tag("level").contains(";");
            if (!(f.tagged("indoor") || f.tagged("entrance") || f.tagged("door") || splitLevelStairs
                    || f.tag("railway").equals("train_station_entrance")
                    || Set.of("clock", "piano").contains(f.tag("amenity"))))
                continue;
            for (Point p : f.line()) {
                if (p.x() < box.minX() - 2 || p.x() > box.maxX() + 2 || p.z() < box.minZ() - 2
                    || p.z() > box.maxZ() + 2)
                    continue;
                if (Raster.inside(outline, p.x(), p.z()) || distanceToRing(outline, p) <= 1.6) {
                    result.add(f);
                    break;
                }
            }
        }
        return result;
    }

    private static boolean floorZero(Feature f) {
        if (f.tag("location").equals("underground")) return false;
        String level = f.tag("level");
        return level.isEmpty() || Arrays.stream(level.split(";")).anyMatch(s -> s.trim().equals("0"));
    }

    private static boolean entrance(Feature f) {
        return f.line().size() == 1 && (f.tagged("entrance") || f.tag("railway").equals("train_station_entrance"))
            && !PRIVATE.contains(f.tag("access")) && !PRIVATE.contains(f.tag("entrance"));
    }

    private StationBuildings(GenerationPlan plan, Building building, BuildingFootprint footprint, List<Feature> details,
        List<Feature> features) {
        this.plan = plan;
        this.building = building;
        this.footprint = footprint;
        this.details = details;
        this.usage = new byte[footprint.capacity()];
        this.room = new int[footprint.capacity()];
        this.platforms = features.stream()
                             .filter(TransportSurfaces::isPlatform)
                             .filter(f -> !f.tag("ref").isEmpty() && !f.tag("bus").equals("yes"))
                             .toList();
        this.doors = details.stream()
                         .filter(f
                             -> floorZero(f) && f.line().size() == 1
                                 && (entrance(f) || f.tagged("door") || f.tag("indoor").equals("door"))
                                 && !PRIVATE.contains(f.tag("access")))
                         .toList();
        var levels = doors.stream()
                         .filter(StationBuildings::entrance)
                         .map(f -> f.line().getFirst())
                         .filter(p -> distanceToRing(building.feature().line(), p) <= 1.6)
                         .mapToInt(p -> plan.groundAt(p.x(), p.z()))
                         .sorted()
                         .toArray();
        this.floor = levels.length > 0 ? levels[levels.length / 2]
                                       : footprint.cells.stream()
                                             .mapToInt(c -> plan.surveyGround(c.index()))
                                             .sorted()
                                             .skip(footprint.cells.size() / 2)
                                             .findFirst()
                                             .orElse(plan.anchorY);
        this.facade = mainFacade();
        this.clock = details.stream()
                         .filter(f -> f.tag("amenity").equals("clock") && f.tag("support").equals("wall"))
                         .map(f -> f.line().getFirst())
                         .findFirst()
                         .orElse(null);
    }

    private Axis mainFacade() {
        // The observed glazed frontage of Saint-Laud runs between the west and east ground-floor entrance bays.
        // Georeferenced anchors: OSM 12433966973/10820003900. Facade photographed by Fab5669
        // (Commons File:Angers_-_gare_02.jpg) and Suzelfe (File:Angers-Place_de_la_Gare.JPG).
        // The April 2026 mw014 Panoramax sequence corroborates the triangular east wall against the stairs.
        if (building.feature().id() != ANGERS_BUILDING) return null;
        Point west = null, east = null;
        for (Feature f : doors) {
            if (f.id() == 12433966973L) west = f.line().getFirst();
            if (f.id() == 10820003900L) east = f.line().getFirst();
        }
        if (west == null || east == null) return null;
        double length = west.distance(east);
        if (length < 20) return null;
        return new Axis(west, (east.x() - west.x()) / length, (east.z() - west.z()) / length, length);
    }

    private void render() {
        int id = 0;
        for (Feature f : details) {
            if (!floorZero(f) || f.line().size() < 4 || !f.line().getFirst().equals(f.line().getLast())) continue;
            String type = f.tag("indoor");
            byte kind = switch (type) {
                case "area", "corridor" -> HALL;
                case "room" -> PRIVATE.contains(f.tag("access")) ? ENCLOSED : ROOM;
                default -> 0;
            };
            if (kind == 0) continue;
            assign(f, kind, ++id);
        }
        var measured = MeasuredRoof.sample(plan, footprint, floor);
        for (var c : footprint.cells) {
            int local = footprint.localIndex(c.x(), c.z());
            int kind = usage[local];
            boolean front = frontage(c);
            if (kind == 0 && !front) continue;
            if (containsTrack(c.index())) continue;
            int roof = highest(c.index());
            if (measured != null) roof = measured.at(c.x(), c.z(), roof);
            if (roof < floor + 4) roof = Math.min(plan.ceiling, floor + (front ? 12 : 5));
            if (roof < floor + 3) continue;
            plan.put(c.index(), floor, Blocks.POLISHED_DIORITE);
            if (front) {
                renderFront(c, roof);
            } else if (c.wall()) {
                // A public outline alone does not determine the wall material. Preserve the observed or regional shell.
                continue;
            } else if (kind == HALL) {
                plan.fill(c.index(), floor + 1, roof - 2, Blocks.AIR);
                plan.put(c.index(), roof - 1, ceiling(c));
                if (facade != null && Math.abs(facade.across(c.x(), c.z()) - 8.8) < 0.48
                    && Math.floorMod((int) Math.round(facade.along(c.x(), c.z())), 13) == 0) {
                    plan.fill(c.index(), floor + 1, roof - 2, Blocks.SMOOTH_QUARTZ);
                }
                if (empty(c.index(), roof)) plan.put(c.index(), roof, Blocks.SMOOTH_STONE);
            } else {
                int top = Math.min(roof - 1, floor + 4);
                boolean partition = differentRoom(c, room[local]);
                if (partition) {
                    plan.fill(c.index(), floor + 1, top - 1,
                        kind == ENCLOSED ? Blocks.SMOOTH_QUARTZ : Blocks.LIGHT_GRAY_STAINED_GLASS);
                    plan.put(c.index(), top, Blocks.SMOOTH_QUARTZ);
                    // The station's shop fronts have a glazed upper gallery along the south side of the atrium.
                    if (facade != null && kind == ROOM && roof >= floor + 10) {
                        plan.fill(c.index(), top + 1, Math.min(top + 3, roof - 2), Blocks.LIGHT_GRAY_STAINED_GLASS);
                        plan.put(c.index(), top + 4, Blocks.SMOOTH_QUARTZ);
                    }
                } else {
                    plan.fill(c.index(), floor + 1, top - 1, Blocks.AIR);
                    plan.put(c.index(), top, Blocks.SMOOTH_QUARTZ);
                }
            }
        }
        upperLanding();
        furniture();
        for (Feature door : doors) open(door);
        if (facade != null) {
            clearFalseFacadeLeaves();
            forecourt();
            for (Feature gate : doors) {
                if (gate.id() == 10820003897L) {
                    Point p = gate.line().getFirst();
                    sign((int) Math.round(p.x()), floor + 4, (int) Math.round(p.z()) - 1, Direction.NORTH,
                        List.of("GARE", "D’ANGERS", "SAINT-LAUD"));
                }
            }
        }
    }

    private void assign(Feature f, byte kind, int id) {
        var box = Raster.bounds(f.line(), plan.radius);
        for (int z = box.minZ(); z <= box.maxZ(); z++) {
            for (int x = box.minX(); x <= box.maxX(); x++) {
                if (!footprint.contains(x, z) || !TransportSurfaces.inside(f, x, z)) continue;
                int index = footprint.localIndex(x, z);
                if (kind >= usage[index]) {
                    usage[index] = kind;
                    room[index] = id;
                }
            }
        }
    }

    private boolean frontage(BuildingFootprint.Cell c) {
        if (facade == null || !c.wall()) return false;
        double along = facade.along(c.x(), c.z());
        return along >= -1.5 && along <= facade.length() + 28 && Math.abs(facade.across(c.x(), c.z())) < 2;
    }

    private void renderFront(BuildingFootprint.Cell c, int roof) {
        double along = facade.along(c.x(), c.z());
        // Panel centres from photographs relative to the west door, within about three metres.
        boolean rectangular = Math.abs(along - 4.8) < 3.3 || Math.abs(along - 37) < 3.3 || Math.abs(along - 70.2) < 3.3;
        double eastRamp = Math.clamp((along - 81) / 18, 0, 1);
        boolean clockColumn = clock != null && Math.abs(along - facade.along(clock.x(), clock.z())) <= 2.6;
        int bay = Math.floorMod((int) Math.round(along), 6);
        for (int y = floor + 1; y < roof; y++) {
            int h = y - floor;
            Block block;
            boolean panel = rectangular || eastRamp > 0 && h < 2 + eastRamp * (roof - floor - 4);
            if (panel && y < roof - 2) {
                block = h >= 4 && h % 3 == 1 && bay % 3 != 0 ? Blocks.POLISHED_ANDESITE : Blocks.SMOOTH_QUARTZ;
            } else if (bay == 0 || y == roof - 1) {
                block = Blocks.SMOOTH_QUARTZ;
            } else if (h % 5 == 0) {
                block = Blocks.LIGHT_GRAY_STAINED_GLASS;
            } else {
                block = Blocks.LIGHT_BLUE_STAINED_GLASS;
            }
            if (clockColumn) {
                int u = (int) Math.round(along - facade.along(clock.x(), clock.z()));
                int v = y - (roof - 4);
                // Open-face clock documented on the north glazing; hands are illustrative.
                if (Math.abs(u) + Math.abs(v) == 2 && (u == 0 || v == 0) || v == 0 && u == 0
                    || v == 1 && Math.abs(u) == 1) {
                    block = Blocks.WHITE_CONCRETE;
                }
            }
            plan.put(c.index(), y, block);
        }
        if (empty(c.index(), roof)) plan.put(c.index(), roof, Blocks.SMOOTH_STONE);
    }

    private Block ceiling(BuildingFootprint.Cell c) {
        if (facade == null) return Blocks.SMOOTH_STONE;
        int along = (int) Math.round(facade.along(c.x(), c.z()));
        int across = (int) Math.round(facade.across(c.x(), c.z()));
        if (Math.floorMod(along, 7) == 0) return Blocks.SMOOTH_QUARTZ;
        return Math.floorMod(along, 7) == 3 && Math.floorMod(across, 6) == 1 ? Blocks.SEA_LANTERN
                                                                             : Blocks.WHITE_CONCRETE;
    }

    private void clearFalseFacadeLeaves() {
        // At Saint-Laud individual LiDAR returns on the plane of the curtain wall can be classified
        // as trees. The open forecourt and bare windows are visible from the street. Preserve crowns
        // connected to vegetation further out on the square.
        var strip = List.of(facade.point(-1, -4.5), facade.point(facade.length() + 28, -4.5),
            facade.point(facade.length() + 28, 1.4), facade.point(-1, 1.4));
        var b = Raster.bounds(strip, plan.radius);
        for (int z = b.minZ(); z <= b.maxZ(); z++) {
            for (int x = b.minX(); x <= b.maxX(); x++) {
                if (!Raster.inside(strip, x, z)) continue;
                int index = plan.index(x, z);
                for (int y = floor + 1; y <= Math.min(floor + 15, plan.ceiling); y++) {
                    if (!leafAt(x, y, z)) continue;
                    boolean joined = false;
                    Point outward = facade.point(facade.along(x, z), -6);
                    int nx = (int) Math.round(outward.x()), nz = (int) Math.round(outward.z());
                    for (int dx = -1; dx <= 1; dx++) {
                        if (leafAt(nx + dx, y, nz) || leafAt(nx + dx, y + 1, nz)) joined = true;
                    }
                    if (!joined) plan.put(index, y, Blocks.AIR);
                }
            }
        }
    }

    private boolean leafAt(int x, int y, int z) {
        if (!plan.contains(x, z)) return false;
        int row = y - plan.bottom;
        short[] col = plan.columns[plan.index(x, z)];
        return row >= 0 && row < col.length && plan.state(col[row]).is(BlockTags.LEAVES);
    }

    private void forecourt() {
        // Small rectangle between the two rows of trees on Place Pierre-Sémard. Coordinates are
        // in the facade frame, surveyed on BD ORTHO (May 2025) and the April 2026 Panoramax sequence.
        // Limiting paving to its observed extent leaves taxi bays, roads and the fountain island intact.
        var rectangle = List.of(facade.point(14.93, -41.95), facade.point(28.63, -41.59), facade.point(28.16, -23.76),
            facade.point(14.46, -24.12));
        var bounds = Raster.bounds(rectangle, plan.radius);
        double[] strips = {17.82, 19.55, 21.03, 24.24, 25.73};
        for (int z = bounds.minZ(); z <= bounds.maxZ(); z++) {
            for (int x = bounds.minX(); x <= bounds.maxX(); x++) {
                if (!Raster.inside(rectangle, x, z)) continue;
                int index = plan.index(x, z);
                if (plan.water[index] != Integer.MIN_VALUE) continue;
                double along = facade.along(x, z);
                boolean stripe = false;
                for (double centre : strips) {
                    if (Math.abs(along - centre) < 0.48) stripe = true;
                }
                plan.put(index, plan.ground[index], stripe ? Blocks.POLISHED_DEEPSLATE : Blocks.SMOOTH_STONE);
            }
        }
    }

    private void furniture() {
        for (Feature f : details) {
            if (!f.tag("amenity").equals("piano") || f.line().size() != 1 || !floorZero(f)) continue;
            Point point = f.line().getFirst();
            int x = (int) Math.round(point.x()), z = (int) Math.round(point.z());
            // Use the mapped location of the public piano, keeping it off unclassified circulation areas.
            if (!hallAt(x, z) || !hallAt(x + 1, z) || !hallAt(x, z + 1)) continue;
            for (int dx = 0; dx <= 1; dx++) {
                int i = plan.index(x + dx, z);
                plan.put(i, floor + 1, Blocks.POLISHED_BLACKSTONE);
                plan.put(i, floor + 2, Blocks.POLISHED_BLACKSTONE_SLAB);
            }
            plan.put(plan.index(x, z + 1), floor + 1, Blocks.QUARTZ_SLAB);
        }
    }

    private boolean hallAt(int x, int z) {
        return footprint.contains(x, z) && usage[footprint.localIndex(x, z)] == HALL;
    }

    private void upperLanding() {
        var stairs = details.stream()
                         .filter(f
                             -> f.tag("highway").equals("steps") && floorZero(f)
                                 && Arrays.asList(f.tag("level").split(";")).contains("2") && f.line().size() >= 2)
                         .toList();
        if (stairs.isEmpty()) return;
        // A mapped rise may span two split levels. The step count gives the rise when no measured level height exists.
        int rise = Math.clamp((int) Math.round(stairs.getFirst().numeric("step_count", 42, 12, 72) * 0.17), 3, 10);
        int landingY = floor + rise;
        for (Feature area : details) {
            if (!area.tag("level").equals("2") || !area.tag("indoor").equals("area") || area.line().size() < 4)
                continue;
            var bounds = Raster.bounds(area.line(), plan.radius);
            for (int z = bounds.minZ(); z <= bounds.maxZ(); z++) {
                for (int x = bounds.minX(); x <= bounds.maxX(); x++) {
                    if (!footprint.contains(x, z) || !TransportSurfaces.inside(area, x, z)) continue;
                    int i = plan.index(x, z);
                    plan.put(i, landingY, Blocks.SMOOTH_QUARTZ);
                    plan.fill(i, landingY + 1, landingY + 3, Blocks.AIR);
                }
            }
        }
        for (Feature stairsWay : stairs) {
            double length = Raster.length(stairsWay.line());
            if (length < 2) continue;
            for (var seg : Raster.segments(stairsWay.line(), plan.radius + 2)) {
                var bounds = seg.bounds(plan.radius, 1.4);
                for (int z = bounds.minZ(); z <= bounds.maxZ(); z++) {
                    for (int x = bounds.minX(); x <= bounds.maxX(); x++) {
                        if (!footprint.contains(x, z)) continue;
                        double t = seg.projection(x, z);
                        if (seg.at(t).distance(new Point(x, z)) > 1.3) continue;
                        double progress = (seg.offset() + t * seg.length()) / length;
                        if (stairsWay.tag("incline").equals("down")) progress = 1 - progress;
                        int halfSteps = (int) Math.round(2 * rise * progress);
                        int y = floor + (halfSteps + 1) / 2;
                        int i = plan.index(x, z);
                        if (halfSteps % 2 == 0)
                            plan.put(i, y, Blocks.SMOOTH_STONE);
                        else
                            plan.put(i, y,
                                Blocks.SMOOTH_STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM));
                        plan.fill(i, y + 1, y + 3, Blocks.AIR);
                    }
                }
            }
        }
        for (Feature gate : details) {
            if (!gate.tag("level").equals("2") || !entrance(gate)) continue;
            Point p = gate.line().getFirst();
            int x = (int) Math.round(p.x()), z = (int) Math.round(p.z());
            for (int dz = -1; dz <= 1; dz++)
                for (int dx = -1; dx <= 1; dx++) {
                    if (!footprint.contains(x + dx, z + dz)) continue;
                    int i = plan.index(x + dx, z + dz);
                    plan.put(i, landingY, Blocks.SMOOTH_QUARTZ);
                    plan.fill(i, landingY + 1, landingY + 3, Blocks.AIR);
                }
        }
    }

    private void sign(int x, int y, int z, Direction direction, List<String> lines) {
        if (!plan.contains(x, z)) return;
        plan.put(
            plan.index(x, z), y, Blocks.BIRCH_WALL_SIGN.defaultBlockState().setValue(WallSignBlock.FACING, direction));
        plan.roadLabels.add(new RoadFurniture.Label(new BlockPos(x, y, z), lines));
    }

    private boolean differentRoom(BuildingFootprint.Cell c, int id) {
        for (Direction side : Direction.Plane.HORIZONTAL) {
            int x = c.x() + side.getStepX(), z = c.z() + side.getStepZ();
            if (footprint.contains(x, z) && room[footprint.localIndex(x, z)] != id) return true;
        }
        return false;
    }

    private void open(Feature door) {
        Point p = door.line().getFirst();
        boolean outside = entrance(door) && distanceToRing(building.feature().line(), p) <= 1.6;
        int px = (int) Math.round(p.x()), pz = (int) Math.round(p.z());
        int radius = outside ? 2 : 1;
        for (int z = pz - radius; z <= pz + radius; z++) {
            for (int x = px - radius; x <= px + radius; x++) {
                if (!plan.contains(x, z) || Math.hypot(x - p.x(), z - p.z()) > radius + 0.35) continue;
                if (!outside && !footprint.contains(x, z)) continue;
                int i = plan.index(x, z);
                if (plan.water[i] != Integer.MIN_VALUE || containsTrack(i)) continue;
                int y = footprint.contains(x, z) ? floor : plan.ground[i];
                if (Math.abs(y - floor) > 1) continue;
                plan.put(i, y, Blocks.POLISHED_DIORITE);
                plan.fill(i, y + 1, y + 3, Blocks.AIR);
            }
        }
        if (outside) {
            for (Feature platform : platforms) {
                if (platform.line().size() < 2 || distanceToRing(platform.line(), p) > 1.6) continue;
                // Face the public hall. The sign hangs above the mapped opening with full headroom below.
                for (Direction side : Direction.Plane.HORIZONTAL) {
                    int x = px + side.getStepX(), z = pz + side.getStepZ();
                    if (footprint.contains(x, z)) {
                        sign(x, floor + 4, z, side, List.of("Voie", platform.tag("ref")));
                        break;
                    }
                }
                break;
            }
        }
    }

    private int highest(int i) {
        short[] col = plan.columns[i];
        for (int row = col.length - 1; row >= 0; row--) {
            if (!plan.state(col[row]).isAir()) return plan.bottom + row;
        }
        return plan.bottom;
    }

    private boolean empty(int i, int y) {
        int row = y - plan.bottom;
        return row < 0 || row >= plan.columns[i].length || plan.state(plan.columns[i][row]).isAir();
    }

    private boolean containsTrack(int i) {
        short[] col = plan.columns[i];
        for (int y = Math.max(plan.bottom, floor - 2); y <= Math.min(floor + 4, plan.bottom + col.length - 1); y++) {
            if (plan.state(col[y - plan.bottom]).is(BlockTags.RAILS)) return true;
        }
        return false;
    }

    private static double distanceToRing(List<Point> ring, Point point) {
        double best = Double.POSITIVE_INFINITY;
        for (int i = 1; i < ring.size(); i++) {
            Point a = ring.get(i - 1), b = ring.get(i);
            double dx = b.x() - a.x(), dz = b.z() - a.z(), l = dx * dx + dz * dz;
            double t = l == 0 ? 0 : Math.clamp(((point.x() - a.x()) * dx + (point.z() - a.z()) * dz) / l, 0, 1);
            best = Math.min(best, Math.hypot(point.x() - a.x() - t * dx, point.z() - a.z() - t * dz));
        }
        return best;
    }
}
