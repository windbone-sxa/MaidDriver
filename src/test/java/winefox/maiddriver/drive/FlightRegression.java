package winefox.maiddriver.drive;

import java.util.HashSet;
import java.util.Random;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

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
        System.out.println("飞行回归检查通过：连续碰撞、探测、进场和脱困上限");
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

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
