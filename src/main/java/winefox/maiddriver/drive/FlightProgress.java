package winefox.maiddriver.drive;

import net.minecraft.world.phys.Vec3;

/** 按真实位置记账，停在原地的 tick 也计入；长时间绕圈不能靠累计路程续命。 */
final class FlightProgress {
    static final int WINDOW_TICKS = 18;
    static final int MAX_RECOVERIES = 3;
    private static final int MAX_NO_PROGRESS_TICKS = 240;

    private Vec3 origin;
    private int ticks;
    private double traveled;
    private double best = Double.POSITIVE_INFINITY;
    private int idleTicks;
    private int recoveries;
    private int detourAt;
    private static final int DETOUR_INTERVAL = 40;

    void reset(Vec3 position, double remaining) {
        origin = position;
        best = remaining;
        ticks = 0;
        traveled = 0;
        idleTicks = 0;
        recoveries = 0;
        detourAt = DETOUR_INTERVAL;
    }

    boolean observe(Vec3 before, Vec3 after, double remaining) {
        if (origin == null) reset(before, remaining);
        if (remaining < best - 0.85) {
            best = remaining;
            idleTicks = 0;
            recoveries = 0;
            detourAt = DETOUR_INTERVAL;
        } else {
            idleTicks++;
        }
        traveled += after.distanceTo(before);
        if (++ticks < WINDOW_TICKS) return false;
        boolean stuck = traveled < 0.65 || after.distanceToSqr(origin) < 0.49;
        restartWindow(after);
        return stuck;
    }

    void restartWindow(Vec3 position) {
        origin = position;
        ticks = 0;
        traveled = 0;
    }

    boolean needsDetour() {
        return idleTicks >= detourAt;
    }

    boolean exhausted() { return idleTicks >= MAX_NO_PROGRESS_TICKS; }

    boolean nextRecovery() {
        if (recoveries >= MAX_RECOVERIES) return false;
        recoveries++;
        detourAt = idleTicks + DETOUR_INTERVAL;
        return true;
    }

    int recoveries() { return recoveries; }
}
