package winefox.maiddriver.task;

import com.github.tartaricacid.touhoulittlemaid.api.entity.data.TaskDataKey;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import winefox.maiddriver.MaidDriverMod;
import winefox.maiddriver.drive.FlightPilot;

/**
 * 「代驾」任务数据 + 状态机。
 *
 * <p>这个模组**只在「玩家和女仆都坐上同一架扫帚」之后才改变行为**：
 * 玩家放下扫帚、自己骑上去，女仆由车万女仆原版逻辑（{@code MaidFollowOwnerVehicleTask} /
 * {@code EntityBroom.pushEntities}）自动坐上来；本模组只负责「都上机之后」的导航与降落，
 * 落地后立刻把扫帚控制权交还给玩家，回到 TLM 原本的扫帚操控。
 *
 * <p>因此状态机只有三段（对比 1.2.x 的「女仆开车来接你」流程，接人/等人两段已删除）：
 * <pre>
 *   IDLE            闲着
 *   WAITING_BOARD   目的地已设定，等玩家和女仆都坐上同一架扫帚
 *   NAVIGATING      女仆驾驶扫帚飞向目的地（自动驾驶）→ 落地 → 交还控制权 → IDLE
 * </pre>
 *
 * <p><b>注意</b>：{@code readSaveData} 永不返回 null —— TLM 的 {@code MaidTaskDataMaps.readSaveData}
 * 用 {@code Optional.of(...)} 存值，返回 null 会 NPE 并中断整个实体加载（女仆会「消失」）。
 */
public final class DriveData implements TaskDataKey<DriveData.Data> {
    public static final ResourceLocation LOCATION = MaidDriverMod.id("driver");
    public static final TaskDataKey<Data> KEY = new DriveData();

    private DriveData() {
    }

    @Override
    public ResourceLocation getKey() {
        return LOCATION;
    }

    /** 兼容旧代码里的常量名。 */
    public static TaskDataKey<Data> key() {
        return KEY;
    }

    @Override
    public CompoundTag writeSaveData(Data data) {
        CompoundTag tag = new CompoundTag();
        tag.putString("phase", data.phase.name());
        if (data.rider != null) {
            tag.putUUID("rider", data.rider);
        }
        if (data.dimension != null) {
            tag.putString("dimension", data.dimension.toString());
        }
        putPos(tag, "destinationAnchor", data.destinationAnchor);
        putPos(tag, "destination", data.destination);
        putPos(tag, "landing", data.landing);
        if (data.broomUuid != null) {
            tag.putUUID("broom", data.broomUuid);
        }
        tag.putInt("cruiseY", data.cruiseY);
        tag.putInt("cruiseCapY", data.cruiseCapY);
        tag.putBoolean("landed", data.landed);
        tag.putBoolean("landingUnavailable", data.landingUnavailable);
        tag.putBoolean("warningSent", data.warningSent);
        tag.putInt("searchMinRadius", data.searchMinRadius);
        tag.putInt("searchMaxRadius", data.searchMaxRadius);
        tag.putInt("rejectedLandings", data.rejectedLandings);
        tag.putInt("landingFailures", data.landingFailures);
        tag.putLong("startGameTime", data.startGameTime);
        return tag;
    }

    @Override
    public Data readSaveData(CompoundTag tag) {
        Data data = new Data();
        try {
            data.phase = Phase.valueOf(tag.getString("phase"));
        } catch (Throwable ignored) {
            // 旧存档里的 TO_PICKUP / WAITING_RIDER / TO_DESTINATION / ARRIVED 等已删除的相位一律视为闲着
            data.phase = Phase.IDLE;
        }
        data.rider = tag.hasUUID("rider") ? tag.getUUID("rider") : null;
        data.dimension = tag.contains("dimension", 8) ? ResourceLocation.tryParse(tag.getString("dimension")) : null;
        data.destinationAnchor = readPos(tag, "destinationAnchor");
        data.destination = readPos(tag, "destination");
        data.landing = readPos(tag, "landing");
        data.broomUuid = tag.hasUUID("broom") ? tag.getUUID("broom") : null;
        data.cruiseY = tag.getInt("cruiseY");
        data.cruiseCapY = tag.getInt("cruiseCapY");
        data.landed = tag.getBoolean("landed");
        data.landingUnavailable = tag.getBoolean("landingUnavailable");
        data.warningSent = tag.getBoolean("warningSent");
        data.searchMinRadius = Math.max(0, tag.getInt("searchMinRadius"));
        data.searchMaxRadius = Math.max(data.searchMinRadius, tag.getInt("searchMaxRadius"));
        data.rejectedLandings = Math.max(0, tag.getInt("rejectedLandings"));
        data.landingFailures = Math.max(0, tag.getInt("landingFailures"));
        data.startGameTime = tag.getLong("startGameTime");
        return data;
    }

    @Override
    public CompoundTag writeSyncData(Data data) {
        return this.writeSaveData(data);
    }

    @Override
    public Data readSyncData(CompoundTag tag) {
        return this.readSaveData(tag);
    }

    public static Data get(EntityMaid maid) {
        return maid.getOrCreateData(KEY, new Data());
    }

    /** 只读：不创建数据（每 tick 遍历所有女仆时用，避免给全世界的女仆都写一份空数据）。 */
    @Nullable
    public static Data peek(EntityMaid maid) {
        return maid.getData(KEY);
    }

    public static void set(EntityMaid maid, Data data) {
        // 服务器无光：TLM 的任务数据不接受 null
        maid.setAndSyncData(KEY, data == null ? new Data() : data);
    }

    private static void putPos(CompoundTag tag, String key, @Nullable BlockPos pos) {
        if (pos != null) {
            tag.putLong(key, pos.asLong());
        }
    }

    @Nullable
    private static BlockPos readPos(CompoundTag tag, String key) {
        return tag.contains(key, 4) ? BlockPos.of(tag.getLong(key)) : null;
    }

    public enum Phase {
        /** 闲着。 */
        IDLE,
        /** 目的地已设定，等玩家和女仆都坐上同一架扫帚（玩家可能还没放下/骑上扫帚）。 */
        WAITING_BOARD,
        /** 女仆驾驶扫帚飞向目的地（扫帚处于自动驾驶，玩家按键无效）。 */
        NAVIGATING
    }

    /** 一次代驾的数据。 */
    public static final class Data {
        private Phase phase = Phase.IDLE;
        private UUID rider;
        private ResourceLocation dimension;
        private BlockPos destinationAnchor;
        private BlockPos destination;
        private BlockPos landing;
        private UUID broomUuid;
        private int cruiseY;
        private int cruiseCapY;
        private boolean landed;
        /**
         * 目的地附近确认没有安全落点：不再重复搜索，改为「飞到目的地上方后交还控制权」。
         * 换目的地（{@code planDestination}）时会清掉，重新搜一轮。
         */
        private boolean landingUnavailable;
        private boolean warningSent;
        /**
         * 导航中上一次看到的 Shift 状态（**不写盘**，纯运行时）：用来识别「新按下 Shift」。
         * 导航开始时初始化为 true（当作已经按着），这样「一直按着 Shift 设目的地」不会立刻停止导航。
         */
        private boolean shiftHeld = true;
        /** 上次绕行选择的一侧（+1 右 / -1 左，0 未定），避免避障时左右反复横跳。运行时，不写盘。 */
        private int avoidSide;
        /** 连续「所有候选方向都被挡住」的 tick 数。运行时，不写盘。 */
        private int blockedTicks;
        private int searchMinRadius;
        private int searchMaxRadius;
        private int rejectedLandings;
        private int landingFailures;
        private long startGameTime;
        private FlightPilot flightPilot;
        /**
         * 正在跟随的末影之眼（运行时，不写盘）：玩家扔出末影之眼后，扫帚先跟到它下方，
         * 等它消失/被捡走再按方向设新目的地。
         */
        private UUID followEye;
        /** 跟随目标的缓存位置（运行时，不写盘），避免每 tick 改目标把自动驾驶的决策窗口冲掉。 */
        private Vec3 followTarget;
        /** 距离上次刷新跟随目标过了几 tick（运行时，不写盘）。 */
        private int followAge;
        /** 末影之眼消失后算出的新目的地，等回收等待结束后再执行（运行时，不写盘）。 */
        private BlockPos pendingEyeDestination;
        /** 回收等待的截止游戏时间；0 表示没在等待（运行时，不写盘）。 */
        private long recoveryWaitUntil;
        /** HUD 用的上一 tick 位置（运行时，不写盘）。 */
        private Vec3 hudLastPos;
        /** HUD 刷新倒计时（运行时，不写盘）。 */
        private int hudCooldown;

        /** 方向缓存与脱困窗口只在服务端飞行期间使用。 */
        public FlightPilot flightPilot() {
            if (this.flightPilot == null) this.flightPilot = new FlightPilot();
            return this.flightPilot;
        }

        public void resetFlightPilot() {
            this.flightPilot = null;
        }

        public Phase phase() {
            return this.phase;
        }

        /** 这趟代驾开始时的世界游戏时间。 */
        public long startGameTime() {
            return this.startGameTime;
        }

        public void startGameTime(long value) {
            this.startGameTime = value;
        }

        public boolean activeTrip() {
            return this.phase != Phase.IDLE;
        }

        @Nullable
        public UUID rider() {
            return this.rider;
        }

        @Nullable
        public ResourceLocation dimension() {
            return this.dimension;
        }

        /** 目的地的「地表锚点」（X/Z 是玩家指定的，Y 按目标处地表补全）。 */
        @Nullable
        public BlockPos destinationAnchor() {
            return this.destinationAnchor;
        }

        /** 导航结束时的实际落点（诊断用）。 */
        @Nullable
        public BlockPos destination() {
            return this.destination;
        }

        @Nullable
        public BlockPos landing() {
            return this.landing;
        }

        @Nullable
        public UUID broomUuid() {
            return this.broomUuid;
        }

        public int cruiseY() {
            return this.cruiseY;
        }

        public int cruiseCapY() {
            return this.cruiseCapY;
        }

        public boolean landed() {
            return this.landed;
        }

        /** 目的地附近没有安全落点（本趟后半段改为「飞到目的地上方」）。 */
        public boolean landingUnavailable() {
            return this.landingUnavailable;
        }

        public void landingUnavailable(boolean value) {
            this.landingUnavailable = value;
        }

        /** 上一次看到的 Shift 状态（运行时，不写盘）。 */
        public boolean shiftHeld() {
            return this.shiftHeld;
        }

        public void shiftHeld(boolean value) {
            this.shiftHeld = value;
        }

        /** 避障绕行偏好的一侧（+1 右 / -1 左 / 0 未定）。 */
        public int avoidSide() {
            return this.avoidSide;
        }

        public void avoidSide(int value) {
            this.avoidSide = value < 0 ? -1 : (value > 0 ? 1 : 0);
        }

        /** 连续被挡住的 tick 数。 */
        public int blockedTicks() {
            return this.blockedTicks;
        }

        /** 正在跟随的末影之眼 UUID；{@code null} 表示没有跟随。 */
        @Nullable
        public UUID followEye() {
            return this.followEye;
        }

        public void followEye(@Nullable UUID value) {
            this.followEye = value;
            if (value == null) {
                this.followTarget = null;
                this.followAge = 0;
            }
        }

        /** 跟随目标的缓存位置。 */
        @Nullable
        public Vec3 followTarget() {
            return this.followTarget;
        }

        public void followTarget(@Nullable Vec3 value) {
            this.followTarget = value;
        }

        /** 距离上次刷新跟随目标的 tick 数。 */
        public int followAge() {
            return this.followAge;
        }

        public void followAge(int value) {
            this.followAge = Math.max(0, value);
        }

        /** 末影之眼消失后算出的新目的地；回收等待结束后由代驾流程执行。 */
        @Nullable
        public BlockPos pendingEyeDestination() {
            return this.pendingEyeDestination;
        }

        public void pendingEyeDestination(@Nullable BlockPos value) {
            this.pendingEyeDestination = value == null ? null : value.immutable();
        }

        /** 回收等待的截止游戏时间（0 = 没在等待）。 */
        public long recoveryWaitUntil() {
            return this.recoveryWaitUntil;
        }

        public void recoveryWaitUntil(long value) {
            this.recoveryWaitUntil = Math.max(0L, value);
        }

        /** HUD 用的上一 tick 位置（运行时，不写盘）。 */
        @Nullable
        public Vec3 hudLastPos() {
            return this.hudLastPos;
        }

        public void hudLastPos(@Nullable Vec3 value) {
            this.hudLastPos = value;
        }

        /** HUD 刷新倒计时（tick）。 */
        public int hudCooldown() {
            return this.hudCooldown;
        }

        public void hudCooldown(int value) {
            this.hudCooldown = Math.max(0, value);
        }

        public void blockedTicks(int value) {
            this.blockedTicks = Math.max(0, value);
        }

        public boolean warningSent() {
            return this.warningSent;
        }

        public int searchMinRadius() {
            return this.searchMinRadius;
        }

        public int searchMaxRadius() {
            return this.searchMaxRadius;
        }

        public int rejectedLandings() {
            return this.rejectedLandings;
        }

        public int landingFailures() {
            return this.landingFailures;
        }

        /** 记录一个目的地：进入「等两人都上扫帚」状态。 */
        public void begin(UUID rider, ResourceLocation dimension, BlockPos destination) {
            this.rider = rider;
            this.dimension = dimension;
            this.destinationAnchor = immutable(destination);
            this.destination = null;
            this.landing = null;
            this.broomUuid = null;
            this.cruiseY = 0;
            this.cruiseCapY = 0;
            this.landed = false;
            this.landingUnavailable = false;
            this.warningSent = false;
            this.flightPilot = null;
            this.shiftHeld = true;
            this.avoidSide = 0;
            this.blockedTicks = 0;
            this.searchMinRadius = 0;
            this.searchMaxRadius = 0;
            this.rejectedLandings = 0;
            this.landingFailures = 0;
            this.followEye = null;
            this.followTarget = null;
            this.followAge = 0;
            this.pendingEyeDestination = null;
            this.recoveryWaitUntil = 0;
            this.hudLastPos = null;
            this.hudCooldown = 0;
            this.phase = Phase.WAITING_BOARD;
        }

        public void setPhase(Phase value) {
            this.phase = value == null ? Phase.IDLE : value;
        }

        /** 导航途中改目的地。 */
        public void destinationAnchor(@Nullable BlockPos value) {
            this.destinationAnchor = immutable(value);
        }

        public void destination(@Nullable BlockPos value) {
            this.destination = immutable(value);
        }

        public void landing(@Nullable BlockPos value) {
            this.landing = immutable(value);
        }

        public void broom(@Nullable UUID value) {
            this.broomUuid = value;
        }

        public void cruiseY(int value) {
            this.cruiseY = value;
        }

        public void cruiseCapY(int value) {
            this.cruiseCapY = value;
        }

        public void landed(boolean value) {
            this.landed = value;
        }

        public void warningSent(boolean value) {
            this.warningSent = value;
        }

        public void searchWindow(int min, int max) {
            this.searchMinRadius = Math.max(0, min);
            this.searchMaxRadius = Math.max(this.searchMinRadius, max);
        }

        public void rejectedLandings(int value) {
            this.rejectedLandings = Math.max(0, value);
        }

        public void landingFailures(int value) {
            this.landingFailures = Math.max(0, value);
        }

        /** 结束这趟代驾，清空全部数据（女仆回到普通「代驾」待命状态）。 */
        public void finishTrip() {
            this.rider = null;
            this.dimension = null;
            this.destinationAnchor = null;
            this.destination = null;
            this.landing = null;
            this.broomUuid = null;
            this.cruiseY = 0;
            this.cruiseCapY = 0;
            this.landed = false;
            this.landingUnavailable = false;
            this.warningSent = false;
            this.flightPilot = null;
            this.shiftHeld = true;
            this.avoidSide = 0;
            this.blockedTicks = 0;
            this.searchMinRadius = 0;
            this.searchMaxRadius = 0;
            this.rejectedLandings = 0;
            this.landingFailures = 0;
            this.followEye = null;
            this.followTarget = null;
            this.followAge = 0;
            this.pendingEyeDestination = null;
            this.recoveryWaitUntil = 0;
            this.hudLastPos = null;
            this.hudCooldown = 0;
            this.startGameTime = 0;
            this.phase = Phase.IDLE;
        }

        private static BlockPos immutable(@Nullable BlockPos value) {
            return value == null ? null : value.immutable();
        }
    }
}
