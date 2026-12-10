package winefox.maiddriver.server;

import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import winefox.maiddriver.MaidDriverMod;

/**
 * 记录玩家最近一次死亡点，供 {@code /maiddriver death} 导航回去。
 *
 * <p>坐标写在玩家实体的持久数据里（{@link Player#getPersistentData()}）。玩家死亡后重生是
 * **新实体**，持久数据不会自动带过去，所以还要监听 {@link PlayerEvent.Clone} 手动复制一份。
 *
 * <p>只记最近一次，带维度。跨维度时不自动传送——导航只在本维度内生效，
 * 命令会提示死亡点在哪个维度。
 */
@EventBusSubscriber(modid = MaidDriverMod.MOD_ID)
public final class DeathPointEvents {
    private static final String TAG_POS = "maid_driver_death_pos";
    private static final String TAG_DIM = "maid_driver_death_dim";

    private DeathPointEvents() {
    }

    /** 一次死亡点记录。 */
    public record DeathPoint(ResourceLocation dimension, int x, int y, int z) {
    }

    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        CompoundTag data = player.getPersistentData();
        data.putLong(TAG_POS, player.blockPosition().asLong());
        data.putString(TAG_DIM, player.level().dimension().location().toString());
    }

    /** 重生会把实体换掉，这里把死亡点从旧实体搬到新实体。 */
    @SubscribeEvent
    public static void onClone(PlayerEvent.Clone event) {
        if (!event.isWasDeath()) {
            return;
        }
        CompoundTag from = event.getOriginal().getPersistentData();
        if (!from.contains(TAG_POS, Tag.TAG_LONG)) {
            return;
        }
        CompoundTag to = event.getEntity().getPersistentData();
        to.putLong(TAG_POS, from.getLong(TAG_POS));
        to.putString(TAG_DIM, from.getString(TAG_DIM));
    }

    /** 读最近一次死亡点；没有记录返回 {@code null}。 */
    @Nullable
    public static DeathPoint last(Player player) {
        CompoundTag data = player.getPersistentData();
        if (!data.contains(TAG_POS, Tag.TAG_LONG)) {
            return null;
        }
        BlockPos pos = BlockPos.of(data.getLong(TAG_POS));
        ResourceLocation dimension = ResourceLocation.tryParse(data.getString(TAG_DIM));
        if (dimension == null) {
            return null;
        }
        return new DeathPoint(dimension, pos.getX(), pos.getY(), pos.getZ());
    }
}