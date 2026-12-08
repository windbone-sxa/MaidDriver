package winefox.maiddriver.drive;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.WeakHashMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/** 脱困专用的增量三维 A*。图以当前位置为原点，边只在完整扫掠通过时成立。 */
final class LocalFlightPath {
    static final int EDGES_PER_TICK = 8;
    static final int MAX_EDGES = 240;
    private static final int SERVER_EDGES_PER_TICK = 32;
    // LivingTick 在服务端主线程执行；弱键避免集成服务器退出后保留旧世界。
    private static final Map<MinecraftServer, TickBudget> SERVER_BUDGETS = new WeakHashMap<>();

    private static final class TickBudget {
        private int tick = -1;
        private int used;
    }

    static int availableBudget(ServerLevel level) {
        MinecraftServer server = level.getServer();
        TickBudget budget = SERVER_BUDGETS.computeIfAbsent(server, ignored -> new TickBudget());
        int tick = server.getTickCount();
        if (budget.tick != tick) {
            budget.tick = tick;
            budget.used = 0;
        }
        return Math.min(EDGES_PER_TICK, SERVER_EDGES_PER_TICK - budget.used);
    }

    static void spendBudget(ServerLevel level, int edges) {
        SERVER_BUDGETS.get(level.getServer()).used += edges;
    }
    private static final int RADIUS = 7;
    private static final int VERTICAL_RADIUS = 4;
    private static final double TARGET_DISTANCE = 5.0;
    private static final double GOAL_RADIUS = 1.05;
    private static final double MIN_PROGRESS = 1.5;
    private static final Cell[] STEPS = {new Cell(1, 0, 0), new Cell(-1, 0, 0), new Cell(0, 0, 1),
            new Cell(0, 0, -1), new Cell(0, -1, 0), new Cell(0, 1, 0)};

    private record Cell(int x, int y, int z) {
        Vec3 offset() { return new Vec3(x, y, z); }
        Cell add(Cell d) { return new Cell(x + d.x, y + d.y, z + d.z); }
    }

    private record Node(Cell cell, Node parent, double cost, double estimate, int order) {}

    private final Vec3 origin;
    private final Vec3 target;
    private final boolean noClimb;
    private final PriorityQueue<Node> open = new PriorityQueue<>(Comparator
            .comparingDouble((Node n) -> n.cost + n.estimate)
            .thenComparingDouble(Node::estimate).thenComparingInt(Node::order));
    private final Map<Cell, Node> bestCosts = new HashMap<>();
    private Node active;
    private Node best;
    private int direction;
    private int edges;
    private int order;
    private List<Vec3> result;

    LocalFlightPath(Vec3 origin, Vec3 destination, boolean noClimb) {
        this.origin = origin;
        this.noClimb = noClimb;
        Vec3 delta = destination.subtract(origin);
        if (noClimb && delta.y > 0) delta = new Vec3(delta.x, 0, delta.z);
        this.target = delta.lengthSqr() > TARGET_DISTANCE * TARGET_DISTANCE
                ? delta.normalize().scale(TARGET_DISTANCE) : delta;
        Cell start = new Cell(0, 0, 0);
        Node node = new Node(start, null, 0, estimate(start), order++);
        best = node;
        open.add(node);
        bestCosts.put(start, node);
    }

    Vec3 origin() { return origin; }
    boolean finished() { return result != null; }
    List<Vec3> result() { return result == null ? List.of() : result; }

    /** 只把本次世界读取交给调用方；规划跨 tick 时不持有旧碰撞快照。 */
    int advance(FlightSteering.Probe probe, int budget) {
        int used = 0;
        int iterations = 0;
        if (target.lengthSqr() < MIN_PROGRESS * MIN_PROGRESS) result = List.of();
        while (!finished() && used < budget && edges < MAX_EDGES && iterations++ < budget * 4) {
            if (active == null) {
                Node node = open.poll();
                if (node == null) {
                    finishPartial();
                    break;
                }
                if (bestCosts.get(node.cell) != node) continue;
                if (node.parent != null && node.estimate <= GOAL_RADIUS
                        && target.length() - node.estimate >= MIN_PROGRESS) {
                    finish(node);
                    break;
                }
                active = node;
                direction = 0;
            }
            Cell offset = STEPS[direction++];
            Node from = active;
            if (direction == STEPS.length) active = null;
            Cell next = from.cell.add(offset);
            if (Math.abs(next.x) > RADIUS || Math.abs(next.z) > RADIUS || Math.abs(next.y) > VERTICAL_RADIUS
                    || (noClimb && offset.y > 0)) continue;
            // 向上略贵，优先绕开凹凸顶板；用欧氏距离估价，保持不高估剩余代价。
            double cost = from.cost + (offset.y > 0 ? 1.25 : offset.y < 0 ? 1.10 : 1.0);
            Node existing = bestCosts.get(next);
            if (existing != null && existing.cost <= cost) continue;
            used++;
            edges++;
            if (probe.test(from.cell.offset(), offset.offset()) != FlightCollision.Result.CLEAR) continue;
            Node node = new Node(next, from, cost, estimate(next), order++);
            if (node.estimate < best.estimate) best = node;
            bestCosts.put(next, node);
            open.add(node);
        }
        if (!finished() && edges >= MAX_EDGES) finishPartial();
        return used;
    }

    private double estimate(Cell cell) { return cell.offset().distanceTo(target); }

    private void finishPartial() {
        if (target.length() - best.estimate < MIN_PROGRESS) result = List.of();
        else finish(best);
    }

    private void finish(Node node) {
        ArrayDeque<Vec3> waypoints = new ArrayDeque<>();
        for (Node current = node; current.parent != null; current = current.parent) {
            waypoints.addFirst(origin.add(current.cell.offset()));
        }
        result = new ArrayList<>(waypoints);
    }
}
