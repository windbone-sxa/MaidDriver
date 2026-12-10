package winefox.maiddriver.drive;

import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityBroom;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import winefox.maiddriver.MaidDriverConfig;
import winefox.maiddriver.task.DriveData;

/** 接入车万女仆的原版骑乘；落点安全柱规则参考 maid_storage_manager_extension（MIT，hzbj）。 */
public final class MaidFlightService {
    private static final int LANDING_COLUMNS_PER_SCAN = 8;
    private static final double LANDING_SCAN_DISTANCE = 32;
    private static final double STAND_OFFSET = 0.40;
    /** 跟随末影之眼时飞在它下方多少格：贴近一点，掉落的末影之眼才会落进玩家的拾取范围。 */
    private static final double FOLLOW_BELOW = 1.0;
    /** HUD 刷新间隔（tick）。 */
    private static final int HUD_INTERVAL = 10;

    private MaidFlightService() {}

    public enum TickResult { CONTINUE, LANDED, ARRIVED_ABOVE_DESTINATION, BLOCKED, UNLOADED, NO_BROOM }

    public static TickResult tick(ServerLevel level, EntityMaid maid, DriveData.Data data, Vec3 target) {
        EntityBroom broom = findBroom(level, maid, data);
        if (broom == null || !(broom instanceof BroomAutopilot)) return TickResult.NO_BROOM;
        ensureMounted(maid, broom, data);
        FlightPilot pilot = data.flightPilot();
        FlightCollision collision = new FlightCollision(level, broom);
        BlockPos anchor = BlockPos.containing(target);
        ServerPlayer rider = broom.getFirstPassenger() instanceof ServerPlayer player ? player : null;
        sendHud(rider, broom, data, target);
        double distance = FlightPilot.horizontalDistance(broom.position(), target);
        if (pilot.pendingLanding() == null && !pilot.landingUnavailable() && distance <= LANDING_SCAN_DISTANCE) {
            searchLanding(level, data, pilot, collision, broom.position(), anchor);
        }

        BlockPos landing = pilot.pendingLanding();
        if (landing != null) {
            Vec3 goal = landingPoint(landing);
            if (pilot.canLand() && broom.position().distanceToSqr(goal) < 0.12 * 0.12) {
                if (FlightStandLocator.isLandingSpot(level, landing)
                        && collision.test(Vec3.ZERO, Vec3.ZERO) == FlightCollision.Result.CLEAR
                        && collision.test(Vec3.ZERO, goal.subtract(broom.position())) == FlightCollision.Result.CLEAR) {
                    // 不再把扫帚传送到未检查的坐标；在当前安全位置交还控制权。
                    data.landing(landing);
                    return TickResult.LANDED;
                }
                pilot.pendingLanding(null);
                data.landing(null);
                return TickResult.CONTINUE;
            }
            return fly(level, maid, broom, pilot, collision, goal, true, rider);
        }

        // 搜索只在赴途中进行；到达目标水平位置仍没有已验证落点，就不再原地等扫描或额外爬升。
        Vec3 position = broom.position();
        if (FlightPilot.reachedDestinationWithoutLanding(distance)) {
            return translateArrival(collision.test(Vec3.ZERO, Vec3.ZERO));
        }
        double y = Mth.clamp(pilot.transitY(position.y), collision.lowestY(), collision.highestY());
        return fly(level, maid, broom, pilot, collision, new Vec3(target.x, y, target.z), false, rider);
    }

    /**
     * 跟随目标（末影之眼）的下方：只平飞，不搜索落点、不判断到达。
     *
     * <p>玩家扔出末影之眼后扫帚先跟过去；等末影之眼消失或被捡走，由
     * {@code EyeOfEnderEvents} 按方向设新目的地再恢复正常导航。
     */
    public static TickResult tickFollow(ServerLevel level, EntityMaid maid, DriveData.Data data, Vec3 target) {
        EntityBroom broom = findBroom(level, maid, data);
        if (broom == null || !(broom instanceof BroomAutopilot)) return TickResult.NO_BROOM;
        ensureMounted(maid, broom, data);
        FlightPilot pilot = data.flightPilot();
        FlightCollision collision = new FlightCollision(level, broom);
        ServerPlayer rider = broom.getFirstPassenger() instanceof ServerPlayer player ? player : null;
        sendHud(rider, broom, data, target);
        double y = Mth.clamp(target.y - FOLLOW_BELOW, collision.lowestY(), collision.highestY());
        return fly(level, maid, broom, pilot, collision, new Vec3(target.x, y, target.z), false, rider);
    }

    /**
     * 每 {@link #HUD_INTERVAL} tick 给骑手发一条状态：剩余距离、当前速度、预计到达时间。
     *
     * <p>速度用「上次刷新到现在的位移 ÷ 间隔」算，不用 {@code getDeltaMovement()}——飞行是直接
     * {@code setPos} 驱动的，速度向量恒为 0。
     */
    private static void sendHud(@Nullable ServerPlayer rider, EntityBroom broom, DriveData.Data data, Vec3 target) {
        if (rider == null || !MaidDriverConfig.hudEnabled()) {
            return;
        }
        int cooldown = data.hudCooldown();
        if (cooldown > 0) {
            data.hudCooldown(cooldown - 1);
            return;
        }
        data.hudCooldown(HUD_INTERVAL - 1);

        Vec3 now = broom.position();
        Vec3 last = data.hudLastPos();
        data.hudLastPos(now);
        // 位移是「上次刷新到现在」共 HUD_INTERVAL tick 的，换算成每秒要再乘 20 / HUD_INTERVAL。
        double speed = last == null ? 0.0D : now.distanceTo(last) * 20.0D / HUD_INTERVAL;
        String speedText = String.format("%.1f", speed);
        double distance = now.distanceTo(target);
        String eta = "--";
        if (speed > 0.05D) {
            int seconds = (int) Math.ceil(distance / speed);
            eta = String.format("%d:%02d", seconds / 60, seconds % 60);
        }
        rider.displayClientMessage(Component.translatable("hud.maid_driver.status",
                String.format("%.0f", distance), speedText, eta), true);
    }

    private static TickResult translateArrival(FlightCollision.Result currentSpace) {
        return switch (currentSpace) {
            case CLEAR -> TickResult.ARRIVED_ABOVE_DESTINATION;
            case UNLOADED -> TickResult.UNLOADED;
            case BLOCKED -> TickResult.BLOCKED;
        };
    }

    private static TickResult fly(ServerLevel level, EntityMaid maid, EntityBroom broom, FlightPilot pilot,
                                  FlightCollision collision, Vec3 goal, boolean landing, @Nullable ServerPlayer rider) {
        FlightPilot.Result result = pilot.step(level, broom, collision, goal, landing, rider);
        Vec3 movement = pilot.velocity();
        if (movement.horizontalDistanceSqr() > 0.0004) {
            float yaw = (float) (Math.atan2(movement.z, movement.x) * 180.0 / Math.PI) - 90;
            float next = broom.getYRot() + Mth.wrapDegrees(yaw - broom.getYRot());
            broom.setYRot(next);
            broom.setYBodyRot(next);
            broom.setYHeadRot(next);
            maid.setYRot(next);
            maid.setYHeadRot(next);
        }
        return translate(result);
    }

    private static void searchLanding(ServerLevel level, DriveData.Data data, FlightPilot pilot,
                                      FlightCollision collision, Vec3 position, BlockPos anchor) {
        if (level.getChunkSource().getChunkNow(anchor.getX() >> 4, anchor.getZ() >> 4) == null) return;
        if (!pilot.landingCheckDue(level.getGameTime())) return;
        for (int i = 0; i < LANDING_COLUMNS_PER_SCAN; i++) {
            BlockPos offset = FlightStandLocator.landingOffset(pilot.landingScanIndex());
            if (offset == null) {
                pilot.markLandingUnavailable();
                return;
            }
            pilot.advanceLandingScan();
            BlockPos column = anchor.offset(offset);
            if (!FlightStandLocator.landingColumnLoaded(level, column)) continue;
            BlockPos candidate = FlightStandLocator.findLocalLanding(level, column);
            if (candidate != null && collision.test(landingPoint(candidate).subtract(position), Vec3.ZERO)
                    == FlightCollision.Result.CLEAR) {
                pilot.pendingLanding(candidate);
                data.landing(candidate);
                return;
            }
        }
    }

    private static Vec3 landingPoint(BlockPos landing) {
        return Vec3.atBottomCenterOf(landing).add(0, STAND_OFFSET, 0);
    }

    private static TickResult translate(FlightPilot.Result result) {
        return switch (result) {
            case MOVING -> TickResult.CONTINUE;
            case BLOCKED -> TickResult.BLOCKED;
            case UNLOADED -> TickResult.UNLOADED;
        };
    }

    public static void hover(ServerLevel level, EntityMaid maid, DriveData.Data data) {
        EntityBroom broom = findBroom(level, maid, data);
        if (broom != null) broom.setDeltaMovement(Vec3.ZERO);
    }

    @Nullable
    public static EntityBroom findBroom(ServerLevel level, EntityMaid maid, DriveData.Data data) {
        if (maid.getVehicle() instanceof EntityBroom mounted && mounted.isAlive()) return mounted;
        UUID known = data.broomUuid();
        return known != null && level.getEntity(known) instanceof EntityBroom recorded && recorded.isAlive()
                ? recorded : null;
    }

    /** 这里只接管操纵权，不抬升、不瞬移。移动统一由扫掠碰撞检查保护。 */
    public static void ensureMounted(EntityMaid maid, EntityBroom broom, DriveData.Data data) {
        if (maid.getVehicle() != broom) maid.startRiding(broom, true);
        if (broom instanceof BroomAutopilot access && !access.maidDriver$isAutopilot()) {
            access.maidDriver$setAutopilot(true);
            broom.setDeltaMovement(Vec3.ZERO);
        }
        data.broom(broom.getUUID());
    }

    public static void restoreVanillaControl(EntityBroom broom) {
        broom.getPersistentData().remove("MaidDriverBroom");
        broom.getPersistentData().remove("MaidDriverLifted");
        broom.getPersistentData().remove("MaidDriverEscape");
        if (broom instanceof BroomAutopilot access) access.maidDriver$setAutopilot(false);
        broom.noPhysics = false;
        broom.setDeltaMovement(Vec3.ZERO);
        broom.resetFallDistance();
    }

    public static void release(ServerLevel level, EntityMaid maid, DriveData.Data data) {
        EntityBroom broom = findBroom(level, maid, data);
        if (broom != null) {
            if (maid.getVehicle() == broom && level.isLoaded(maid.blockPosition()) && !level.dimensionType().hasCeiling()
                    && maid.getY() > level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                            Mth.floor(maid.getX()), Mth.floor(maid.getZ())) + 2.0) {
                BlockPos safe = FlightStandLocator.findLanding(level, maid.blockPosition(), 8);
                if (safe != null) maid.teleportTo(safe.getX() + 0.5, safe.getY(), safe.getZ() + 0.5);
            }
            restoreVanillaControl(broom);
            if (maid.getVehicle() == broom) maid.stopRiding();
        }
        data.broom(null);
        data.landed(false);
        data.landing(null);
    }
}
