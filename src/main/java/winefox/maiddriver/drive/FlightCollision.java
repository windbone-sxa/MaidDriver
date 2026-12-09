package winefox.maiddriver.drive;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/** 完整扫帚碰撞箱的连续位移检查；未加载区块不能当空气。 */
final class FlightCollision {
    enum Result { CLEAR, BLOCKED, UNLOADED }

    private final ServerLevel level;
    private final Entity broom;
    private final AABB body;
    private final double broomBottom;
    private static final Predicate<BlockState> LAVA_STATE = state -> state.getFluidState().is(FluidTags.LAVA);
    // 缓存寿命仅一趟 tick 内的碰撞探测，流体变化会在下一 tick 重新读到。
    private Map<LevelChunkSection, Boolean> lavaSections;

    FlightCollision(ServerLevel level, Entity broom) {
        this.level = level;
        this.broom = broom;
        AABB box = broom.getBoundingBox();
        // 座位左右各偏 0.35 格；预留载客头部空间，不缩小扫帚碰撞箱。
        broomBottom = box.minY;
        double bottom = box.minY;
        double top = box.maxY;
        double halfWidth = Math.max(box.getXsize(), box.getZsize()) * 0.5;
        for (Entity passenger : broom.getPassengers()) {
            // 1.21 起改用世界坐标的乘客骑乘位置（旧版是「实体 Y + 两个偏移」）
            double feet = broom.getPassengerRidingPosition(passenger).y;
            bottom = Math.min(bottom, feet);
            top = Math.max(top, feet + passenger.getBbHeight());
            halfWidth = Math.max(halfWidth, 0.35 + passenger.getBbWidth() * 0.5);
        }
        body = new AABB(broom.getX() - halfWidth, bottom, broom.getZ() - halfWidth,
                broom.getX() + halfWidth, top, broom.getZ() + halfWidth);
    }

    double lowestY() { return level.getMinBuildHeight() + 1.0 + (broom.getY() - body.minY); }
    double highestY() { return level.getMaxBuildHeight() - (body.maxY - broom.getY()); }

    Result test(Vec3 offset, Vec3 motion) {
        AABB start = body.move(offset);
        AABB swept = start.expandTowards(motion);
        var border = level.getWorldBorder();
        if (swept.minY < level.getMinBuildHeight() + 1.0 || swept.maxY > level.getMaxBuildHeight()
                || swept.minX < border.getMinX() || swept.maxX > border.getMaxX()
                || swept.minZ < border.getMinZ() || swept.maxZ > border.getMaxZ()) {
            return Result.BLOCKED;
        }
        // 原版 BlockCollisions 会枚举扫掠区域外一圈方块，连同该圈一起预检。
        if (!loaded(level, swept.inflate(1.000001))) {
            return Result.UNLOADED;
        }
        for (VoxelShape shape : level.getBlockCollisions(broom, swept)) {
            if (shape == null || shape.isEmpty()) {
                continue;
            }
            if (motion.lengthSqr() < 1.0E-12) {
                return Result.BLOCKED;
            }
            for (AABB obstacle : shape.toAabbs()) {
                // 原版座位可能让乘客的脚在起飞前已经贴进地面。只允许竖直离开这个既有重叠，
                // 不允许平移，不忽略任何能碰到扫帚本体或头部的障碍。
                if (offset.lengthSqr() < 1.0E-12 && motion.y > 0 && motion.horizontalDistanceSqr() < 1.0E-12
                        && obstacle.maxY <= broomBottom + 1.0E-7 && start.intersects(obstacle)) continue;
                if (intersectsDuringMove(start, motion, obstacle)) return Result.BLOCKED;
            }
        }
        return crossesLava(start, swept, motion) ? Result.BLOCKED : Result.CLEAR;
    }

    private boolean crossesLava(AABB start, AABB swept, Vec3 motion) {
        int minX = Mth.floor(swept.minX), maxX = Mth.floor(Math.nextDown(swept.maxX));
        int minY = Mth.floor(swept.minY), maxY = Mth.floor(Math.nextDown(swept.maxY));
        int minZ = Mth.floor(swept.minZ), maxZ = Mth.floor(Math.nextDown(swept.maxZ));
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                var chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) return true; // 保守拒绝，不查询或加载缺失区块。
                for (int sy = minY >> 4; sy <= maxY >> 4; sy++) {
                    LevelChunkSection section = chunk.getSection(chunk.getSectionIndexFromSectionY(sy));
                    if (section.hasOnlyAir()) continue;
                    if (lavaSections == null) lavaSections = new HashMap<>();
                    if (!lavaSections.computeIfAbsent(section, current -> current.maybeHas(LAVA_STATE))) continue;
                    for (int y = Math.max(minY, sy << 4); y <= Math.min(maxY, (sy << 4) + 15); y++) {
                        for (int z = Math.max(minZ, cz << 4); z <= Math.min(maxZ, (cz << 4) + 15); z++) {
                            for (int x = Math.max(minX, cx << 4); x <= Math.min(maxX, (cx << 4) + 15); x++) {
                                if (section.getFluidState(x & 15, y & 15, z & 15).is(FluidTags.LAVA)
                                        && intersectsLavaCell(start, motion, x, y, z)) return true;
                            }
                        }
                    }
                }
            }
        }
        return false;
    }

    /** 流动岩浆没有实体碰撞形状；按整格危险区处理，给不规则流柱留净空。 */
    static boolean intersectsLavaCell(AABB body, Vec3 motion, int x, int y, int z) {
        return intersectsDuringMove(body, motion, new AABB(x, y, z, x + 1, y + 1, z + 1));
    }

    static boolean loaded(ServerLevel level, AABB box) {
        int maxX = Mth.floor(box.maxX) >> 4;
        int maxZ = Mth.floor(box.maxZ) >> 4;
        for (int x = Mth.floor(box.minX) >> 4; x <= maxX; x++) {
            for (int z = Mth.floor(box.minZ) >> 4; z <= maxZ; z++) {
                if (level.getChunkSource().getChunkNow(x, z) == null) {
                    return false;
                }
            }
        }
        return true;
    }

    /** 求三轴严格重叠的时间区间；仅贴面、贴边不算进入障碍。 */
    static boolean intersectsDuringMove(AABB box, Vec3 motion, AABB obstacle) {
        double entry = 0.0, exit = 1.0;
        for (int axis = 0; axis < 3; axis++) {
            double speed = axis == 0 ? motion.x : axis == 1 ? motion.y : motion.z;
            double min = axis == 0 ? box.minX : axis == 1 ? box.minY : box.minZ;
            double max = axis == 0 ? box.maxX : axis == 1 ? box.maxY : box.maxZ;
            double wallMin = axis == 0 ? obstacle.minX : axis == 1 ? obstacle.minY : obstacle.minZ;
            double wallMax = axis == 0 ? obstacle.maxX : axis == 1 ? obstacle.maxY : obstacle.maxZ;
            if (Math.abs(speed) < 1.0E-10) {
                if (max <= wallMin || min >= wallMax) return false;
                continue;
            }
            double a = (wallMin - max) / speed;
            double b = (wallMax - min) / speed;
            entry = Math.max(entry, Math.min(a, b));
            exit = Math.min(exit, Math.max(a, b));
            if (entry >= exit) return false;
        }
        return true;
    }
}
