package winefox.maiddriver.drive;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.IntBinaryOperator;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;

/**
 * 起飞点 / 落点选择：只在「能站住且露天」的位置落地。
 *
 * <p><b>逐字移植</b>自 maid_storage_manager_extension 的 {@code CourierFlightStandLocator} 与
 * {@code CourierFlightPointSelector}（MIT，作者 hzbj），判定条件一致：
 * <ul>
 *   <li>候选点所在区块已加载；</li>
 *   <li>世界边界内、**能看到天空**（露天地表，避免落进洞穴/矿洞）、不是危险方块；</li>
 *   <li>以该点为中心的 5×5 范围，每格下方都是完整实心（`isSolidRender`）且无液体，
 *       上方 0–12 格全部为空；</li>
 *   <li>起飞点还要女仆能寻路到达。</li>
 * </ul>
 */
public final class FlightStandLocator {
    /** 落点搜索内半径。 */
    public static final int LANDING_MIN_RADIUS = 4;
    /** 安全柱高度。 */
    private static final int VERTICAL_CLEARANCE = 12;
    /** 安全柱水平半径。 */
    private static final int HORIZONTAL_CLEARANCE_RADIUS = 2;

    private FlightStandLocator() {
    }

    @Nullable
    public static BlockPos findTakeoff(ServerLevel level, EntityMaid maid, int searchRadius) {
        BlockPos anchor = maid.blockPosition();
        return select(anchor, candidates(level, anchor, 0, searchRadius),
                level::isLoaded,
                pos -> hasSafeVerticalColumn(level, pos),
                pos -> reachable(maid, pos),
                0);
    }

    @Nullable
    public static BlockPos findLanding(ServerLevel level, BlockPos target, int searchRadius) {
        return findLanding(level, target, LANDING_MIN_RADIUS, searchRadius, 0);
    }

    @Nullable
    public static BlockPos findLanding(ServerLevel level, BlockPos target, int minRadius, int maxRadius,
                                       int rejectedCandidates) {
        return select(target, candidates(level, target, minRadius, maxRadius),
                level::isLoaded,
                pos -> hasSafeVerticalColumn(level, pos),
                pos -> true,
                rejectedCandidates);
    }

    /** 安全柱：露天、5×5 每格下方实心无液体、上方 12 格空。 */
    public static boolean hasSafeVerticalColumn(ServerLevel level, BlockPos standPos) {
        if (!footprintLoaded(level, standPos)) {
            return false;
        }
        if (!level.getWorldBorder().isWithinBounds(standPos)
                || !isSafePos(level, standPos)
                || !level.canSeeSky(standPos)) {
            // canSeeSky：必须是露天地表 —— 否则会落进洞穴/矿洞/树冠下（实测「卡到地里」的成因之一）
            return false;
        }
        for (int dx = -HORIZONTAL_CLEARANCE_RADIUS; dx <= HORIZONTAL_CLEARANCE_RADIUS; dx++) {
            for (int dz = -HORIZONTAL_CLEARANCE_RADIUS; dz <= HORIZONTAL_CLEARANCE_RADIUS; dz++) {
                BlockPos supportPos = standPos.offset(dx, -1, dz);
                BlockState support = level.getBlockState(supportPos);
                if (!support.getFluidState().isEmpty() || !support.isSolidRender(level, supportPos)) {
                    return false;
                }
                for (int dy = 0; dy <= VERTICAL_CLEARANCE; dy++) {
                    if (!isEmpty(level, standPos.offset(dx, dy, dz))) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    public static boolean searchAreaLoaded(ServerLevel level, BlockPos target, int radius) {
        int value = Math.max(0, radius);
        return level.isLoaded(target.offset(-value, 0, -value))
                && level.isLoaded(target.offset(-value, 0, value))
                && level.isLoaded(target.offset(value, 0, -value))
                && level.isLoaded(target.offset(value, 0, value))
                && level.isLoaded(target.offset(-value, 0, 0))
                && level.isLoaded(target.offset(value, 0, 0))
                && level.isLoaded(target.offset(0, 0, -value))
                && level.isLoaded(target.offset(0, 0, value));
    }

    /**
     * 等价于 maid_storage_manager 的 {@code PosUtil.isSafePos}（我们没这个依赖，按语义实现）：
     * 位置不能是岩浆/火/营火/甜浆果丛/仙人掌/粉雪/水等危险或不可站的方块。
     */
    private static boolean isSafePos(ServerLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (!state.getFluidState().isEmpty() && state.getFluidState().is(FluidTags.LAVA)) {
            return false;
        }
        return !state.is(BlockTags.FIRE)
                && !state.is(BlockTags.CAMPFIRES)
                && !state.is(Blocks.CACTUS)
                && !state.is(Blocks.SWEET_BERRY_BUSH)
                && !state.is(Blocks.POWDER_SNOW)
                && !state.is(Blocks.MAGMA_BLOCK)
                && !state.is(Blocks.LAVA);
    }

    /** 把任意坐标归一化成「该处地表」的锚点（区块未加载时退回给定高度）。 */
    public static BlockPos surfaceAnchor(ServerLevel level, BlockPos requested, int fallbackY) {
        int x = requested.getX();
        int z = requested.getZ();
        int y = level.hasChunk(x >> 4, z >> 4)
                ? level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z)
                : net.minecraft.util.Mth.clamp(fallbackY, level.getMinBuildHeight() + 1, level.getMaxBuildHeight() - 2);
        return new BlockPos(x, y, z);
    }

    private static boolean isEmpty(ServerLevel level, BlockPos position) {
        return level.getBlockState(position).getCollisionShape(level, position).isEmpty()
                && level.getFluidState(position).isEmpty();
    }

    private static boolean footprintLoaded(ServerLevel level, BlockPos standPos) {
        return level.isLoaded(standPos.offset(-HORIZONTAL_CLEARANCE_RADIUS, 0, -HORIZONTAL_CLEARANCE_RADIUS))
                && level.isLoaded(standPos.offset(-HORIZONTAL_CLEARANCE_RADIUS, 0, HORIZONTAL_CLEARANCE_RADIUS))
                && level.isLoaded(standPos.offset(HORIZONTAL_CLEARANCE_RADIUS, 0, -HORIZONTAL_CLEARANCE_RADIUS))
                && level.isLoaded(standPos.offset(HORIZONTAL_CLEARANCE_RADIUS, 0, HORIZONTAL_CLEARANCE_RADIUS));
    }

    private static List<BlockPos> candidates(ServerLevel level, BlockPos anchor, int minRadius, int maxRadius) {
        return surfaceCandidates(anchor, minRadius, maxRadius, (x, z) -> {
            BlockPos probe = new BlockPos(x, anchor.getY(), z);
            return !level.isLoaded(probe) ? level.getMinBuildHeight()
                    : level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        });
    }

    private static List<BlockPos> surfaceCandidates(BlockPos anchor, int minRadius, int maxRadius,
                                                    IntBinaryOperator surfaceHeight) {
        int minimum = Math.max(0, minRadius);
        int maximum = Math.max(minimum, maxRadius);
        int minSquared = minimum * minimum;
        int maxSquared = maximum * maximum;
        List<BlockPos> result = new ArrayList<>();
        for (int dx = -maximum; dx <= maximum; dx++) {
            for (int dz = -maximum; dz <= maximum; dz++) {
                int horizontalSquared = dx * dx + dz * dz;
                if (horizontalSquared >= minSquared && horizontalSquared <= maxSquared) {
                    int x = anchor.getX() + dx;
                    int z = anchor.getZ() + dz;
                    result.add(new BlockPos(x, surfaceHeight.applyAsInt(x, z), z));
                }
            }
        }
        return result;
    }

    @Nullable
    private static BlockPos select(BlockPos anchor, List<BlockPos> candidates,
                                   java.util.function.Predicate<BlockPos> isLoaded,
                                   java.util.function.Predicate<BlockPos> hasSafeClearance,
                                   java.util.function.Predicate<BlockPos> isReachable,
                                   int skipSafeCandidates) {
        return candidates.stream()
                .filter(java.util.Objects::nonNull)
                .filter(isLoaded)
                .sorted(Comparator.<BlockPos>comparingDouble(pos -> pos.distSqr(anchor)).thenComparingLong(BlockPos::asLong))
                .filter(hasSafeClearance)
                .filter(isReachable)
                .skip(Math.max(0, skipSafeCandidates))
                .findFirst()
                .orElse(null);
    }

    private static boolean reachable(EntityMaid maid, BlockPos position) {
        if (maid.distanceToSqr(Vec3.atCenterOf(position)) <= 2.25D) {
            return true;
        }
        Path path = maid.getNavigation().createPath(position, 0);
        return path != null && path.canReach();
    }
}