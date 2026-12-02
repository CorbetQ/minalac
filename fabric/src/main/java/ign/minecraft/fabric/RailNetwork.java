package ign.minecraft.fabric;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import net.minecraft.world.level.block.state.properties.RailShape;

/** A Minecraft rail has exactly two exits; select them once for every shared voxel, including OSM way ends. */
final class RailNetwork {
    record Position(int x, int z, int level) {}

    static final class Node {
        final Node[] neighbours = new Node[4];
        final int[] pairs = new int[16];
        int exits, selected, priority = -1, target, height;
        RailShape shape;
        boolean powered, visited;

        private Node onward(Node previous) {
            for (int d = 0; d < 4; d++) {
                Node next = neighbours[d];
                if ((selected & 1 << d) != 0 && next != null && next != previous && (next.selected & 1 << opposite(d)) != 0
                        && next.neighbours[opposite(d)] == this) return next;
            }
            return null;
        }
    }

    private final Map<Position, Node> positions = new HashMap<>();

    Node at(Position p) { return positions.computeIfAbsent(p, ignored -> new Node()); }

    void joinEnd(Position p, Position other) {
        // Called before adding edges. A shared geographic endpoint can mark a change in stacking order.
        positions.put(p, at(other));
    }

    private static int direction(Position from, Position to) {
        if (to.x > from.x) return 1;
        if (to.x < from.x) return 3;
        return to.z > from.z ? 2 : 0;
    }

    private static int opposite(int d) { return (d + 2) % 4; }
    private static boolean straight(int exits) { return exits == 5 || exits == 10; }

    void add(Position p, Position previous, Position next, int target, int priority) {
        Node node = at(p);
        if (node.priority < priority) { node.target = target; node.priority = priority; }
        int turn = 0;
        for (Position neighbour : new Position[]{previous, next}) {
            if (neighbour == null) continue;
            int d = direction(p, neighbour);
            node.neighbours[d] = at(neighbour);
            node.exits |= 1 << d;
            turn |= 1 << d;
        }
        if (Integer.bitCount(turn) == 2) node.pairs[turn] = Math.max(node.pairs[turn], priority);
    }

    void solve() {
        var nodes = new LinkedHashSet<>(positions.values());
        for (Node node : nodes) {
            int best = -1;
            for (int pair = 1; pair < 16; pair++) {
                if (Integer.bitCount(pair) != 2 || (node.exits & pair) != pair) continue;
                int score = 4 * node.pairs[pair] + (straight(pair) ? 1 : 0);
                if (score > best) { node.selected = pair; best = score; }
            }
            if (best < 0) node.selected = (node.exits & 5) != 0 ? 5 : 10;
        }
        // Open ends first, then any closed rings. Follow only reciprocal connections through points.
        for (Node node : nodes) {
            Node first = node.onward(null);
            if (!node.visited && (first == null || node.onward(first) == null)) follow(node);
        }
        for (Node node : nodes) if (!node.visited) follow(node);
        for (Node node : nodes) node.shape = shape(node);
    }

    private void follow(Node start) {
        var trail = new ArrayList<Node>();
        Node previous = null, current = start;
        while (current != null && !current.visited) {
            current.visited = true;
            trail.add(current);
            Node next = current.onward(previous);
            previous = current;
            current = next;
        }
        if (trail.size() > 1 && current == start) {
            // Start the vertical pass on a high point so a level loop closure remains possible.
            int highest = 0;
            for (int i = 1; i < trail.size(); i++) if (trail.get(i).target > trail.get(highest).target) highest = i;
            java.util.Collections.rotate(trail, -highest);
        }
        int sinceBoost = 4;
        for (int i = 0; i < trail.size(); i++) {
            Node n = trail.get(i);
            n.height = n.target;
            if (i > 0) {
                Node last = trail.get(i - 1);
                int gradient = Integer.compare(n.target, last.height);
                // Only the lower end of an inclined rail must be straight. The upper end may turn.
                boolean valid = straight(gradient > 0 ? last.selected : n.selected);
                boolean valley = i > 1 && trail.get(i - 2).height > last.height && gradient > 0;
                n.height = valid && !valley ? last.height + gradient : last.height;
            }
        }
        for (int i = 0; i < trail.size(); i++) {
            Node n = trail.get(i);
            boolean curveAhead = i + 1 < trail.size() && !straight(trail.get(i + 1).selected);
            boolean uphill = i > 0 && trail.get(i - 1).height != n.height || i + 1 < trail.size() && trail.get(i + 1).height != n.height;
            n.powered = straight(n.selected) && Integer.bitCount(n.exits) <= 2 && (sinceBoost >= 4 || uphill || curveAhead);
            sinceBoost = n.powered ? 0 : sinceBoost + 1;
        }
    }

    private static RailShape shape(Node node) {
        if (straight(node.selected)) {
            for (int d = 0; d < 4; d++) {
                Node next = node.neighbours[d];
                if ((node.selected & 1 << d) != 0 && next != null && (next.selected & 1 << opposite(d)) != 0
                        && next.height == node.height + 1) {
                    return switch (d) {
                        case 0 -> RailShape.ASCENDING_NORTH;
                        case 1 -> RailShape.ASCENDING_EAST;
                        case 2 -> RailShape.ASCENDING_SOUTH;
                        default -> RailShape.ASCENDING_WEST;
                    };
                }
            }
        }
        return switch (node.selected) {
            case 3 -> RailShape.NORTH_EAST;
            case 6 -> RailShape.SOUTH_EAST;
            case 12 -> RailShape.SOUTH_WEST;
            case 9 -> RailShape.NORTH_WEST;
            case 5 -> RailShape.NORTH_SOUTH;
            default -> RailShape.EAST_WEST;
        };
    }
}
