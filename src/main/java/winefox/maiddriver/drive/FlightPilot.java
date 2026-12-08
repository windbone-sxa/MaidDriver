package winefox.maiddriver.drive;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import winefox.maiddriver.MaidDriverConfig;
import winefox.maiddriver.MaidDriverMod;

/** 一趟代驾的内存状态：不存档，也不逐 tick 同步给客户端。 */
public final class FlightPilot {
    private static final Vec3 UP = new Vec3(0, 1, 0);
    private static final int MAX_TAKEOFF_TICKS = 24;
    private static final int MAX_UNLOADED_TICKS = 100;
    private static final double TAKEOFF_CLEARANCE = 2.4;
    private static final double ALIGN_RADIUS = 0.10;
    private static final double TERRAIN_TRIGGER = 4.0;
    private static final double TERRAIN_LIFT = 6.0;
    private static final double RECOVERY_DISTANCE = 3.0;
    private static final int RECOVERY_TICKS = 12;
    private static final int LOW_ROUTE_TICKS = 9;
    private static final int PATH_SEARCH_TICKS = 45;
    private static final int PATH_FOLLOW_TICKS = 90;
    private static final double CLIMB_LOOKAHEAD = 2.0;

    enum Mode { DIRECT, AVOID, TAKEOFF, CLIMB, APPROACH, DESCEND, RECOVERY, WAIT_CHUNK, BLOCKED }
    enum Result { MOVING, BLOCKED, UNLOADED }

    private final FlightProgress progress = new FlightProgress();
    private Vec3 velocity = Vec3.ZERO;
    private Vec3 lastHeading = Vec3.ZERO;
    private FlightSteering.Ray selected;
    private Vec3 targetKey;
    private Vec3 recoveryPoint;
    private LocalFlightPath pathSearch;
    private List<Vec3> path = List.of();
    private int pathIndex;
    private int pathTicks;
    private int recoveryTicks;
    private int ticks;
    private int waitTicks;
    private int nextDecision;
    private int lowRouteUntil;
    private int bypassUntil;
    private double climbY = Double.NaN;
    private double liftRemaining;
    private double preferredY;
    private Mode mode = Mode.DIRECT;
    private boolean avoided;
    private boolean pendingRecovery;
    private boolean descending;
    private boolean takeoff;
    private boolean initialized;
    private int nextDebug;
    private int landingScanIndex;
    private long nextLandingCheck;
    private BlockPos pendingLanding;
    private boolean landingUnavailable;
    private double transitY = Double.NaN;

    double transitY(double currentY) {
        if (Double.isNaN(transitY)) transitY = currentY;
        return transitY;
    }

    Result step(ServerLevel level, Entity broom, FlightCollision collision, Vec3 destination,
                boolean landing, @Nullable ServerPlayer rider) {
        Vec3 before = broom.position();
        if (!initialized) {
            initialized = true;
            takeoff = collision.test(Vec3.ZERO, UP.scale(-0.65)) == FlightCollision.Result.BLOCKED
                    && before.y < collision.highestY() - 0.65;
            liftRemaining = TAKEOFF_CLEARANCE;
        }
        if (!destination.equals(targetKey)) {
            targetKey = destination;
            nextDecision = ticks;
            progress.reset(before, before.distanceTo(destination));
            clearRecovery();
            pendingRecovery = false;
            descending = false;
            selected = null;
            lowRouteUntil = 0;
            bypassUntil = 0;
            climbY = Double.NaN;
        }
        if (ticks >= MAX_TAKEOFF_TICKS || liftRemaining <= 0) takeoff = false;

        double horizontal = horizontalDistance(before, destination);
        boolean align = landing && !takeoff && horizontal <= 6.0;
        // 对准后让本轮立即放弃缓存的绕障方向，下一次决策直接检查落点通道。
        boolean wasDescending = descending;
        if (!align || horizontal > 0.25) descending = false;
        if (align && horizontal <= ALIGN_RADIUS) descending = true;
        if (descending && !wasDescending) {
            selected = null;
            avoided = false;
            lowRouteUntil = 0;
        }
        boolean finalApproach = landing && !takeoff && horizontal <= 12.0;
        boolean noClimb = finalApproach && before.y >= destination.y - 1.0E-6;
        if (pathSearch != null || !path.isEmpty()) {
            return stepLocalPath(level, broom, collision, before, destination, rider, noClimb);
        }
        boolean decision = ticks >= nextDecision;
        double headroom = 3.0;
        if (decision && recoveryPoint == null && !pendingRecovery) {
            headroom = headroom(collision::test);
            preferredY = takeoff || align ? destination.y
                    : terrainHeight(level, before, destination, collision, headroom);
            if (!Double.isNaN(climbY)) preferredY = Math.max(preferredY, climbY);
        }
        if (noClimb && !Double.isNaN(climbY)) {
            climbY = Double.NaN;
            avoided = false;
            selected = null;
        }
        Vec3 leg = aim(before, destination, preferredY, landing, takeoff, descending);
        Vec3 goal = leg.subtract(before);
        // 远处地形提示只影响接下来的一小段，避免用整段航程稀释爬升角度。
        if (!takeoff && horizontal > 12.0) {
            double scale = 12.0 / horizontal;
            goal = new Vec3(goal.x * scale, goal.y, goal.z * scale);
        }
        Vec3 direction = goal.normalize();
        if (decision) {
            nextDecision = ticks + FlightSteering.DECISION_TICKS;
            if (pendingRecovery && recoveryPoint == null) {
                pendingRecovery = false;
                if (!progress.nextRecovery()) return Result.BLOCKED;
                climbY = Double.NaN;
                lowRouteUntil = 0;
                // 第一次照旧短距离脱困；连续受阻时才启用局部 A*。单步脱困没有出口时也可直接尝试。
                if (progress.recoveries() == 1) recoveryPoint = chooseRecovery(collision, before, direction, noClimb);
                if (recoveryPoint == null) {
                    pathSearch = new LocalFlightPath(before, destination, noClimb);
                    pathTicks = PATH_SEARCH_TICKS;
                    velocity = Vec3.ZERO;
                    return stepLocalPath(level, broom, collision, before, destination, rider, noClimb);
                }
                recoveryTicks = RECOVERY_TICKS;
                progress.restartWindow(before);
                MaidDriverMod.LOGGER.debug("[Maid Driver] broom {} recovery #{} waypoint={}",
                        broom.getUUID(), progress.recoveries(), recoveryPoint);
            }
            if (recoveryPoint == null) {
                double climbGoal = takeoff ? before.y + liftRemaining : leg.y;
                double climbDistance = Math.min(CLIMB_LOOKAHEAD, climbGoal - before.y);
                if (!noClimb && climbDistance > 1.0E-4 && ticks >= lowRouteUntil && ticks >= bypassUntil
                        && (headroom >= climbDistance || collision.test(Vec3.ZERO, UP.scale(climbDistance))
                                == FlightCollision.Result.CLEAR)) {
                    climbY = climbGoal;
                    avoided = false;
                    selected = new FlightSteering.Ray(UP, climbDistance, FlightCollision.Result.CLEAR);
                } else {
                    climbY = Double.NaN;
                    refresh(collision::test, direction, destination.subtract(before), goal.length(), headroom, noClimb);
                }
            }
        }

        boolean recovering = recoveryPoint != null;
        Vec3 toWaypoint = recovering ? recoveryPoint.subtract(before) : goal;
        Vec3 heading = recovering || !avoided ? toWaypoint.normalize()
                : selected == null ? Vec3.ZERO : selected.direction();
        boolean climbing = !recovering && !Double.isNaN(climbY) && !noClimb && climbY > before.y;
        if (climbing) heading = UP;
        Vec3 desired = climbing ? verticalClimb(before.y, climbY)
                : motion(heading, horizontal, toWaypoint, recovering, takeoff, landing);
        // 进场时不执行上一次留下的向上绕障或脱困方向，但保留可以安全执行的水平分量。
        desired = limitAscent(desired, noClimb);
        Vec3 moved = Vec3.ZERO;
        FlightCollision.Result moveState = FlightCollision.Result.BLOCKED;
        if (desired.lengthSqr() > 1.0E-10) {
            Vec3 damped = steeringMotion(velocity, desired, recovering, noClimb);
            // 对准阶段不让惯性越过目标或把已经对准的扫帚推离垂直通道。
            if (!recovering && !avoided && (descending || goal.lengthSqr() < damped.lengthSqr())) damped = desired;
            moveState = collision.test(Vec3.ZERO, damped);
            if (moveState == FlightCollision.Result.CLEAR) {
                moved = damped;
            } else if (damped.distanceToSqr(desired) > 1.0E-8) {
                FlightCollision.Result alternate = collision.test(Vec3.ZERO, desired);
                if (alternate == FlightCollision.Result.CLEAR) moved = desired;
                // 有个方向已知被挡时仍允许等待另一个方向的区块。
                if (alternate != FlightCollision.Result.BLOCKED) moveState = alternate;
            }
        } else if (selected != null && selected.end() == FlightCollision.Result.UNLOADED) {
            moveState = FlightCollision.Result.UNLOADED;
        }

        if (climbing && moveState != FlightCollision.Result.CLEAR) {
            climbY = Double.NaN;
            bypassUntil = ticks + LOW_ROUTE_TICKS;
            // 等到下一次正常决策再探侧路；期间不能沿之前的直飞航向继续贴向障碍。
            avoided = true;
            selected = null;
        }
        if (moved.lengthSqr() > 0.0) {
            broom.setPos(before.x + moved.x, before.y + moved.y, before.z + moved.z);
            broom.resetFallDistance();
        }
        Vec3 after = broom.position();
        velocity = after.subtract(before);
        if (FlightSteering.horizontal(velocity).lengthSqr() > 0) lastHeading = velocity;
        if (takeoff) liftRemaining -= Math.max(0.0, velocity.y);
        if (!Double.isNaN(climbY) && after.y >= climbY - 1.0E-6) {
            climbY = Double.NaN;
            // 让下一轮重新取软高度，当前轮剩下的 tick 不向旧高点斜飞。
            avoided = true;
            selected = null;
        }

        if (recovering && (--recoveryTicks <= 0 || after.distanceToSqr(recoveryPoint) < 0.25)) {
            recoveryPoint = null;
            selected = null;
            avoided = true;
            progress.restartWindow(after);
        }
        boolean waiting = velocity.lengthSqr() < 1.0E-10 && moveState == FlightCollision.Result.UNLOADED;
        mode = waiting ? Mode.WAIT_CHUNK : recovering ? Mode.RECOVERY : velocity.lengthSqr() < 1.0E-10 ? Mode.BLOCKED
                : takeoff ? Mode.TAKEOFF : climbing ? Mode.CLIMB : descending ? Mode.DESCEND : align ? Mode.APPROACH
                : avoided ? Mode.AVOID : Mode.DIRECT;
        debug(level, rider, before, heading);
        ticks++;
        boolean stuck = progress.observe(before, after, after.distanceTo(destination));
        // 脱离顶板凹槽不只看「走没走」：持续绕圈但没接近目标，也给一次主动换路线的机会。
        stuck |= !climbing && !takeoff && progress.needsDetour();
        if (waiting) {
            return ++waitTicks >= MAX_UNLOADED_TICKS || progress.exhausted() ? Result.UNLOADED : Result.MOVING;
        }
        waitTicks = 0;
        if (progress.exhausted()) return Result.BLOCKED;
        if (stuck && !recovering) pendingRecovery = true;
        return Result.MOVING;
    }

    private void refresh(FlightSteering.Probe probe, Vec3 direction, Vec3 toDestination,
                         double distance, double headroom, boolean noClimb) {
        Vec3 forward = FlightSteering.horizontal(toDestination);
        if (forward.lengthSqr() == 0) forward = FlightSteering.horizontal(lastHeading);
        if (forward.lengthSqr() == 0) forward = new Vec3(1, 0, 0);
        boolean low = headroom < 3.0;
        // 低顶或垂直上升通道不通时，先在水平面寻路；不沿凹凸顶板持续向上挤。
        Vec3 goal = direction.y > 1.0E-6 ? forward : direction;
        boolean holdRoute = avoided && selected != null && ticks < lowRouteUntil
                && selected.direction().lengthSqr() > 0 && !(noClimb && selected.direction().y > 0);
        if (goal.lengthSqr() == 0 && !holdRoute) {
            selected = null;
            avoided = true;
            return;
        }
        if (holdRoute) {
            FlightSteering.Ray held = FlightSteering.traceDirect(probe, selected.direction(), 2.0);
            if (held.end() == FlightCollision.Result.CLEAR) {
                selected = held;
                return;
            }
        }
        FlightSteering.Ray direct = FlightSteering.traceDirect(probe, goal,
                Math.min(distance, FlightSteering.REACH));
        if (direct.end() == FlightCollision.Result.CLEAR && (!low || descending)) {
            selected = direct;
            avoided = !goal.equals(direction);
            lowRouteUntil = 0;
            return;
        }
        FlightSteering.Choice best = null;
        FlightSteering.Ray unloaded = direct.end() == FlightCollision.Result.UNLOADED ? direct : null;
        Vec3 seek = goal;
        for (int i = 0; i < FlightSteering.DIRECTIONS; i++) {
            Vec3 rayDir = FlightSteering.candidate(i, seek, forward);
            // 常规绕障可以侧移或斜降；需要上升时只允许垂直抬高。斜上仅供开阔处脱困。
            if (!allowsAvoidance(rayDir, low, noClimb)
                    || (rayDir.y > 1.0E-6 && rayDir.horizontalDistanceSqr() > 1.0E-8)) continue;
            // 即便整条方向全空也赢不了时，不做实际方块探测。
            if (best != null && FlightSteering.score(
                    new FlightSteering.Ray(rayDir, FlightSteering.REACH, FlightCollision.Result.CLEAR),
                    seek, lastHeading, headroom).score() <= best.score()) continue;
            boolean reuse = distance >= FlightSteering.REACH && rayDir.distanceToSqr(goal) < 1.0E-8;
            FlightSteering.Ray ray = reuse ? direct : FlightSteering.trace(probe, rayDir, FlightSteering.REACH);
            if (ray.end() == FlightCollision.Result.UNLOADED) unloaded = ray;
            if (ray.clear() < 1.0) continue;
            FlightSteering.Choice choice = FlightSteering.score(ray, seek, lastHeading, headroom);
            // 区块边缘可以先沿已知安全的一段往前走，不把未知区块当空气。
            if (best == null || choice.score() > best.score()) best = choice;
        }
        selected = best == null ? unloaded : best.ray();
        avoided = true;
        lowRouteUntil = low && !noClimb && best != null && best.ray().direction().horizontalDistanceSqr() > 0.1
                ? ticks + LOW_ROUTE_TICKS : 0;
        if (best == null && selected != null) {
            selected = new FlightSteering.Ray(Vec3.ZERO, 0.0, FlightCollision.Result.UNLOADED);
        }
    }

    @Nullable
    private Vec3 chooseRecovery(FlightCollision collision, Vec3 origin, Vec3 goal, boolean noClimb) {
        Vec3 reverse = FlightSteering.horizontal(lastHeading).scale(-1);
        if (reverse.lengthSqr() == 0) reverse = FlightSteering.horizontal(goal).scale(-1);
        if (reverse.lengthSqr() == 0) reverse = new Vec3(-1, 0, 0);
        ThreadLocalRandom random = ThreadLocalRandom.current();
        // 第一次优先退回来路，后续优先找不同角度，避免反复选择同一条只能原路返回的航段。
        boolean low = collision.test(Vec3.ZERO, UP.scale(3)) != FlightCollision.Result.CLEAR;
        int first = progress.recoveries() == 1 && !low && !noClimb ? 0 : progress.recoveries() == 1 ? 1 : 2;
        for (int i = 0; i < 7; i++) {
            Vec3 direction = FlightSteering.trialDirection((first + i) % 7, reverse, random);
            if (!allowsAvoidance(direction, low, noClimb)) continue;
            FlightSteering.Ray ray = FlightSteering.trace(collision::test, direction, RECOVERY_DISTANCE);
            if (ray.clear() >= 1.0) return origin.add(direction.scale(ray.clear()));
        }
        return null;
    }

    private void clearRecovery() {
        recoveryPoint = null;
        pathSearch = null;
        path = List.of();
        pathIndex = 0;
    }

    private Result stepLocalPath(ServerLevel level, Entity broom, FlightCollision collision, Vec3 before,
                                 Vec3 destination, @Nullable ServerPlayer rider, boolean noClimb) {
        Vec3 heading = Vec3.ZERO;
        boolean finish = --pathTicks < 0;
        if (!finish && pathSearch != null) {
            Vec3 origin = pathSearch.origin();
            if (before.distanceToSqr(origin) > 0.01) {
                finish = true;
            } else {
                // 跨 tick 保存搜索队列，但每条边读取本 tick 的区块和岩浆状态。
                int budget = LocalFlightPath.availableBudget(level);
                if (budget > 0) {
                    LocalFlightPath.spendBudget(level, pathSearch.advance(collision::test, budget));
                }
                if (pathSearch.finished()) {
                    path = pathSearch.result();
                    pathSearch = null;
                    pathIndex = 0;
                    pathTicks = PATH_FOLLOW_TICKS;
                    finish = path.isEmpty();
                }
            }
        }
        if (!finish && pathSearch == null) {
            Vec3 delta = path.get(pathIndex).subtract(before);
            heading = delta.normalize();
            double speed = delta.y > 0 ? FlightMotionPolicy.ASCEND_SPEED
                    : delta.y < 0 ? FlightMotionPolicy.DESCEND_SPEED : 0.48;
            Vec3 move = delta.lengthSqr() <= speed * speed ? delta : heading.scale(speed);
            if ((noClimb && move.y > 1.0E-6) || collision.test(Vec3.ZERO, move) != FlightCollision.Result.CLEAR) {
                finish = true;
            } else {
                broom.setPos(before.x + move.x, before.y + move.y, before.z + move.z);
                broom.resetFallDistance();
                if (delta.lengthSqr() <= speed * speed && ++pathIndex == path.size()) finish = true;
            }
        }
        Vec3 after = broom.position();
        velocity = after.subtract(before);
        if (velocity.horizontalDistanceSqr() > 1.0E-8) lastHeading = velocity;
        progress.observe(before, after, after.distanceTo(destination));
        if (finish) {
            clearRecovery();
            // 失败或完成后恢复原来的短距离避障，长期无进展预算不能重置。
            selected = null;
            avoided = true;
            nextDecision = ticks + 1;
            progress.restartWindow(after);
        }
        mode = Mode.RECOVERY;
        debug(level, rider, before, heading);
        ticks++;
        return progress.exhausted() ? Result.BLOCKED : Result.MOVING;
    }

    private static double headroom(FlightSteering.Probe probe) {
        if (probe.test(Vec3.ZERO, UP.scale(3)) == FlightCollision.Result.CLEAR) return 3.0;
        return FlightSteering.trace(probe, UP, 3.0).clear();
    }

    private static double terrainHeight(ServerLevel level, Vec3 position, Vec3 destination,
                                        FlightCollision collision, double headroom) {
        double distance = horizontalDistance(position, destination);
        // 远段不为低处目标提前扎向地面；进入进场范围后再消化高差。
        double base = distance > 12.0 ? Math.max(destination.y, position.y) : destination.y;
        // 有顶世界的地形图代表维度外顶面，不代表前方可飞空间；实际净空打分仍适用于所有维度。
        if (level.dimensionType().hasCeiling() || headroom < 3.0) {
            return Mth.clamp(base, collision.lowestY(), collision.highestY());
        }
        Vec3 forward = FlightSteering.horizontal(destination.subtract(position));
        for (int sample = 2; sample <= Math.min(12, distance); sample += 3) {
            int x = Mth.floor(position.x + forward.x * sample);
            int z = Mth.floor(position.z + forward.z * sample);
            LevelChunk chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
            if (chunk == null) break;
            int top = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x & 15, z & 15) + 1;
            if (top > position.y + TERRAIN_TRIGGER) base = Math.max(base, top + TERRAIN_LIFT);
        }
        return Mth.clamp(base, collision.lowestY(), collision.highestY());
    }

    static Vec3 aim(Vec3 position, Vec3 destination, double preferredY, boolean landing,
                    boolean takingOff, boolean descending) {
        if (takingOff) return position.add(0, TAKEOFF_CLEARANCE, 0);
        if (!landing) return new Vec3(destination.x, preferredY, destination.z);
        double distance = horizontalDistance(position, destination);
        if (descending) return new Vec3(destination.x, destination.y, destination.z);
        if (distance > 12.0) return new Vec3(destination.x, preferredY, destination.z);
        double blend = Mth.clamp((distance - 6.0) / 6.0, 0.0, 1.0);
        double entry = destination.y + 5.0;
        double y = Mth.lerp(blend, entry, Math.max(entry, preferredY));
        // 从较低高度进场时，最多先抬到落点高度，而不是强行够到落点上方 5 格。
        return new Vec3(destination.x, Math.min(y, Math.max(destination.y, position.y)), destination.z);
    }

    static boolean allowsAvoidance(Vec3 heading, boolean low, boolean noClimb) {
        return heading.y <= 1.0E-6 || (!low && !noClimb);
    }

    static Vec3 limitAscent(Vec3 motion, boolean noClimb) {
        return noClimb && motion.y > 0 ? new Vec3(motion.x, 0, motion.z) : motion;
    }

    static Vec3 steeringMotion(Vec3 previous, Vec3 desired, boolean recovering, boolean noClimb) {
        // 垂直抬升不混入上一次的水平惯性；转为绕行时也不再沿用上升惯性。
        if (!recovering && desired.y > 0 && desired.horizontalDistanceSqr() < 1.0E-12) return limitAscent(desired, noClimb);
        return limitAscent(FlightSteering.damp(limitAscent(previous, desired.y <= 0), desired, recovering), noClimb);
    }

    static Vec3 verticalClimb(double y, double targetY) {
        return new Vec3(0, Mth.clamp(targetY - y, 0, FlightMotionPolicy.ASCEND_SPEED), 0);
    }

    private static Vec3 motion(Vec3 heading, double distance, Vec3 aim, boolean recovery,
                               boolean takeoff, boolean landing) {
        double speed = recovery ? 0.48 : takeoff ? 0.36 : FlightMotionPolicy.horizontalSpeed(distance, landing);
        double capY = heading.y >= 0 ? FlightMotionPolicy.ASCEND_SPEED : FlightMotionPolicy.DESCEND_SPEED;
        Vec3 result = heading.scale(Math.min(speed, capY / Math.max(1.0E-9, Math.abs(heading.y))));
        if (!recovery && heading.dot(aim.normalize()) > 0.999 && result.lengthSqr() > aim.lengthSqr()) return aim;
        return result;
    }

    static double horizontalDistance(Vec3 a, Vec3 b) { return Math.hypot(a.x - b.x, a.z - b.z); }

    static boolean reachedDestinationWithoutLanding(double horizontalDistance) {
        return horizontalDistance <= 0.85;
    }

    Vec3 velocity() { return velocity; }
    boolean canLand() { return !takeoff && recoveryPoint == null && pathSearch == null && path.isEmpty(); }

    // 落点预检每三个 tick 推进固定数量的列；不需要提前给远处区块加票。
    int landingScanIndex() { return landingScanIndex; }
    void advanceLandingScan() { landingScanIndex++; }
    boolean landingCheckDue(long gameTime) {
        if (gameTime < nextLandingCheck) return false;
        nextLandingCheck = gameTime + 3;
        return true;
    }
    boolean landingUnavailable() { return landingUnavailable; }
    void markLandingUnavailable() { landingUnavailable = true; }
    @Nullable BlockPos pendingLanding() { return pendingLanding; }
    void pendingLanding(@Nullable BlockPos value) { pendingLanding = value; }

    private void debug(ServerLevel world, @Nullable ServerPlayer rider, Vec3 origin, Vec3 heading) {
        if (rider == null || ticks < nextDebug || !MaidDriverConfig.debugEnabled()) return;
        nextDebug = ticks + 20;
        String detail = String.format(Locale.ROOT, "%.2f / %.2f / %.2f · %.1f b/t · %d/%d",
                heading.x, heading.y, heading.z, velocity.length(), progress.recoveries(), FlightProgress.MAX_RECOVERIES);
        rider.displayClientMessage(Component.translatable("message.maid_driver.flight_debug",
                Component.translatable("message.maid_driver.flight_mode." + mode.name().toLowerCase(Locale.ROOT)),
                detail), true);
        if (selected != null && selected.clear() > 0 && MaidDriverConfig.debugParticles()) {
            for (double d = 1; d <= selected.clear(); d++) {
                Vec3 p = origin.add(selected.direction().scale(d)).add(0, 0.35, 0);
                world.sendParticles(rider, ParticleTypes.END_ROD, false, p.x, p.y, p.z, 1, 0, 0, 0, 0);
            }
        }
    }
}
