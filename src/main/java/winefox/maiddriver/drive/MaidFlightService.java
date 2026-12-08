package winefox.maiddriver.drive;

import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityBroom;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import winefox.maiddriver.task.DriveData;

/** 接入车万女仆的原版骑乘；落点安全柱规则参考 maid_storage_manager_extension（MIT，hzbj）。 */
public final class MaidFlightService {
    private static final int LANDING_COLUMNS_PER_SCAN = 8;
    private static final double LANDING_SCAN_DISTANCE = 32;
    private static final double HOVER_HEIGHT = 10;
    private static final double STAND_OFFSET = 0.40;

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

        // 先飞向目标，不等远方区块；玩家所在区块靠服务端正常跟随加载。
        // 真正的落点只在接近后分片查找，找不到就按有效目标高度 +10 悬停。
        Double fallbackY = pilot.fallbackY();
        if (pilot.landingUnavailable() && fallbackY == null && distance <= 8 && pilot.hoverCheckDue(level.getGameTime())
                && level.getChunkSource().getChunkNow(anchor.getX() >> 4, anchor.getZ() >> 4) != null) {
            double anchorY = level.dimensionType().hasCeiling() ? anchor.getY()
                    : FlightStandLocator.surfaceAnchor(level, anchor, anchor.getY()).getY();
            double preferred = Mth.clamp(anchorY + HOVER_HEIGHT, collision.lowestY(), collision.highestY());
            // 有顶维度优先在当前飞行层及其下方找悬停点，不追着顶板向上钻。
            if (level.dimensionType().hasCeiling()) preferred = Math.min(preferred, broom.getY());
            // 目标柱有顶时允许在更低的安全位置悬停；不允许飞进顶板或假报到达。
            for (int below = 0; below <= 12; below += 2) {
                double candidate = preferred - below;
                if (candidate < collision.lowestY()) break;
                Vec3 point = new Vec3(target.x, candidate, target.z);
                if (collision.test(point.subtract(broom.position()), Vec3.ZERO) == FlightCollision.Result.CLEAR) {
                    fallbackY = candidate;
                    pilot.fallbackY(candidate);
                    break;
                }
            }
        }
        // 搜索仍在进行时飞向目标水平位置，不为尚未确认的悬停兜底提前爬升。
        double y = fallbackY != null ? fallbackY : Mth.clamp(pilot.transitY(broom.getY()),
                collision.lowestY(), collision.highestY());
        Vec3 hover = new Vec3(target.x, y, target.z);
        Vec3 position = broom.position();
        if (distance <= 0.85 && !pilot.landingUnavailable()) {
            // 最多等完整落点扫描的三秒余量；区块始终未就绪时也不无限接管。
            return pilot.waitingForLanding() ? TickResult.CONTINUE : TickResult.UNLOADED;
        }
        pilot.resetLandingWait();
        if (pilot.canLand() && pilot.landingUnavailable() && fallbackY == null && distance <= 0.85
                && pilot.hoverSearchExhausted()) return TickResult.BLOCKED;
        if (pilot.canLand() && fallbackY != null && distance < 0.85 && Math.abs(position.y - y) < 0.75) {
            Vec3 offset = hover.subtract(position);
            if (collision.test(Vec3.ZERO, Vec3.ZERO) == FlightCollision.Result.CLEAR
                    && collision.test(offset, Vec3.ZERO) == FlightCollision.Result.CLEAR) {
                return pilot.landingUnavailable() ? TickResult.ARRIVED_ABOVE_DESTINATION : TickResult.CONTINUE;
            }
            pilot.fallbackY(null);
        }
        return fly(level, maid, broom, pilot, collision, hover, false, rider);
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
