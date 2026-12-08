package winefox.maiddriver.drive;

import java.util.random.RandomGenerator;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** 局部选向，不访问世界；区块安全与碰撞由调用方提供。 */
final class FlightSteering {
    static final double REACH = 5.0;
    static final int DECISION_TICKS = 3;
    static final int DIRECTIONS = 13;
    private static final Vec3[] OFFSETS = offsets();
    private static final double EPS = 1.0E-6;

    @FunctionalInterface
    interface Probe {
        FlightCollision.Result test(Vec3 offset, Vec3 motion);
    }

    record Ray(Vec3 direction, double clear, FlightCollision.Result end) {}
    record Choice(Ray ray, double score) {}

    private FlightSteering() {}

    /** 直飞时先一次扫完；只在碰到障碍或区块边缘时按格找出已验证的安全距离。 */
    static Ray traceDirect(Probe probe, Vec3 direction, double reach) {
        if (probe.test(Vec3.ZERO, direction.scale(reach)) == FlightCollision.Result.CLEAR) {
            return new Ray(direction, reach, FlightCollision.Result.CLEAR);
        }
        return trace(probe, direction, reach);
    }

    static Ray trace(Probe probe, Vec3 direction, double reach) {
        double clear = 0.0;
        while (clear < reach - EPS) {
            double step = Math.min(1.0, reach - clear);
            FlightCollision.Result end = probe.test(direction.scale(clear), direction.scale(step));
            if (end != FlightCollision.Result.CLEAR) return new Ray(direction, clear, end);
            clear += step;
        }
        return new Ray(direction, clear, FlightCollision.Result.CLEAR);
    }

    /** 正前取真实三维方向；余下按目标水平航向旋转：6 水平、2 垂直、4 斜向。 */
    static Vec3 candidate(int index, Vec3 goal, Vec3 forward) {
        if (index == 0) return goal;
        Vec3 v = OFFSETS[index - 1];
        return new Vec3(forward.x * v.x - forward.z * v.z, v.y, forward.z * v.x + forward.x * v.z);
    }

    static Choice score(Ray ray, Vec3 goal, Vec3 previous, double headroom) {
        Vec3 dir = ray.direction();
        double danger = 1.0 / (1.0 + ray.clear()) - 1.0 / (1.0 + REACH);
        double ceiling = Math.max(0.0, dir.y) * (1.0 - Mth.clamp(headroom / 3.0, 0.0, 1.0));
        double keep = horizontal(previous).dot(horizontal(dir));
        double score = 1.20 * dir.dot(goal) + 0.24 * keep - 2.4 * danger - 0.85 * ceiling;
        return new Choice(ray, score);
    }

    static Vec3 horizontal(Vec3 v) { return new Vec3(v.x, 0, v.z).normalize(); }

    /** 三维速度阻尼；硬碰撞禁止沿惯性向前，允许立即刹停并切到通过检查的方向。 */
    static Vec3 damp(Vec3 previous, Vec3 desired, boolean recovery) {
        return previous.lerp(desired, recovery ? 0.78 : 0.55);
    }

    static Vec3 trialDirection(int attempt, Vec3 reverse, RandomGenerator random) {
        if (attempt == 0) return reverse.add(0, 0.55, 0).normalize();
        if (attempt == 1) return reverse;
        double angle = random.nextDouble() * Math.PI * 2.0;
        double rise = switch (attempt % 3) { case 0 -> 0.5; case 1 -> 0.0; default -> -0.4; };
        return new Vec3(Math.cos(angle), rise, Math.sin(angle)).normalize();
    }

    private static Vec3[] offsets() {
        Vec3[] directions = new Vec3[DIRECTIONS - 1];
        double[] angles = {-45, 45, -90, 90, 180, 135};
        for (int i = 0; i < angles.length; i++) {
            double a = Math.toRadians(angles[i]);
            directions[i] = new Vec3(Math.cos(a), 0, Math.sin(a));
        }
        directions[6] = new Vec3(0, 1, 0);
        directions[7] = new Vec3(0, -1, 0);
        directions[8] = new Vec3(1, 0.70, -0.85).normalize();
        directions[9] = new Vec3(1, 0.70, 0.85).normalize();
        directions[10] = new Vec3(1, -0.55, -0.85).normalize();
        directions[11] = new Vec3(1, -0.55, 0.85).normalize();
        return directions;
    }
}
