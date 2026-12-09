package winefox.maiddriver.server;

import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityBroom;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import java.util.Comparator;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.EyeOfEnder;
import net.minecraft.world.phys.Vec3;
import winefox.maiddriver.MaidDriverMod;
import winefox.maiddriver.drive.MaidFlightService;
import winefox.maiddriver.task.DriveData;
import winefox.maiddriver.task.TaskDrive;

/**
 * 「代驾」主流程（每 tick 由 {@link MaidDriverTicker} 通过 {@code LivingTickEvent} 驱动）。
 *
 * <p><b>设计边界（用户明确要求）</b>：本模组只改变「玩家和女仆都坐上同一架扫帚之后」的行为，
 * 也就是**女仆导航 + 降落**；其余一律交给车万女仆原版：
 * <ul>
 *   <li>玩家放下扫帚、自己骑上扫帚 —— 原版；</li>
 *   <li>女仆自动坐上来 —— 原版（{@code MaidFollowOwnerVehicleTask} / {@code EntityBroom.pushEntities}）；</li>
 *   <li>落地之后 —— 立刻关闭自动驾驶、把扫帚控制权交还玩家，回到原版魔理沙扫帚操控；</li>
 *   <li>玩家随时可以按 TLM 的「下扫帚」键（默认 C）离开扫帚。</li>
 * </ul>
 *
 * <p>所以状态机只有两段：
 * <pre>
 *   WAITING_BOARD   目的地已设定（可以在骑上扫帚之前设），等玩家 + 女仆都坐上同一架扫帚
 *   NAVIGATING      两人都在扫帚上 → 女仆接管驾驶 → 飞到目的地 → 搜索安全落点 → 落地 → 交还控制权
 * </pre>
 * 1.2.x 里的「女仆开车来接你 / 停在旁边等你右键上车 / 强制放你上扫帚」全部删除：
 * 那些流程既不符合原版扫帚的使用方式，也会和 {@code getControllingPassenger()} 的剥夺逻辑打架。
 */
public final class MaidTransportService {
    /** 找代驾女仆的搜索半径。 */
    private static final double MAID_SEARCH_RADIUS = 96.0D;
    /** 玩家已上扫帚、但女仆还没上来时提示一次（避免每 tick 刷屏）。 */
    private static final String MSG_WAITING_MAID = "message.maid_driver.waiting_maid";
    /** 跟随末影之眼时每几 tick 刷新一次目标位置：跟得太勤会一直重置自动驾驶的决策窗口。 */
    private static final int FOLLOW_REFRESH_TICKS = 4;
    /** 末影之眼消失时，扫帚离它多近才算「已经到下方」（再远说明追不上或飞进障碍物了）。 */
    private static final double RECOVER_RADIUS = 8.0D;
    /** 到下方后原地悬停多久，给掉落的末影之眼落地、玩家拾取。 */
    private static final int RECOVER_WAIT_TICKS = 20;

    private MaidTransportService() {
    }

    /** 设定目的地的结果，供调用方选提示文案。 */
    public enum PlanResult {
        /** 两人已经在扫帚上，导航立刻开始。 */
        STARTED,
        /** 记下了目的地，等两人都上扫帚再出发。 */
        QUEUED,
        /** 导航中改了目的地，继续飞。 */
        UPDATED,
        /** 这只女仆正载着别人。 */
        BUSY,
        /** 玩家不在服务端世界里（理论上不会发生）。 */
        WRONG_DIMENSION
    }

    // ---------------------------------------------------------------- 设定目的地

    /**
     * 记录一个目的地。可以在玩家还没放下/骑上扫帚时就调用（会进入 WAITING_BOARD），
     * 也可以在两人都在扫帚上时调用（立刻开始导航）。
     */
    public static PlanResult planDestination(ServerPlayer player, EntityMaid maid, BlockPos requestedDestination) {
        if (!(player.level() instanceof ServerLevel level)) {
            return PlanResult.WRONG_DIMENSION;
        }
        // 保留目标原始高度；飞近后才读地形，避免把下界或洞内坐标改成基岩顶。
        BlockPos anchor = requestedDestination.immutable();

        DriveData.Data data = DriveData.get(maid);
        if (data.activeTrip()) {
            if (!player.getUUID().equals(data.rider())) {
                return PlanResult.BUSY;
            }
            boolean started = retarget(level, maid, data, player, anchor);
            return started ? PlanResult.STARTED : PlanResult.UPDATED;
        }

        data.begin(player.getUUID(), level.dimension().location(), anchor);
        data.startGameTime(level.getGameTime());
        DriveData.set(maid, data);
        MaidDriverMod.LOGGER.info("[Maid Driver] destination queued: player={} maid={} dest={}",
                player.getGameProfile().getName(), maid.getUUID(), anchor);
        return tryBeginNavigation(level, maid, data, player) ? PlanResult.STARTED : PlanResult.QUEUED;
    }

    /** 导航途中改目的地：清掉旧航段数据，保持「导航中」，下一 tick 直接按新目的地重新规划。 */
    private static boolean retarget(ServerLevel level, EntityMaid maid, DriveData.Data data,
                                    ServerPlayer rider, BlockPos anchor) {
        data.destinationAnchor(anchor);
        data.destination(null);
        data.landing(null);
        data.followEye(null);
        data.pendingEyeDestination(null);
        data.recoveryWaitUntil(0);
        data.cruiseY(0);
        data.cruiseCapY(0);
        data.searchWindow(0, 0);
        data.rejectedLandings(0);
        data.landingFailures(0);
        data.landed(false);
        data.landingUnavailable(false);
        data.warningSent(false);
        data.shiftHeld(true);
        data.resetFlightPilot();
        data.startGameTime(level.getGameTime());
        DriveData.set(maid, data);
        // 目的地是在「还没上扫帚」的时候改的：如果这时已经上机，就立刻起飞
        boolean started = data.phase() == DriveData.Phase.WAITING_BOARD
                && tryBeginNavigation(level, maid, data, rider);
        MaidDriverMod.LOGGER.info("[Maid Driver] retarget maid={} dest={} phase={}",
                maid.getUUID(), anchor, data.phase());
        return started;
    }

    /**
     * 玩家扔出末影之眼：正在导航的话先暂停飞向原目的地，改跟到末影之眼下方，方便回收。
     *
     * <p>末影之眼消失（或被玩家捡走）后由 {@code EyeOfEnderEvents} 按它指的方向设新目的地，
     * 跟随标记由那次 {@code retarget} 清掉。
     */
    public static boolean beginFollow(ServerPlayer player, UUID eyeId) {
        if (eyeId == null || !(player.level() instanceof ServerLevel level)) {
            return false;
        }
        EntityMaid maid = findMaidForPlayer(level, player);
        if (maid == null) {
            return false;
        }
        DriveData.Data data = DriveData.peek(maid);
        if (data == null || data.phase() != DriveData.Phase.NAVIGATING
                || !player.getUUID().equals(data.rider())) {
            return false;
        }
        data.followEye(eyeId);
        data.followTarget(null);
        data.followAge(0);
        DriveData.set(maid, data);
        MaidDriverMod.LOGGER.debug("[Maid Driver] maid {} follows eye of ender {}", maid.getUUID(), eyeId);
        return true;
    }

    /** 这趟代驾是否仍在跟随指定的末影之眼（玩家中断导航后会变 false）。 */
    public static boolean isFollowing(ServerPlayer player, UUID eyeId) {
        if (eyeId == null || !(player.level() instanceof ServerLevel level)) {
            return false;
        }
        EntityMaid maid = findMaidForPlayer(level, player);
        if (maid == null) {
            return false;
        }
        DriveData.Data data = DriveData.peek(maid);
        return data != null && data.phase() == DriveData.Phase.NAVIGATING && eyeId.equals(data.followEye());
    }

    /**
     * 末影之眼消失、玩家正跟随它时：先把按方向算出的新目的地记下，
     * 由代驾流程在扫帚悬停等末影之眼掉落后再真正执行。
     *
     * @return 是否接下了这次结算；{@code false} 时调用方按普通流程直接设目的地
     */
    public static boolean queueEyeDestination(ServerPlayer player, BlockPos destination) {
        if (destination == null || !(player.level() instanceof ServerLevel level)) {
            return false;
        }
        EntityMaid maid = findMaidForPlayer(level, player);
        if (maid == null) {
            return false;
        }
        DriveData.Data data = DriveData.peek(maid);
        if (data == null || data.phase() != DriveData.Phase.NAVIGATING
                || !player.getUUID().equals(data.rider())) {
            return false;
        }
        data.pendingEyeDestination(destination);
        DriveData.set(maid, data);
        return true;
    }

    /**
     * 两人都坐上同一架扫帚了吗？是就开始导航。
     *
     * <p>要求玩家是**第一乘客**：原版 {@code EntityBroom.getControllingPassenger()} 只认第一乘客是玩家，
     * 落地后要靠它把控制权还给玩家 —— 顺序反了的话落地之后谁也飞不了。
     */
    private static boolean tryBeginNavigation(ServerLevel level, EntityMaid maid, DriveData.Data data,
                                              ServerPlayer rider) {
        if (data.phase() != DriveData.Phase.WAITING_BOARD) {
            return false;
        }
        BlockPos anchor = data.destinationAnchor();
        if (anchor == null) {
            return false;
        }
        EntityBroom broom = sharedBroom(maid, rider);
        if (broom == null) {
            return false;
        }
        data.destination(null);
        data.landing(null);
        data.cruiseY(0);
        data.cruiseCapY(0);
        data.landed(false);
        data.landingUnavailable(false);
        data.warningSent(false);
        data.searchWindow(0, 0);
        data.rejectedLandings(0);
        data.landingFailures(0);
        data.broom(broom.getUUID());
        data.startGameTime(level.getGameTime());
        data.setPhase(DriveData.Phase.NAVIGATING);
        DriveData.set(maid, data);
        // 立刻打开自动驾驶（乘客都在扫帚上，不需要再等一个 tick）
        MaidFlightService.ensureMounted(maid, broom, data);
        MaidDriverMod.LOGGER.info("[Maid Driver] navigation started: rider={} maid={} broom={} dest={}",
                rider.getGameProfile().getName(), maid.getUUID(), broom.getUUID(), anchor);
        return true;
    }

    /** 玩家和女仆都坐在同一条扫帚上时返回那架扫帚，否则 null。 */
    @Nullable
    private static EntityBroom sharedBroom(EntityMaid maid, ServerPlayer rider) {
        if (!(maid.getVehicle() instanceof EntityBroom broom)) {
            return null;
        }
        if (!broom.getPassengers().contains(rider)) {
            return null;
        }
        if (broom.getFirstPassenger() != rider) {
            MaidDriverMod.LOGGER.warn(
                    "[Maid Driver] player {} is not the first passenger of broom {}; autopilot would break vanilla control",
                    rider.getGameProfile().getName(), broom.getUUID());
            return null;
        }
        return broom;
    }

    // ---------------------------------------------------------------- 每 tick 驱动

    /** 每 tick（每个女仆）驱动一次。 */
    public static void tick(ServerLevel level, EntityMaid maid) {
        DriveData.Data data = DriveData.peek(maid);
        if (data == null || !data.activeTrip()) {
            return;
        }
        ServerPlayer rider = data.rider() == null ? null
                : level.getServer().getPlayerList().getPlayer(data.rider());
        if (!TaskDrive.UID.equals(maid.getTask().getUid())) {
            // 工作被切走了（玩家在女仆 GUI 里换了工作）：代驾立刻结束，扫帚还回去
            stopTrip(level, maid, data, rider,
                    Component.translatable("message.maid_driver.job_changed"));
            return;
        }
        switch (data.phase()) {
            case WAITING_BOARD -> tickWaitingBoard(level, maid, data, rider);
            case NAVIGATING -> tickNavigating(level, maid, data, rider);
            default -> {
            }
        }
    }

    /** 等两人都上扫帚。 */
    private static void tickWaitingBoard(ServerLevel level, EntityMaid maid, DriveData.Data data,
                                         @Nullable ServerPlayer rider) {
        if (data.dimension() != null && !data.dimension().equals(level.dimension().location())) {
            // 女仆被带去了别的维度，这趟不可能飞了
            abortTrip(level, maid, data, rider,
                    Component.translatable("message.maid_driver.wrong_dimension"));
            return;
        }
        if (rider == null || !rider.isAlive() || rider.level() != level) {
            // 玩家暂时不在（下线/死亡/换维度）：目的地留着，等他回来骑上扫帚再出发
            return;
        }
        if (tryBeginNavigation(level, maid, data, rider)) {
            return;
        }
        // 玩家已经骑上扫帚、但女仆还没坐上来：提示一次（通常是离得太远或「可骑乘」被关了）
        if (rider.getVehicle() instanceof EntityBroom) {
            warnOnce(maid, data, MSG_WAITING_MAID);
        }
    }

    /** 导航中。 */
    private static void tickNavigating(ServerLevel level, EntityMaid maid, DriveData.Data data,
                                       @Nullable ServerPlayer rider) {
        EntityBroom broom = MaidFlightService.findBroom(level, maid, data);
        if (broom == null) {
            abortTrip(level, maid, data, rider,
                    Component.translatable("message.maid_driver.broom_missing"));
            return;
        }
        BlockPos anchor = data.destinationAnchor();
        if (anchor == null) {
            handOverToPlayer(level, maid, data, rider,
                    Component.translatable("message.maid_driver.destination_cleared"));
            return;
        }
        if (rider == null || !rider.isAlive() || rider.level() != level) {
            // 玩家死亡/下线/换维度：女仆就近安全落地，结束导航
            abortTrip(level, maid, data, null, null);
            return;
        }
        if (!broom.getPassengers().contains(rider)) {
            // 玩家按 C 中途下了扫帚：结束导航（扫帚与女仆都还给他，不再抢驾驶）
            abortTrip(level, maid, data, rider,
                    Component.translatable("message.maid_driver.trip_interrupted"));
            return;
        }
        // 导航中**按下** Shift → 停止导航：扫帚原地停住、控制权交还玩家（想继续就重新设目的地）。
        // 判定「新按下」而不是「一直按着」：导航开始时 shiftHeld=true，所以一直按着 Shift 设目的地不会立刻停。
        // 服务端能拿到 Shift 状态：玩家骑乘时客户端每 tick 发 ServerboundPlayerInputPacket，
        // ServerPlayer#setPlayerInput 会同步 setShiftKeyDown（TLM 的 PlayerMixin 又拦掉了 Shift 下扫帚）。
        boolean shift = rider.isShiftKeyDown();
        boolean shiftPressed = shift && !data.shiftHeld();
        if (shift != data.shiftHeld()) {
            data.shiftHeld(shift);
        }
        if (shiftPressed) {
            MaidDriverMod.LOGGER.info("[Maid Driver] shift pressed, stopping navigation (maid={})", maid.getUUID());
            stopTrip(level, maid, data, rider,
                    Component.translatable("message.maid_driver.stopped"));
            return;
        }

        // 跟随末影之眼：暂停飞向原目的地，飞到它下方等玩家回收。
        // 只有几秒，被挡住或前方未加载都不结束整趟代驾。
        UUID followEye = data.followEye();
        if (followEye != null) {
            Entity eye = level.getEntity(followEye);
            if (eye instanceof EyeOfEnder && !eye.isRemoved()) {
                if (data.followTarget() == null || data.followAge() % FOLLOW_REFRESH_TICKS == 0) {
                    data.followTarget(eye.position());
                }
                data.followAge(data.followAge() + 1);
                if (MaidFlightService.tickFollow(level, maid, data, data.followTarget())
                        == MaidFlightService.TickResult.NO_BROOM) {
                    abortTrip(level, maid, data, rider,
                            Component.translatable("message.maid_driver.broom_missing"));
                }
                return;
            }
            // 末影之眼没了：已经跟到下方就原地悬停 1 秒等它掉落；没跟到（追不上 / 飞进障碍物）
            // 就不等回收了，直接按它指的方向继续飞。
            if (data.recoveryWaitUntil() == 0L && data.pendingEyeDestination() != null) {
                Vec3 lastSeen = data.followTarget();
                boolean insideBlock = lastSeen != null
                        && level.getBlockState(BlockPos.containing(lastSeen)).isSolid();
                double distance = lastSeen == null ? Double.MAX_VALUE
                        : Math.hypot(broom.getX() - lastSeen.x, broom.getZ() - lastSeen.z);
                if (!insideBlock && distance <= RECOVER_RADIUS) {
                    data.recoveryWaitUntil(level.getGameTime() + RECOVER_WAIT_TICKS);
                    MaidDriverMod.LOGGER.debug("[Maid Driver] maid {} hovers {} ticks for the dropped eye",
                            maid.getUUID(), RECOVER_WAIT_TICKS);
                    DriveData.set(maid, data);
                }
            }
            if (data.recoveryWaitUntil() > level.getGameTime()) {
                // 还没到正下方就先飞过去；到了再原地悬停 —— 一直跑飞行决策会在「到点不动」后触发脱困乱飞。
                Vec3 lastSeen = data.followTarget();
                boolean arrived = lastSeen == null
                        || Math.hypot(broom.getX() - lastSeen.x, broom.getZ() - lastSeen.z) <= 2.0D;
                if (arrived) {
                    MaidFlightService.hover(level, maid, data);
                } else {
                    MaidFlightService.tickFollow(level, maid, data, lastSeen);
                }
                return;
            }
            BlockPos eyeDestination = data.pendingEyeDestination();
            data.followEye(null);
            data.recoveryWaitUntil(0L);
            data.pendingEyeDestination(null);
            DriveData.set(maid, data);
            if (eyeDestination != null) {
                rider.displayClientMessage(
                        Component.translatable("message.maid_driver.eye_direction"), false);
                ServerDestinations.setDestination(rider, level.dimension().location(),
                        eyeDestination.getX(), -1.0D, eyeDestination.getZ(),
                        Component.translatable("message.maid_driver.eye_label").getString());
                return;
            }
        }

        MaidFlightService.TickResult result =
                MaidFlightService.tick(level, maid, data, Vec3.atCenterOf(anchor));
        if (result == MaidFlightService.TickResult.LANDED) {
            BlockPos landing = data.landing() == null ? anchor : data.landing();
            handOverToPlayer(level, maid, data, rider,
                    Component.translatable("message.maid_driver.arrived",
                            landing.getX() + ", " + landing.getY() + ", " + landing.getZ()));
            if (rider.isAlive()) {
                rider.displayClientMessage(
                        Component.translatable("message.maid_driver.control_returned"), true);
            }
        } else if (result == MaidFlightService.TickResult.ARRIVED_ABOVE_DESTINATION) {
            // 目的地附近没有安全落点：**已经照常飞到目的地上方**，此时才把控制权交还玩家自己降落
            BlockPos above = data.destinationAnchor() == null ? data.landing() : data.destinationAnchor();
            String where = above == null ? "-"
                    : above.getX() + ", " + above.getY() + ", " + above.getZ();
            handOverToPlayer(level, maid, data, rider,
                    Component.translatable("message.maid_driver.arrived_no_landing", where));
        } else if (result == MaidFlightService.TickResult.BLOCKED) {
            // 前后左右上下都被挡住（山洞/密闭空间里没有出路）：交还控制权，别把趟次卡死
            MaidFlightService.hover(level, maid, data);
            handOverToPlayer(level, maid, data, rider,
                    Component.translatable("message.maid_driver.blocked"));
        } else if (result == MaidFlightService.TickResult.UNLOADED) {
            handOverToPlayer(level, maid, data, rider,
                    Component.translatable("message.maid_driver.flight_unloaded"));
        } else if (result == MaidFlightService.TickResult.NO_BROOM) {
            abortTrip(level, maid, data, rider,
                    Component.translatable("message.maid_driver.broom_missing"));
        }
    }

    // ---------------------------------------------------------------- 收尾

    /** 结束代驾：玩家还在扫帚上就只交还控制权，否则把女仆安全放下。 */
    private static void stopTrip(ServerLevel level, EntityMaid maid, DriveData.Data data,
                                 @Nullable ServerPlayer rider, @Nullable Component message) {
        EntityBroom broom = MaidFlightService.findBroom(level, maid, data);
        if (broom != null && rider != null && broom.getPassengers().contains(rider)) {
            handOverToPlayer(level, maid, data, rider, message);
        } else {
            abortTrip(level, maid, data, rider, message);
        }
    }

    /**
     * 正常收尾：**乘客留在扫帚上**，只关闭自动驾驶、把扫帚控制权交还玩家。
     *
     * <p>落地后这里一执行，扫帚就回到 TLM 原版状态（玩家操控飞/停，C 键下扫帚），
     * 女仆作为乘客继续坐在后座 —— 与原版「主人骑扫帚、女仆坐后座」完全一致。
     */
    private static void handOverToPlayer(ServerLevel level, EntityMaid maid, DriveData.Data data,
                                         @Nullable ServerPlayer rider, @Nullable Component message) {
        EntityBroom broom = MaidFlightService.findBroom(level, maid, data);
        if (broom != null) {
            MaidFlightService.restoreVanillaControl(broom);
        }
        data.finishTrip();
        DriveData.set(maid, data);
        if (message != null && rider != null && rider.isAlive()) {
            rider.displayClientMessage(message, false);
        }
        MaidDriverMod.LOGGER.info("[Maid Driver] navigation finished, control returned to rider (maid={})",
                maid.getUUID());
    }

    /**
     * 异常收尾：把女仆安全放下、扫帚恢复成普通实体，然后清掉代驾状态。
     *
     * <p>用在玩家中途下机/死亡/下线、女仆换维度、扫帚消失这些场景 ——
     * 此时不能再让女仆继续「驾驶」，她应该像原版一样回到地面跟随主人。
     */
    private static void abortTrip(ServerLevel level, EntityMaid maid, DriveData.Data data,
                                  @Nullable ServerPlayer rider, @Nullable Component message) {
        MaidFlightService.release(level, maid, data);
        data.finishTrip();
        DriveData.set(maid, data);
        if (message != null && rider != null && rider.isAlive()) {
            rider.displayClientMessage(message, false);
        }
        MaidDriverMod.LOGGER.info("[Maid Driver] navigation aborted, maid released (maid={})", maid.getUUID());
    }

    /** `/maiddriver clear`：取消当前代驾。 */
    public static void cancel(ServerPlayer player) {
        if (!(player.level() instanceof ServerLevel level)) {
            return;
        }
        EntityMaid maid = tripMaidOf(level, player);
        if (maid == null) {
            player.displayClientMessage(Component.translatable("message.maid_driver.no_maid"), true);
            return;
        }
        DriveData.Data data = DriveData.get(maid);
        Component cleared = Component.translatable("message.maid_driver.destination_cleared");
        if (!data.activeTrip()) {
            player.displayClientMessage(cleared, true);
            return;
        }
        stopTrip(level, maid, data, player, cleared);
    }

    // ---------------------------------------------------------------- 女仆选择

    /**
     * 设定目的地时选哪只女仆：
     * <ol>
     *   <li>玩家正骑着的扫帚上的代驾女仆（坐着就能直接改目的地）；</li>
     *   <li>已经在给这个玩家**导航中**的女仆 —— 避免新目的地落到另一只女仆身上、
     *       正在飞的那只还照着旧目的地继续飞（「搜的是丛林神庙却飞去了上一个目的地」可能就有这个原因）；</li>
     *   <li>最近的代驾女仆。</li>
     * </ol>
     */
    @Nullable
    public static EntityMaid findMaidForPlayer(ServerLevel level, ServerPlayer player) {
        Entity vehicle = player.getVehicle();
        if (vehicle != null) {
            for (Entity passenger : vehicle.getPassengers()) {
                if (passenger instanceof EntityMaid maid && isDriveMaidOf(maid, player)) {
                    return maid;
                }
            }
        }
        EntityMaid navigating = level.getEntitiesOfClass(EntityMaid.class,
                        player.getBoundingBox().inflate(MAID_SEARCH_RADIUS),
                        maid -> isDriveMaidOf(maid, player) && isNavigatingFor(maid, player))
                .stream()
                .min(Comparator.comparingDouble(player::distanceToSqr))
                .orElse(null);
        if (navigating != null) {
            return navigating;
        }
        return nearestDriveMaid(level, player, MAID_SEARCH_RADIUS);
    }

    /** 这只女仆正在给该玩家导航吗。 */
    private static boolean isNavigatingFor(EntityMaid maid, ServerPlayer player) {
        DriveData.Data data = DriveData.peek(maid);
        return data != null && data.phase() == DriveData.Phase.NAVIGATING
                && player.getUUID().equals(data.rider());
    }

    /** 正在给这个玩家代驾的女仆（用于 /clear）。 */
    @Nullable
    private static EntityMaid tripMaidOf(ServerLevel level, ServerPlayer player) {
        return level.getEntitiesOfClass(EntityMaid.class, player.getBoundingBox().inflate(128.0D),
                        maid -> {
                            if (!isDriveMaidOf(maid, player)) {
                                return false;
                            }
                            DriveData.Data data = DriveData.peek(maid);
                            return data != null && player.getUUID().equals(data.rider());
                        })
                .stream()
                .min(Comparator.comparingDouble(player::distanceToSqr))
                .orElse(null);
    }

    @Nullable
    public static EntityMaid nearestDriveMaid(ServerLevel level, ServerPlayer player, double radius) {
        return level.getEntitiesOfClass(EntityMaid.class, player.getBoundingBox().inflate(radius),
                        maid -> isDriveMaidOf(maid, player))
                .stream()
                .min(Comparator.comparingDouble(player::distanceToSqr))
                .orElse(null);
    }

    private static boolean isDriveMaidOf(EntityMaid maid, ServerPlayer player) {
        return maid.isAlive()
                && TaskDrive.UID.equals(maid.getTask().getUid())
                && player.getUUID().equals(maid.getOwnerUUID());
    }

    // ---------------------------------------------------------------- 工具

    private static void warnOnce(EntityMaid maid, DriveData.Data data, String key) {
        if (data.warningSent()) {
            return;
        }
        data.warningSent(true);
        DriveData.set(maid, data);
        if (maid.getOwner() instanceof ServerPlayer owner) {
            owner.displayClientMessage(Component.translatable(key), true);
        }
    }
}
