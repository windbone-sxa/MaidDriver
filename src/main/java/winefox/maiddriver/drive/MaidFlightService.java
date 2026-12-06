package winefox.maiddriver.drive;

import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityBroom;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import winefox.maiddriver.MaidDriverMod;
import winefox.maiddriver.task.DriveData;

/**
 * 扫帚飞行服务：每 tick 由 {@code server/MaidDriverTicker}（LivingTickEvent）驱动。
 *
 * <p><b>飞行核心逐字移植</b>自 maid_storage_manager_extension 的 {@code CourierBroomFlightService}
 * （MIT，作者 hzbj）：巡航高度前视抬升、`canOccupy` 位移预检、落点安全柱搜索 + 半径窗口推进、
 * 区块票加载、速度与分支完全一致。
 *
 * <p>与本工程原始需求的差异（用户指定）：
 * <ul>
 *   <li>扫帚用的是**玩家自己放下的那架**（参考实现是服务端 `new EntityBroom` 创建、落地后 discard）；</li>
 *   <li>落地后**不把乘客放下、不销毁扫帚** —— 只关闭自动驾驶，扫帚控制权交还玩家，
 *       回到 TLM 原版「玩家操控扫帚 + 女仆坐后座」的状态。</li>
 * </ul>
 *
 * <p>因此额外保留了两道本场景特有的保险（参考实现不需要）：
 * 起飞时把贴地的扫帚抬离地面 1.2 格（玩家的骑乘偏移是 -0.35，不抬的话乘客碰撞箱在方块里，
 * `canOccupy` 永远失败、扫帚起不来）；卡进方块/液体时竖直脱困（有次数上限 + 区块已加载判断 + 世界高度边界）。
 */
public final class MaidFlightService {
    /** 扫帚 persistentData：这架扫帚正被本模组托管（自动驾驶中）。 */
    public static final String TAG_BROOM = "MaidDriverBroom";
    /** 扫帚 persistentData：已做过「起飞抬离地面」处理（一次性，防止每 tick 抬升）。 */
    public static final String TAG_LIFTED = "MaidDriverLifted";
    /** 扫帚 persistentData：连续脱困计数。 */
    public static final String TAG_ESCAPE = "MaidDriverEscape";

    /**
     * 起飞时把扫帚抬离地面的高度。
     *
     * <p>玩家的 {@code getMyRidingOffset()} 是 -0.35，坐在贴地的扫帚上时玩家碰撞箱会埋进下方方块 0.35 格，
     * {@link #canOccupy} 的乘客检查因此恒失败。抬 1.2 格后玩家脚下有 0.85 格净空，可以正常起飞。
     */
    private static final double TAKEOFF_LIFT = 1.2D;
    /** 代驾（载人）地形净空：与参考实现代驾档的 24.0 一致。 */
    private static final double TRANSPORT_TERRAIN_CLEARANCE = 24.0D;
    /** 前方地形采样总长（提前量）：这个距离内出现更高的地形就提前抬升巡航高度，避免贴到跟前才爬升。 */
    private static final double LOOKAHEAD_DISTANCE = 20.0D;
    /** 前方地形采样步长。 */
    private static final double LOOKAHEAD_STEP = 2.0D;
    /** 头顶净空探测高度（往上扫到多高；超过它就不算「被压住」）。 */
    private static final double HEADROOM_PROBE = 6.0D;
    /** 连续多少 tick 所有候选方向都被挡住就交还控制权（避免把整趟代驾卡死在一个洞里）。 */
    private static final int MAX_BLOCKED_TICKS = 40;
    /** 避障候选的偏航角（度）：先正前方，再左右小角度，最后大角度绕过。 */
    private static final double[] AVOID_YAW_DEGREES = {0.0D, 30.0D, -30.0D, 55.0D, -55.0D, 90.0D, -90.0D};
    /** 每 tick 最大转向角度（度）：避免扫帚瞬间掉头。 */
    private static final float MAX_YAW_STEP = 45.0F;
    /** 水平位移小于这个值就认为「纯垂直移动」，不改朝向（防止原地悬停时乱转）。 */
    private static final double MIN_TURN_MOVEMENT = 0.02D;
    /** 落点搜索最大半径。 */
    private static final int SEARCH_RADIUS = 12;
    /** 到点判定：与参考实现一致（水平 0.8、垂直 0.8）。 */
    private static final double LANDING_ARRIVAL = 0.8D;
    /** 「没有安全落点」兜底航段的到点判定：到达目的地正上方多远算到（格）。 */
    private static final double ABOVE_DESTINATION_ARRIVAL = 1.5D;
    /** 飞行途中保持区块加载。 */
    private static final TicketType<UUID> FLIGHT_TICKET =
            TicketType.create("winefox_maid_driver_flight", UUID::compareTo, 40);
    /** 脱困最多连续抬升格数。 */
    private static final int MAX_ESCAPE_STEPS = 24;
    /** 脱困每次抬升格数。 */
    private static final double ESCAPE_RISE = 1.0D;

    private MaidFlightService() {
    }

    public enum TickResult {
        CONTINUE,
        /** 已经落在安全落点上，可以交还控制权了。 */
        LANDED,
        /**
         * 目的地附近**没有**安全落点，但已经飞到目的地上方（保持巡航高度悬停）。
         *
         * <p>用户要求：目的地不适合降落时也必须照常导航 —— 所以这时不能停在原地交还控制权，
         * 而是继续飞到目的地上方，再由上层把控制权交给玩家自己找地方降落。
         */
        ARRIVED_ABOVE_DESTINATION,
        /**
         * 上下左右前后全被挡住（山洞/密闭空间里没有出路）：悬停并把控制权交还玩家，
         * 不再无限等待、也不会把落点乱重选。
         */
        BLOCKED,
        NO_BROOM
    }

    public static boolean isAutopilotBroom(Entity entity) {
        return entity instanceof EntityBroom && entity.getPersistentData().getBoolean(TAG_BROOM);
    }

    public static void setAutopilot(EntityBroom broom, boolean autopilot) {
        if (broom instanceof BroomAutopilot access) {
            access.maidDriver$setAutopilot(autopilot);
        } else {
            MaidDriverMod.LOGGER.warn("[Maid Driver] broom {} does not implement BroomAutopilot (mixin inactive?)",
                    broom.getUUID());
        }
    }

    /** 目标维度是否支持扫帚（与参考实现一致：只主世界）。 */
    public static boolean supportsDimension(ResourceLocation dimension) {
        return "minecraft:overworld".equals(dimension.toString());
    }

    /**
     * 每 tick 驱动一次飞行（对应参考实现的 `tickInternal`）。
     *
     * @param target 目标位置（目的地/接人点的中心）
     */
    public static TickResult tick(ServerLevel level, EntityMaid maid, DriveData.Data data, Vec3 target) {
        EntityBroom broom = findBroom(level, maid, data);
        if (broom == null) {
            return TickResult.NO_BROOM;
        }
        ensureMounted(maid, broom, data);

        BlockPos targetPos = BlockPos.containing(target);
        keepLoaded(level, targetPos, 0, maid.getUUID());
        if (!level.isLoaded(targetPos)) {
            return TickResult.CONTINUE;
        }

        // 目的地附近已经确认没有安全落点：这条航段改成「飞到目的地上方」，不要再每 tick 重搜
        if (data.landingUnavailable()) {
            return flyAboveDestination(level, maid, broom, data, target);
        }

        int searchRadius = Math.max(1, SEARCH_RADIUS);
        BlockPos landing = data.landing();
        // 已定落点若跑出搜索半径或不再安全 → 拒绝并重选（参考实现同款逻辑）
        if (landing != null
                && (!withinHorizontalRadius(landing, targetPos, searchRadius)
                    || !FlightStandLocator.hasSafeVerticalColumn(level, landing))) {
            data.rejectedLandings(data.rejectedLandings() + 1);
            data.landing(null);
            landing = null;
        }
        if (landing == null) {
            LandingSearchPolicy.Window window = currentSearchWindow(data, searchRadius);
            keepLandingAreaLoaded(level, targetPos, window.maxRadius(), maid.getUUID());
            if (!FlightStandLocator.searchAreaLoaded(level, targetPos, window.maxRadius())) {
                hover(level, maid, data);
                return TickResult.CONTINUE;
            }
            landing = FlightStandLocator.findLanding(level, targetPos,
                    window.minRadius(), window.maxRadius(), data.rejectedLandings());
            if (landing == null) {
                LandingSearchPolicy.Window next = LandingSearchPolicy.next(window, searchRadius);
                if (next.exhausted()) {
                    // 目的地附近确实找不到安全落点：**不要停在原地交还控制权**，
                    // 继续按巡航高度飞到目的地上方，到了再交给玩家自己降落。
                    // 标记下来，后续航段不再重复搜索（否则每 tick 都扫一遍半径 12 的落点，白白卡服）。
                    data.landingUnavailable(true);
                    data.landingFailures(0);
                    DriveData.set(maid, data);
                    clearWarning(maid);
                    MaidDriverMod.LOGGER.info(
                            "[Maid Driver] no safe landing near {} (maid={}), flying above the destination instead",
                            targetPos, maid.getUUID());
                    return flyAboveDestination(level, maid, broom, data, target);
                }
                data.searchWindow(next.minRadius(), next.maxRadius());
                data.rejectedLandings(0);
                return TickResult.CONTINUE;
            }
            data.landing(landing);
        }

        clearWarning(maid);
        return fly(level, maid, broom, data, landing);
    }

    private static LandingSearchPolicy.Window currentSearchWindow(DriveData.Data data, int searchRadius) {
        if (data.searchMaxRadius() > 0) {
            return new LandingSearchPolicy.Window(data.searchMinRadius(), data.searchMaxRadius(), false);
        }
        return LandingSearchPolicy.first(searchRadius);
    }

    // ---------------------------------------------------------------- fly / cruise（照抄参考实现）

    private static TickResult fly(ServerLevel level, EntityMaid maid, EntityBroom broom,
                                  DriveData.Data data, BlockPos landing) {
        Vec3 destination = Vec3.atBottomCenterOf(landing).add(0.0D, 0.2D, 0.0D);
        Vec3 position = broom.position();
        Vec3 horizontal = new Vec3(destination.x - position.x, 0.0D, destination.z - position.z);
        double horizontalDistance = horizontal.length();
        if (horizontalDistance <= LANDING_ARRIVAL && Math.abs(position.y - destination.y) <= LANDING_ARRIVAL) {
            land(level, maid, broom, data, landing);
            return TickResult.LANDED;
        }
        return cruise(level, maid, broom, data, destination, position, horizontal, horizontalDistance);
    }

    /**
     * 「目的地不适合降落」时的兜底航段：按正常巡航逻辑飞到**目的地上方**（保持巡航高度，不下降），
     * 到了以后悬停并返回 {@link TickResult#ARRIVED_ABOVE_DESTINATION}，由上层交还控制权。
     *
     * <p>与 {@link #fly} 共用同一套运动/避障策略（{@link #cruise}），区别只有两点：
     * 垂直目标不是落点地面而是巡航高度；水平到点判定更宽（只要到了目的地正上方就算到）。
     */
    private static TickResult flyAboveDestination(ServerLevel level, EntityMaid maid, EntityBroom broom,
                                                  DriveData.Data data, Vec3 target) {
        Vec3 position = broom.position();
        Vec3 horizontal = new Vec3(target.x - position.x, 0.0D, target.z - position.z);
        double horizontalDistance = horizontal.length();

        // 巡航高度还没初始化（例如目的地就在附近、第一个 tick 没走到巡航分支）：按目的地地表 + 净空补一个，
        // 否则贴着地面就会立刻被判定成「已到目的地上方」。
        if (data.cruiseY() <= 0) {
            int terrain = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                    Mth.floor(target.x), Mth.floor(target.z));
            data.cruiseY(Math.min(terrain + Mth.ceil(TRANSPORT_TERRAIN_CLEARANCE),
                    level.getMaxBuildHeight() - 8));
        }

        // 头顶被压住时「巡航高度」根本到不了：用够得着的高度当到达判定，否则会在洞顶下面永远飞不到点
        double effectiveCruise = Math.min(data.cruiseY(), reachableCeilingY(level, broom, position));
        if (horizontalDistance <= ABOVE_DESTINATION_ARRIVAL && position.y >= effectiveCruise - 1.0D) {
            hover(level, maid, data);
            return TickResult.ARRIVED_ABOVE_DESTINATION;
        }

        // 目标点取「目的地正上方 · 巡航高度」：接近段会收敛到巡航高度而不是往地面扎
        Vec3 above = new Vec3(target.x, data.cruiseY(), target.z);
        return cruise(level, maid, broom, data, above, position, horizontal, horizontalDistance);
    }

    /**
     * 巡航一步：<b>提前看好前方 20 格地形</b>抬升巡航高度，再按目标速度走一步；
     * 走不通就按「候选方向扫描（whiskers）」绕开；所有方向都不通时原地悬停并计数。
     *
     * <p>比参考实现多出来的三件事（都是为了不撞山、不被头顶卡死）：
     * <ol>
     *   <li><b>多采样前视</b>：参考实现只看前方 1 格，山体贴到跟前才抬升，0.45 格/tick 根本来不及；
     *       这里沿航向每 2 格采样到 20 格，一次把巡航高度抬到「前方最高地形 + 24」；</li>
     *   <li><b>头顶净空上限</b>：{@link #reachableCeilingY} 往上扫，把「有效巡航高度」压到飞得到的高度，
     *       免得在洞顶下面一直想往上钻；</li>
     *   <li><b>候选方向扫描</b>：正前方被挡就依次试左右 ±30/±55/±90 度、上下微调，
     *       选最接近原航向且能走的方向；记住上次绕行的一侧，避免左右反复横跳。</li>
     * </ol>
     */
    private static TickResult cruise(ServerLevel level, EntityMaid maid, EntityBroom broom,
                                     DriveData.Data data, Vec3 destination, Vec3 position,
                                     Vec3 horizontal, double horizontalDistance) {
        Vec3 direction = horizontalDistance < 1.0E-4D ? Vec3.ZERO : horizontal.scale(1.0D / horizontalDistance);

        // 1) 提前量：沿航向多采样前方地形，把巡航高度提前抬到「前方最高地形 + 净空」
        if (horizontalDistance > 6.0D && direction.lengthSqr() > 1.0E-8D) {
            int lookaheadTop = highestTerrainAhead(level, position, direction, horizontalDistance);
            if (lookaheadTop != Integer.MIN_VALUE) {
                int required = Math.min(lookaheadTop + Mth.ceil(TRANSPORT_TERRAIN_CLEARANCE),
                        level.getMaxBuildHeight() - 8);
                if (required > data.cruiseY()) {
                    data.cruiseY(required);
                }
            }
        }

        // 2) 头顶净空：被压住时把目标高度压到够得着的范围，否则会一直想往上钻、原地卡死
        double effectiveCruise = Math.min(data.cruiseY(), reachableCeilingY(level, broom, position));

        // 3) 目标速度（先爬高再平飞；接近目标时减速对准）
        FlightMotionPolicy.Motion motion = FlightMotionPolicy.plan(
                horizontalDistance, position.y, effectiveCruise, destination.y);

        Vec3 preferred = position.add(direction.scale(motion.horizontalSpeed()))
                .add(0.0D, motion.verticalSpeed(), 0.0D);
        Vec3 next = canMoveTo(level, broom, preferred)
                ? preferred
                : chooseAvoidance(level, broom, data, position, direction, motion, horizontalDistance);
        if (next == null) {
            // 前后左右上下都被挡住：原地悬停，连续太久就交还控制权（别把整趟代驾卡死在这里）
            broom.setDeltaMovement(Vec3.ZERO);
            int blocked = data.blockedTicks() + 1;
            data.blockedTicks(blocked);
            return blocked > MAX_BLOCKED_TICKS ? TickResult.BLOCKED : TickResult.CONTINUE;
        }
        data.blockedTicks(0);

        BlockPos nextPos = BlockPos.containing(next);
        keepLoaded(level, nextPos, 0, maid.getUUID());
        if (!level.isLoaded(nextPos)) {
            broom.setDeltaMovement(Vec3.ZERO);
            return TickResult.CONTINUE;
        }

        Vec3 movement = next.subtract(position);
        broom.setDeltaMovement(Vec3.ZERO);
        broom.move(MoverType.SELF, movement);
        broom.resetFallDistance();

        // 4) 朝向跟着**实际位移**走（不再是「到目的地的方向」）：绕行、抬升时也头朝前
        faceMovement(broom, maid, movement);

        escapeIfStuck(level, broom, data);
        clampToWorldHeight(level, broom, data);
        return TickResult.CONTINUE;
    }

    /** 沿航向多采样前方地形，返回采样范围内最高的「地表/建筑顶」；一个采样点都没加载时返回 MIN_VALUE。 */
    private static int highestTerrainAhead(ServerLevel level, Vec3 position, Vec3 direction, double horizontalDistance) {
        double reach = Math.min(LOOKAHEAD_DISTANCE, horizontalDistance);
        int top = Integer.MIN_VALUE;
        for (double d = 1.0D; d <= reach; d += LOOKAHEAD_STEP) {
            int x = Mth.floor(position.x + direction.x * d);
            int z = Mth.floor(position.z + direction.z * d);
            if (!level.isLoaded(new BlockPos(x, Mth.floor(position.y), z))) {
                break;
            }
            top = Math.max(top, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z));
        }
        return top;
    }

    /** 从当前位置往上扫，返回扫帚还能升到的最高 y（头顶净空上限）。 */
    private static double reachableCeilingY(ServerLevel level, EntityBroom broom, Vec3 position) {
        double cap = position.y;
        for (double dy = 0.25D; dy <= HEADROOM_PROBE; dy += 0.25D) {
            AABB box = broom.getBoundingBox().move(0.0D, dy, 0.0D);
            if (!level.noCollision(broom, box)) {
                break;
            }
            cap = position.y + dy;
        }
        return cap;
    }

    /**
     * 候选方向扫描（whiskers / 采样式转向）：正前方被挡时，按偏航角由小到大试左右两侧 + 上下微调，
     * 取「最接近原航向、且能走」的那个；记住上次绕行的一侧，避免左右反复横跳。
     *
     * @return 选中的下一位置；全部候选都被挡住返回 null
     */
    @Nullable
    private static Vec3 chooseAvoidance(ServerLevel level, EntityBroom broom, DriveData.Data data,
                                        Vec3 position, Vec3 direction, FlightMotionPolicy.Motion motion,
                                        double horizontalDistance) {
        // 被挡时也要能横向挪一点：纯爬升的水平速度是 0，一被挡就彻底动不了
        double escapeSpeed = Math.min(Math.max(motion.horizontalSpeed(), 0.30D),
                Math.max(0.05D, horizontalDistance));
        double side = data.avoidSide() == 0 ? 1.0D : Math.signum(data.avoidSide());
        double bestScore = Double.NEGATIVE_INFINITY;
        Vec3 best = null;
        double bestSide = side;

        for (double offsetDeg : AVOID_YAW_DEGREES) {
            // 优先试上次绕行的那一侧
            double signedOffset = offsetDeg * side;
            Vec3 dir = rotateY(direction, signedOffset);
            double scale = Math.cos(Math.toRadians(signedOffset));
            double[] verticals = {motion.verticalSpeed(), 0.45D, 0.0D, -0.36D};
            for (double vy : verticals) {
                Vec3 candidate = position.add(dir.scale(escapeSpeed * Math.max(0.25D, scale)))
                        .add(0.0D, vy, 0.0D);
                if (!canMoveTo(level, broom, candidate)) {
                    continue;
                }
                double score = scale * 2.0D                          // 越接近原航向越好
                        - Math.abs(vy - motion.verticalSpeed()) * 1.5D
                        - Math.abs(signedOffset) / 180.0D;            // 绕行角度本身也有代价
                if (score > bestScore) {
                    bestScore = score;
                    best = candidate;
                    bestSide = offsetDeg == 0.0D ? side : Math.signum(offsetDeg) * side;
                }
            }
        }
        if (best != null) {
            data.avoidSide((int) bestSide);
        }
        return best;
    }

    /** 绕 Y 轴旋转一个水平向量。 */
    private static Vec3 rotateY(Vec3 vector, double degrees) {
        if (vector.lengthSqr() < 1.0E-6D) {
            return vector;
        }
        double radians = Math.toRadians(degrees);
        double cos = Math.cos(radians);
        double sin = Math.sin(radians);
        return new Vec3(vector.x * cos - vector.z * sin, vector.y, vector.x * sin + vector.z * cos);
    }

    /**
     * 朝向跟着**实际位移**走，并限制每 tick 的转向角。
     *
     * <p>早先是按「到目的地的水平方向」设朝向：绕行或被顶起时实际位移与这个方向不一致，
     * 看起来就是「扫帚横着平移」。改成按实际位移后，朝向永远和飞行方向一致；
     * 纯垂直移动（水平位移 &lt; 0.02）时保持原朝向，避免原地悬停时乱转。
     */
    private static void faceMovement(EntityBroom broom, EntityMaid maid, Vec3 movement) {
        double horizontalLength = Math.sqrt(movement.x * movement.x + movement.z * movement.z);
        if (horizontalLength < MIN_TURN_MOVEMENT) {
            return;
        }
        float target = (float) (Mth.atan2(movement.z, movement.x) * (180.0D / Math.PI)) - 90.0F;
        float current = broom.getYRot();
        float delta = Mth.wrapDegrees(target - current);
        float yaw = Math.abs(delta) <= MAX_YAW_STEP ? target : current + Math.signum(delta) * MAX_YAW_STEP;
        applyYaw(broom, yaw, true);
        applyYaw(maid, yaw, false);
    }

    /** 设置朝向并同步「上一 tick 朝向」，避免客户端插值产生「背对目标倒着飞」的观感。 */
    private static void applyYaw(net.minecraft.world.entity.LivingEntity entity, float yaw, boolean bodyRot) {
        entity.setYRot(yaw);
        entity.yRotO = yaw;
        entity.setYHeadRot(yaw);
        entity.yHeadRotO = yaw;
        if (bodyRot) {
            entity.setYBodyRot(yaw);
            entity.yBodyRotO = yaw;
        }
    }

    /**
     * 位移预检查：目标位置的扫帚碰撞箱必须空闲。
     *
     * <p><b>刻意只查扫帚本体</b>：扫帚比乘客宽（1.375 vs 0.6），水平净空由扫帚决定；乘客只差在高度
     * （玩家 1.8 高、女仆 1.5 高），而乘客本来就只是坐骑上的挂件（原版 TLM 的扫帚也只按扫帚自身碰撞箱移动）。
     * 早先连乘客碰撞箱一起查，结果头顶只要压着一层方块，所有方向都被判死、扫帚原地卡住。
     * 如果**当前**已经卡进方块里，则允许任何方向的移动（先出来，再由 {@link #escapeIfStuck} 往上顶）。
     */
    private static boolean canMoveTo(ServerLevel level, EntityBroom broom, Vec3 target) {
        Vec3 movement = target.subtract(broom.position());
        AABB targetBox = broom.getBoundingBox().move(movement).inflate(0.05D);
        if (level.noCollision(broom, targetBox)) {
            return true;
        }
        return !level.noCollision(broom, broom.getBoundingBox().deflate(0.01D));
    }

    // ---------------------------------------------------------------- 落地（按用户要求：控制权交还玩家）

    /**
     * 落地：把扫帚停稳在落点上，**乘客继续留在扫帚上**，并立刻关闭自动驾驶、恢复普通物理
     * —— 之后扫帚回到 TLM 原版逻辑，玩家按键就能自己飞/停，按 C 可以下扫帚。
     *
     * <p>这是与参考实现 `land()` 的唯一差异：参考实现会 eject 所有乘客 + `broom.discard()`；
     * 本模组保留玩家放下的扫帚实体，也不主动把人放下。
     */
    private static void land(ServerLevel level, EntityMaid maid, EntityBroom broom, DriveData.Data data,
                            BlockPos landing) {
        double x = landing.getX() + 0.5D;
        double z = landing.getZ() + 0.5D;
        double y = safeStandY(level, broom, x, landing.getY(), z);

        broom.teleportTo(x, y, z);
        restoreVanillaControl(broom);

        data.landed(true);
        MaidDriverMod.LOGGER.info("[Maid Driver] landed at {} (broom y={}, passengers={})",
                landing, y, broom.getPassengers().size());
    }

    /** 找一个能让扫帚完整停下的 y（碰撞箱不与方块相交），最多向上试 3 格。 */
    private static double safeStandY(ServerLevel level, EntityBroom broom, double x, double baseY, double z) {
        double halfWidth = Math.max(0.25D, broom.getBbWidth() * 0.5D);
        double height = Math.max(0.3D, broom.getBbHeight());
        for (int i = 0; i <= 3; i++) {
            double y = baseY + i;
            AABB box = new AABB(x - halfWidth, y, z - halfWidth, x + halfWidth, y + height, z + halfWidth);
            if (level.noCollision(broom, box)) {
                return y;
            }
        }
        return baseY + 3.0D;
    }

    // ---------------------------------------------------------------- 扫帚定位 / 骑乘

    public static void hover(ServerLevel level, EntityMaid maid, DriveData.Data data) {
        EntityBroom broom = findBroom(level, maid, data);
        if (broom != null) {
            broom.setDeltaMovement(Vec3.ZERO);
        } else {
            maid.getNavigation().stop();
        }
    }

    /**
     * 找到这趟代驾用的扫帚：女仆正骑着的 → data 里记录的那架。
     *
     * <p>刻意**不再**退化为「主人附近任意一把扫帚」：新流程里女仆一定和玩家坐在同一架扫帚上，
     * 靠距离猜会把别的扫帚（甚至别人的扫帚）卷进来。
     */
    @Nullable
    public static EntityBroom findBroom(ServerLevel level, EntityMaid maid, DriveData.Data data) {
        if (maid.getVehicle() instanceof EntityBroom mounted) {
            return mounted;
        }
        UUID known = data.broomUuid();
        if (known != null && level.getEntity(known) instanceof EntityBroom recorded && recorded.isAlive()) {
            return recorded;
        }
        return null;
    }

    /** 保证女仆骑在扫帚上、扫帚处于自动驾驶，并在起飞时把扫帚抬离地面。 */
    public static void ensureMounted(EntityMaid maid, EntityBroom broom, DriveData.Data data) {
        if (maid.getVehicle() != broom) {
            maid.startRiding(broom, true);
        }
        // noPhysics = true 对应参考实现 create() 里的 broom.f_19794_ = true：
        // Entity.move() 在 noPhysics 下直接 setPos、跳过碰撞解算。
        // 玩家放在地上的扫帚 AABB 贴地，不设它位移会被碰撞解算吃光（实测「纹丝不动」）。
        broom.noPhysics = true;
        broom.setNoGravity(true);
        // 一次性把扫帚抬离地面（绝不能每 tick 抬：乘客 y 恒等于扫帚 y，会无限上升）。
        // 抬升是必须的：玩家骑乘偏移 -0.35，贴地时乘客碰撞箱埋进下方方块，canOccupy 会一直失败。
        if (!broom.getPersistentData().getBoolean(TAG_LIFTED)) {
            broom.setPos(broom.getX(), broom.getY() + TAKEOFF_LIFT, broom.getZ());
            broom.setDeltaMovement(Vec3.ZERO);
            broom.resetFallDistance();
            broom.getPersistentData().putBoolean(TAG_LIFTED, true);
        }
        broom.getPersistentData().putBoolean(TAG_BROOM, true);
        setAutopilot(broom, true);
        data.broom(broom.getUUID());
    }

    /**
     * 把扫帚交还给玩家：关闭自动驾驶、恢复普通物理、清掉托管标记。
     *
     * <p>乘客（玩家 + 女仆）**留在扫帚上不动**；之后 {@code EntityBroom.travel} 走 TLM 原版分支
     * （玩家第一乘客 + 女仆第二乘客 → {@code PlayerBroomControl}），也就是原版魔理沙扫帚的手感。
     */
    public static void restoreVanillaControl(EntityBroom broom) {
        setAutopilot(broom, false);
        broom.noPhysics = false;
        broom.setDeltaMovement(Vec3.ZERO);
        broom.resetFallDistance();
        CompoundTag tag = broom.getPersistentData();
        tag.remove(TAG_BROOM);
        tag.remove(TAG_LIFTED);
        tag.remove(TAG_ESCAPE);
    }

    /** 结束这趟代驾：女仆下扫帚（空中先安全落地）、扫帚恢复普通实体。 */
    public static void release(ServerLevel level, EntityMaid maid, DriveData.Data data) {
        EntityBroom broom = findBroom(level, maid, data);
        if (broom != null) {
            // 女仆还在空中时，先把她放到附近安全地面再下坐骑（避免高空坠落）
            if (maid.isPassenger() && level.isLoaded(maid.blockPosition())
                    && maid.getY() > level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                            Mth.floor(maid.getX()), Mth.floor(maid.getZ())) + 2.0D) {
                BlockPos safe = FlightStandLocator.findLanding(level, maid.blockPosition(), 8);
                if (safe != null) {
                    maid.teleportTo(safe.getX() + 0.5D, safe.getY(), safe.getZ() + 0.5D);
                }
            }
            restoreVanillaControl(broom);
            if (maid.getVehicle() == broom) {
                maid.stopRiding();
            }
        }
        data.broom(null);
        data.landed(false);
        data.landing(null);
    }

    // ---------------------------------------------------------------- 保险（本场景特有）

    /** 扫帚是否嵌在方块里。 */
    public static boolean isEmbedded(ServerLevel level, EntityBroom broom) {
        return !level.noCollision(broom, broom.getBoundingBox().deflate(0.01D));
    }

    /**
     * 脱困：卡进方块/液体时竖直上浮。
     * 三个约束（参考实现没有这段，是我们「用玩家扫帚」场景的补充保险）：
     * 只在区块已加载时判断（未加载区块 noCollision 恒 false，会误判并无限上升）、
     * 连续次数上限、世界高度硬边界。
     */
    private static void escapeIfStuck(ServerLevel level, EntityBroom broom, DriveData.Data data) {
        BlockPos here = broom.blockPosition();
        if (level.isLoaded(here) && stuckInBlockOrLiquid(level, broom)) {
            int escapes = broom.getPersistentData().getInt(TAG_ESCAPE);
            if (escapes < MAX_ESCAPE_STEPS) {
                broom.setPos(broom.getX(), broom.getY() + ESCAPE_RISE, broom.getZ());
                broom.getPersistentData().putInt(TAG_ESCAPE, escapes + 1);
                data.cruiseY(Math.max(data.cruiseY(), Mth.ceil(broom.getY()) + 2));
            }
        } else {
            broom.getPersistentData().remove(TAG_ESCAPE);
        }
    }

    private static boolean stuckInBlockOrLiquid(ServerLevel level, EntityBroom broom) {
        BlockPos pos = broom.blockPosition();
        if (!level.getFluidState(pos).isEmpty() || !level.getFluidState(pos.above()).isEmpty()) {
            return true;
        }
        return !level.noCollision(broom, broom.getBoundingBox().deflate(0.05D));
    }

    private static void clampToWorldHeight(ServerLevel level, EntityBroom broom, DriveData.Data data) {
        double maxY = level.getMaxBuildHeight() - 2.0D;
        if (broom.getY() > maxY) {
            broom.setPos(broom.getX(), maxY, broom.getZ());
            data.cruiseY(Mth.ceil(maxY) - 2);
            broom.getPersistentData().remove(TAG_ESCAPE);
        } else if (broom.getY() < level.getMinBuildHeight() + 1.0D) {
            broom.setPos(broom.getX(), level.getMinBuildHeight() + 1.0D, broom.getZ());
            broom.getPersistentData().remove(TAG_ESCAPE);
        }
    }

    // ---------------------------------------------------------------- 工具

    public static void resetSearchBudget() {
        // 参考实现没有独立的搜索预算；保留空实现供上层调用（状态由 Data 里的窗口推进管理）
    }

    /** 预加载某片区域（目的地落点预检用）。 */
    public static void preloadArea(ServerLevel level, BlockPos center, int radius, UUID owner) {
        keepLandingAreaLoaded(level, center, radius, owner);
    }

    private static boolean withinHorizontalRadius(BlockPos position, BlockPos target, int radius) {
        long dx = (long) position.getX() - (long) target.getX();
        long dz = (long) position.getZ() - (long) target.getZ();
        return dx * dx + dz * dz <= (long) radius * (long) radius;
    }

    private static void clearWarning(EntityMaid maid) {
        DriveData.Data data = DriveData.get(maid);
        if (data.warningSent()) {
            data.warningSent(false);
            DriveData.set(maid, data);
        }
    }

    private static void keepLoaded(ServerLevel level, BlockPos position, int chunkRadius, UUID owner) {
        level.getChunkSource().addRegionTicket(FLIGHT_TICKET, new ChunkPos(position),
                Math.max(0, chunkRadius) + 2, owner);
    }

    private static void keepLandingAreaLoaded(ServerLevel level, BlockPos position, int radius, UUID owner) {
        int chunkRadius = Math.max(1, Mth.ceil(radius / 16.0D));
        keepLoaded(level, position, chunkRadius, owner);
    }
}