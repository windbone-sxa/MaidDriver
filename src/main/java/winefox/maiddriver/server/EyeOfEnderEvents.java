package winefox.maiddriver.server;

import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.annotation.Nullable;
import net.minecraft.network.chat.Component;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.EyeOfEnder;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import winefox.maiddriver.MaidDriverMod;

/**
 * 原版末影之眼入口。
 *
 * <p>末影之眼只会指向要塞的方向（没有精确坐标），所以这里取「扔出位置」和「末影之眼停下的位置」
 * 的水平连线，把目的地设在连线方向 {@link #DISTANCE} 格之外，再交给现成的导航逻辑。
 *
 * <p>实现上不碰末影之眼的私有字段：实体加入世界时记下生成位置，服务端每个 tick 更新它最后的位置，
 * 实体从世界移除（{@code discard()}）时按最后位置结算。
 */
public final class EyeOfEnderEvents {
    /** 连线短于这个距离说明末影之眼没飞出去（原地消失），不采信。 */
    private static final double MIN_TRAVEL = 4.0D;
    /** 目的地延伸距离：约等于「朝末影之眼指的方向一直飞」，超出世界边界也没关系。 */
    private static final int DISTANCE = 100_000;
    /** 兜底：末影之眼正常 80 tick 内消失，超过这个 tick 数还活着就放弃跟踪。 */
    private static final int MAX_AGE = 400;

    private static final Map<UUID, Tracked> TRACKED = new ConcurrentHashMap<>();

    private EyeOfEnderEvents() {
    }

    /** 一只正在跟踪的末影之眼。 */
    private static final class Tracked {
        private final ServerLevel level;
        private final UUID playerId;
        private final UUID eyeId;
        private final Vec3 spawn;
        /** 扔出时是否让扫帚进入了跟随；玩家中途停止导航的话，消失后就不再改目的地。 */
        private final boolean following;
        private Vec3 last;
        private int age;

        private Tracked(ServerLevel level, UUID playerId, UUID eyeId, Vec3 spawn, boolean following) {
            this.level = level;
            this.playerId = playerId;
            this.eyeId = eyeId;
            this.spawn = spawn;
            this.following = following;
            this.last = spawn;
        }
    }

    @SubscribeEvent
    public static void onEntityJoin(EntityJoinLevelEvent event) {
        if (event.loadedFromDisk()) {
            return;
        }
        if (!(event.getEntity() instanceof EyeOfEnder eye) || !(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        // 末影之眼生成在扔它的玩家眼睛高度，最近的玩家就是扔的人。
        Player nearest = level.getNearestPlayer(eye.getX(), eye.getY(), eye.getZ(), 8.0D, false);
        if (!(nearest instanceof ServerPlayer player)) {
            return;
        }
        // 正在代驾就先去末影之眼下方等玩家回收，回收后再按方向继续飞。
        boolean following = MaidTransportService.beginFollow(player, eye.getUUID());
        TRACKED.put(eye.getUUID(), new Tracked(level, player.getUUID(), eye.getUUID(), eye.position(), following));
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || TRACKED.isEmpty()) {
            return;
        }
        Iterator<Map.Entry<UUID, Tracked>> iterator = TRACKED.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, Tracked> entry = iterator.next();
            Tracked tracked = entry.getValue();
            Entity entity = tracked.level.getEntity(entry.getKey());
            if (entity instanceof EyeOfEnder eye && !eye.isRemoved()) {
                if (++tracked.age > MAX_AGE) {
                    iterator.remove();
                } else {
                    tracked.last = eye.position();
                }
                continue;
            }
            iterator.remove();
            settle(tracked);
        }
    }

    /** 把「起点→终点」的水平连线延伸 {@code distance} 格，返回目的地的 X/Z（越界返回 {@code null}）。 */
    @Nullable
    public static int[] extendDirection(double spawnX, double spawnZ, double endX, double endZ, double distance) {
        double dx = endX - spawnX;
        double dz = endZ - spawnZ;
        double travel = Math.sqrt(dx * dx + dz * dz);
        if (travel < MIN_TRAVEL) {
            return null;
        }
        return new int[]{
                Mth.floor(spawnX + dx / travel * distance),
                Mth.floor(spawnZ + dz / travel * distance)
        };
    }

    private static void settle(Tracked tracked) {
        MinecraftServer server = tracked.level.getServer();
        if (server == null) {
            return;
        }
        ServerPlayer player = server.getPlayerList().getPlayer(tracked.playerId);
        if (player == null || player.level() != tracked.level) {
            return;
        }
        // 扔眼时进入了跟随、但跟随已被玩家中断（按 Shift 停止、下扫帚、改目的地）：
        // 这次末影之眼不该再把目的地改回去。
        if (tracked.following && !MaidTransportService.isFollowing(player, tracked.eyeId)) {
            return;
        }
        int[] target = extendDirection(tracked.spawn.x, tracked.spawn.z, tracked.last.x, tracked.last.z, DISTANCE);
        if (target == null) {
            return;
        }
        int x = target[0];
        int z = target[1];
        // 正在跟随这颗眼：先记下方向，由代驾流程悬停等掉落之后再真正设目的地。
        if (tracked.following && MaidTransportService.queueEyeDestination(player,
                new BlockPos(x, player.getBlockY(), z))) {
            MaidDriverMod.LOGGER.debug("[Maid Driver] {} queued eye destination ({}, {})",
                    player.getGameProfile().getName(), x, z);
            return;
        }
        player.displayClientMessage(Component.translatable("message.maid_driver.eye_direction"), false);
        ServerDestinations.setDestination(player, tracked.level.dimension().location(),
                x, -1.0D, z, Component.translatable("message.maid_driver.eye_label").getString());
        MaidDriverMod.LOGGER.debug("[Maid Driver] {} set destination from eye of ender: {} -> ({}), target ({}, {})",
                player.getGameProfile().getName(), tracked.spawn, tracked.last, x, z);
    }
}