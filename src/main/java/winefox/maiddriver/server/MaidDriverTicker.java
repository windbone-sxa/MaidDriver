package winefox.maiddriver.server;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import winefox.maiddriver.MaidDriverMod;

/**
 * 代驾流程的每 tick 驱动。
 *
 * <p>用 {@link EntityTickEvent.Post} 而不是 {@code ServerTickEvent} + 遍历全实体：
 * NeoForge 是按实体逐个派发这个事件的，天然只处理「每个女仆」，没有遍历开销
 * （参考实现 maid_storage_manager_extension 也是这么驱动的）。
 * 非代驾中的女仆会在 {@link MaidTransportService#tick} 里第一行就返回。
 */
@EventBusSubscriber(modid = MaidDriverMod.MOD_ID)
public final class MaidDriverTicker {

    private MaidDriverTicker() {
    }

    @SubscribeEvent
    public static void onEntityTick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof EntityMaid maid)) {
            return;
        }
        if (!(maid.level() instanceof ServerLevel level) || !maid.isAlive()) {
            return;
        }
        try {
            MaidTransportService.tick(level, maid);
        } catch (Throwable t) {
            MaidDriverMod.LOGGER.error("[Maid Driver] transport tick failed for {}", maid.getUUID(), t);
        }
    }
}