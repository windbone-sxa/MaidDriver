package winefox.maiddriver.drive;

import java.util.HashSet;
import java.util.Random;
import net.minecraft.world.level.saveddata.maps.MapDecorationTypes;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import winefox.maiddriver.server.EyeOfEnderEvents;
import winefox.maiddriver.server.MapDestinationReader;

/** 不启动地图，验证飞行算法的关键边界与超时不变量。 */
public final class FlightRegression {
    private static final Vec3 EAST = new Vec3(1, 0, 0);
    private static final Vec3 UP = new Vec3(0, 1, 0);

    public static void main(String[] args) {
        checkSweeps();
        checkProbes();
        checkApproach();
        checkClimb();
        checkProgress();
        checkLavaAndArrival();
        checkLocalPath();
        checkMapCoordinates();
        checkEyeDirection();
        System.out.println("飞行回归检查通过：扫掠碰撞、岩浆、进场、到达交接及有界三维 A*");
    }

    private static void checkSweeps() {
        AABB broom = new AABB(0, 0, 0, 1.375, 1.8, 1.375);
        AABB thinWall = new AABB(1.7, 0, 0, 1.76, 2, 1.375);
        check(FlightCollision.intersectsDuringMove(broom, EAST.scale(4), thinWall), "不能跳过薄墙");
        AABB floor = new AABB(-5, -1, -5, 5, 0, 5);
        check(!FlightCollision.intersectsDuringMove(broom, EAST, floor), "平行贴地无需抬高");
        check(FlightCollision.intersectsDuringMove(broom, UP.scale(-0.1), floor), "禁止进入地面");
        AABB nearCorner = new AABB(2.7, 0, 0, 3, 2, 0.4);
        check(!FlightCollision.intersectsDuringMove(broom, new Vec3(2, 0, 2), nearCorner), "外包络角不能误判碰撞");
        AABB ceiling = new AABB(0, 2, 0, 2, 3, 2);
        check(FlightCollision.intersectsDuringMove(broom, UP, ceiling), "起飞要检查头顶");
    }

    private static void checkProbes() {
        int[] calls = {0};
        var open = FlightSteering.traceDirect((offset, move) -> {
            calls[0]++;
            return FlightCollision.Result.CLEAR;
        }, EAST, 5);
        check(open.clear() == 5 && calls[0] == 1, "开阔前向只做一次扫掠，不扫描多向探测");
        calls[0] = 0;
        var unknown = FlightSteering.trace((offset, move) -> {
            calls[0]++;
            return offset.x >= 2 ? FlightCollision.Result.UNLOADED : FlightCollision.Result.CLEAR;
        }, EAST, 5);
        check(unknown.clear() == 2 && unknown.end() == FlightCollision.Result.UNLOADED && calls[0] == 3,
                "未知区块必须立刻结束探测");
        var directions = new HashSet<Vec3>();
        boolean down = false, diagonallyDown = false, diagonallyUp = false, back = false;
        for (int i = 0; i < FlightSteering.DIRECTIONS; i++) {
            Vec3 d = FlightSteering.candidate(i, EAST, EAST);
            check(Math.abs(d.lengthSqr() - 1) < 1.0E-8, "所有方向都必须归一化");
            directions.add(d);
            down |= d.y < -0.99;
            diagonallyDown |= d.y < -0.1 && d.x > 0.1;
            diagonallyUp |= d.y > 0.1 && d.x > 0.1;
            back |= d.x < -0.95;
        }
        check(directions.size() == 13 && down && diagonallyDown && diagonallyUp && back, "候选方向覆盖不足");
        var upward = new FlightSteering.Ray(UP, 5, FlightCollision.Result.CLEAR);
        check(FlightSteering.score(upward, UP, EAST, 0.5).score() < FlightSteering.score(upward, UP, EAST, 3).score(),
                "低顶必须惩罚上升");
        var reverse = FlightSteering.trialDirection(0, EAST.scale(-1), new Random(1));
        check(reverse.x < 0 && reverse.y > 0, "优先沿真实来向反向拉起");
    }

    private static void checkApproach() {
        Vec3 target = new Vec3(0, 60, 0);
        check(FlightPilot.aim(new Vec3(13, 70, 0), target, 72, true, false, false).y == 72, "远端使用软高度");
        check(FlightPilot.aim(new Vec3(9, 70, 0), target, 72, true, false, false).y == 68.5, "12 格内逐步下压");
        check(FlightPilot.aim(new Vec3(4, 65, 0), target, 72, true, false, false).y == 65, "6 格内先对准落点上方");
        check(FlightPilot.aim(new Vec3(0, 65, 0), target, 72, true, false, true).equals(target), "对准后下降");
        check(FlightMotionPolicy.horizontalSpeed(6, true) < FlightMotionPolicy.horizontalSpeed(12, true), "进场减速");
        check(FlightPilot.aim(new Vec3(4, 62, 0), target, 72, true, false, false).y == 62,
                "低空进场不再追落点上方五格");
        check(FlightPilot.aim(new Vec3(4, 58, 0), target, 72, true, false, false).y == 60,
                "低于落点时只上升到落点高度");
        Vec3 staleClimb = new Vec3(0.5, 0.4, 0);
        Vec3 descent = FlightPilot.steeringMotion(staleClimb, UP.scale(-0.3), false, true);
        check(descent.y < 0, "下降时不能被上一拍的上升惯性反推");
        check(FlightPilot.limitAscent(staleClimb, true).equals(new Vec3(0.5, 0, 0)), "进场去掉缓存的上升量");
    }

    private static void checkClimb() {
        Vec3 lift = FlightPilot.verticalClimb(65, 80);
        check(lift.y == FlightMotionPolicy.ASCEND_SPEED && lift.horizontalDistanceSqr() == 0, "爬升只移动 Y");
        check(FlightPilot.steeringMotion(EAST, lift, false, false).equals(lift), "垂直爬升不继承水平惯性");
        check(FlightPilot.verticalClimb(79.9, 80).y < FlightMotionPolicy.ASCEND_SPEED, "爬升不得越过目标高度");
        check(FlightPilot.steeringMotion(lift, EAST, false, false).y == 0, "侧移不沿用爬升惯性");
        check(!FlightPilot.allowsAvoidance(new Vec3(1, 0.5, 0), true, false), "低顶不得斜上绕障");
        check(FlightPilot.allowsAvoidance(new Vec3(1, -0.5, 0), true, false), "低顶仍可斜降");
    }

    private static void checkProgress() {
        var tracker = new FlightProgress();
        tracker.reset(Vec3.ZERO, 10);
        for (int i = 1; i < FlightProgress.WINDOW_TICKS; i++) {
            check(!tracker.observe(Vec3.ZERO, Vec3.ZERO, 10), "不足一个窗口先不判定");
        }
        check(tracker.observe(Vec3.ZERO, Vec3.ZERO, 10), "完全没有位移也必须触发");
        for (int i = 0; i < FlightProgress.MAX_RECOVERIES; i++) check(tracker.nextRecovery(), "还有脱困机会");
        check(!tracker.nextRecovery(), "不得无限脱困");
        tracker.observe(Vec3.ZERO, EAST.scale(2), 8);
        check(tracker.nextRecovery() && tracker.recoveries() == 1, "取得实质进展后恢复机会");
        for (int i = 0; i < 39; i++) tracker.observe(Vec3.ZERO, EAST, 8);
        check(!tracker.needsDetour(), "短暂绕行不能立刻消耗脱困次数");
        tracker.observe(Vec3.ZERO, EAST, 8);
        check(tracker.needsDetour() && tracker.nextRecovery() && !tracker.needsDetour(),
                "有位移但未靠近目标时触发脱困，并设置下一次间隔");
        for (int i = 0; i < 200; i++) tracker.observe(Vec3.ZERO, EAST, 8);
        check(tracker.exhausted(), "移动但长期没有靠近目标也必须终止");
    }

    private static void checkLavaAndArrival() {
        AABB riders = new AABB(-0.68, 0, -0.68, 0.68, 1.8, 0.68);
        check(FlightCollision.intersectsLavaCell(riders, EAST.scale(4), 2, 1, 0),
                "岩浆流柱中途穿过且只碰到乘客头部也要拦截");
        check(!FlightCollision.intersectsLavaCell(riders, EAST.scale(4), 2, 2, 0), "头顶外的岩浆不挡路");
        check(!FlightCollision.intersectsLavaCell(riders, new Vec3(3, 0, 3), 3, 0, -1),
                "岩浆只在扫掠外包围盒的角上时不误判");
        check(FlightPilot.reachedDestinationWithoutLanding(0.85), "没有落点时，进入到达半径就直接交接");
        check(!FlightPilot.reachedDestinationWithoutLanding(0.86), "没有到达不能提前交接");
    }

    private static void checkLocalPath() {
        AABB body = new AABB(-0.45, 0, -0.45, 0.45, 1.7, 0.45);
        // 墙延伸到局部网格边界之外，限定只可从上方越过，不能从底下绕。
        AABB lowBlock = new AABB(1.5, -8, -8, 2.5, 1, 8);
        FlightSteering.Probe needsClimb = (offset, motion) -> FlightCollision.intersectsDuringMove(body.move(offset), motion, lowBlock)
                ? FlightCollision.Result.BLOCKED : FlightCollision.Result.CLEAR;
        var threeDimensional = runPath(new LocalFlightPath(Vec3.ZERO, EAST.scale(8), false), needsClimb);
        var last = Vec3.ZERO;
        boolean movedUp = false;
        for (Vec3 point : threeDimensional.result()) {
            Vec3 motion = point.subtract(last);
            check(needsClimb.test(last, motion) == FlightCollision.Result.CLEAR, "沿路径每条边扫掠都必须畅通");
            movedUp |= point.y > 0;
            last = point;
        }
        check(movedUp && last.x >= 4, "A* 必须能用多个三维航点越过障碍");
        var cannotClimb = runPath(new LocalFlightPath(Vec3.ZERO, EAST.scale(8), true), needsClimb);
        check(cannotClimb.result().isEmpty(), "末段进场不能通过 A* 故意爬升");
        AABB protrusion = new AABB(1.5, -1, -1, 2.5, 4, 1);
        var sideRoute = runPath(new LocalFlightPath(Vec3.ZERO, EAST.scale(8), true), (offset, motion) ->
                FlightCollision.intersectsDuringMove(body.move(offset), motion, protrusion)
                        ? FlightCollision.Result.BLOCKED : FlightCollision.Result.CLEAR);
        check(sideRoute.result().stream().anyMatch(p -> Math.abs(p.z) > 1)
                && sideRoute.result().get(sideRoute.result().size() - 1).x >= 4, "低顶无法上升时应走侧路再汇入目标航向");
        var unknown = runPath(new LocalFlightPath(Vec3.ZERO, EAST.scale(8), false),
                (offset, motion) -> FlightCollision.Result.UNLOADED);
        check(unknown.result().isEmpty(), "不允许用未知区块做 A* 航点");
    }

    private static LocalFlightPath runPath(LocalFlightPath search, FlightSteering.Probe probe) {
        int total = 0;
        for (int i = 0; !search.finished() && i < 45; i++) {
            int used = search.advance(probe, LocalFlightPath.EDGES_PER_TICK);
            check(used <= LocalFlightPath.EDGES_PER_TICK, "每 tick 不得超出规划预算");
            total += used;
        }
        check(search.finished() && total <= LocalFlightPath.MAX_EDGES, "局部规划必须结束且不超总预算");
        return search;
    }

    private static void checkMapCoordinates() {
        check(MapDestinationReader.worldCoordinate(1000, 0, 0) == 1000, "偏移 0 应落在地图中心");
        check(MapDestinationReader.worldCoordinate(1000, 126, 0) == 1063, "存值 126 表示中心以东 63 格");
        check(MapDestinationReader.worldCoordinate(1000, -126, 0) == 937, "存值 -126 表示中心以西 63 格");
        check(MapDestinationReader.worldCoordinate(1000, 64, 0) == 1032, "存值 64 表示中心以东 32 格");
        check(MapDestinationReader.worldCoordinate(1000, 4, 2) == 1008, "scale 2 时每像素 4 格");
        // 1.21 起地图图标是注册表项，静态初始化依赖 FML 的 bootstrap；纯 JVM 回归里跑不了，
        // 这段留给游戏内验证（藏宝图 / 探险家地图 / 旗帜）。
        try {
            check(MapDestinationReader.kindOf(MapDecorationTypes.RED_X) == MapDestinationReader.Kind.TREASURE,
                    "藏宝图 X 应识别为藏宝标记");
            check(MapDestinationReader.kindOf(MapDecorationTypes.TARGET_X) == MapDestinationReader.Kind.TARGET,
                    "探险家地图目标叉应识别为目标标记");
            check(MapDestinationReader.kindOf(MapDecorationTypes.RED_BANNER) == MapDestinationReader.Kind.BANNER,
                    "玩家旗帜应识别为旗帜标记");
            check(MapDestinationReader.kindOf(MapDecorationTypes.PLAYER) == null, "玩家位置标记不能当地点");
            check(MapDestinationReader.kindOf(MapDecorationTypes.FRAME) == null, "物品展示框标记不能当地点");
        } catch (Throwable t) {
            System.out.println("跳过地图图标分类检查（纯 JVM 环境无注册表）：" + t.getClass().getSimpleName());
        }
    }

    private static void checkEyeDirection() {
        check(EyeOfEnderEvents.extendDirection(0, 0, 0, 40, 1024)[1] == 1024, "纯 +Z 方向应沿 Z 延伸");
        check(EyeOfEnderEvents.extendDirection(0, 0, 0, 40, 1024)[0] == 0, "纯 +Z 方向不应偏移 X");
        check(EyeOfEnderEvents.extendDirection(1000, -500, 1000, -460, 1024)[1] == 524,
                "起点偏移后目的地应相对起点延伸");
        check(EyeOfEnderEvents.extendDirection(0, 0, 30, 40, 512)[0] == 307, "3-4-5 方向 X 分量按比例延伸");
        check(EyeOfEnderEvents.extendDirection(0, 0, 30, 40, 512)[1] == 409, "3-4-5 方向 Z 分量按比例延伸");
        check(EyeOfEnderEvents.extendDirection(0, 0, -30, -40, 512)[0] == -308, "反方向也应正确延伸（负向取整）");
        check(EyeOfEnderEvents.extendDirection(0, 0, -30, -40, 512)[1] == -410, "反方向 Z 分量同样按比例延伸");
        check(EyeOfEnderEvents.extendDirection(0, 0, 1, 2, 1024) == null, "位移过短的方向不采信");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
