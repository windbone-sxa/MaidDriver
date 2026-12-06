package winefox.maiddriver.server;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import winefox.maiddriver.MaidDriverMod;

/**
 * 客户端目的地（Xaero 右键 / 指南针按钮 / 命令）在服务端的落地点：
 * 选一只「代驾」女仆，把目的地记到它身上。
 *
 * <p>设定目的地**不要求玩家已经骑上扫帚**：目的地会先排队（WAITING_BOARD），
 * 等玩家放下扫帚、骑上去、女仆自动坐上来之后，导航立刻开始。
 */
public final class ServerDestinations {

    private ServerDestinations() {
    }

    public static void setDestination(@Nullable ServerPlayer player, ResourceLocation dimension,
                                      double x, double y, double z, String name) {
        if (player == null) {
            return;
        }
        if (!player.level().dimension().location().equals(dimension)) {
            player.displayClientMessage(Component.translatable("message.winefox_maid_driver.wrong_dimension"), true);
            return;
        }
        EntityMaid maid = MaidTransportService.findMaidForPlayer(player.serverLevel(), player);
        if (maid == null) {
            player.displayClientMessage(Component.translatable("message.winefox_maid_driver.no_maid"), true);
            return;
        }
        int blockX = Mth.floor(x);
        int blockZ = Mth.floor(z);
        int blockY = (int) Math.floor(normalizeY(player, dimension, y));
        BlockPos destination = new BlockPos(blockX, blockY, blockZ);
        String label = name == null || name.isEmpty() ? String.format("(%d, %d, %d)", blockX, blockY, blockZ) : name;
        MaidTransportService.PlanResult result = MaidTransportService.planDestination(player, maid, destination);
        switch (result) {
            case STARTED -> player.displayClientMessage(
                    Component.translatable("message.winefox_maid_driver.started", label), true);
            case QUEUED -> player.displayClientMessage(
                    Component.translatable("message.winefox_maid_driver.queued", label), true);
            case UPDATED -> player.displayClientMessage(
                    Component.translatable("message.winefox_maid_driver.destination_updated"), true);
            case BUSY -> player.displayClientMessage(
                    Component.translatable("message.winefox_maid_driver.busy"), true);
            case WRONG_DIMENSION -> player.displayClientMessage(
                    Component.translatable("message.winefox_maid_driver.wrong_dimension"), true);
        }
        MaidDriverMod.LOGGER.info("[Maid Driver] {} -> destination {} for maid {} ({})",
                player.getGameProfile().getName(), destination, maid.getUUID(), result);
    }

    public static void clearDestination(@Nullable ServerPlayer player) {
        if (player == null) {
            return;
        }
        MaidTransportService.cancel(player);
    }

    /**
     * 归一化高度。
     *
     * <p>指南针搜索只有 X/Z（物品 NBT 里没有 FoundY）；世界地图的右键坐标也可能是 32767
     * （Xaero 表示「没有高度信息」的哨兵）。客户端统一用负数当哨兵传过来，
     * 这里按「玩家当前高度」补一个估值，真正的落点高度由
     * {@code FlightStandLocator.surfaceAnchor} 按目标处地表重算。
     */
    private static double normalizeY(ServerPlayer player, ResourceLocation dimension, double y) {
        if (y >= 0.0D && y < 32767.0D) {
            return y;
        }
        return Math.min(player.getY(), 120.0D);
    }
}
