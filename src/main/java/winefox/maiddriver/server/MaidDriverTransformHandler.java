package winefox.maiddriver.server;

import com.github.tartaricacid.touhoulittlemaid.api.event.MaidAndItemTransformEvent;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityBroom;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import winefox.maiddriver.MaidDriverMod;
import winefox.maiddriver.drive.MaidFlightService;
import winefox.maiddriver.task.DriveData;

/**
 * 魂符（{@code touhou_little_maid:smart_slab}）等「把女仆收成物品再放出」的流程。
 *
 * <p>两个必须处理的点：
 * <ol>
 *   <li>收起时如果正在代驾：先结束这趟（女仆下扫帚、扫帚关自动驾驶），
 *       否则物品里会带 {@code RootVehicle}（骑乘状态）和半截任务数据，放出来时状态错乱；</li>
 *   <li>放出/收起时把物品 NBT 里我们的任务数据抹掉，放出来的女仆就在原地待命。</li>
 * </ol>
 * 另外 {@code DriveData.readSaveData} 永不返回 null（TLM 用 {@code Optional.of(...)} 存值，
 * 返回 null 会 NPE 并中断实体加载，女仆会「消失」）。
 */
@Mod.EventBusSubscriber(modid = MaidDriverMod.MOD_ID)
public final class MaidDriverTransformHandler {
    private static final String TAG_TASK_DATA_MAPS = "MaidTaskDataMaps";

    private MaidDriverTransformHandler() {
    }

    /** 收进物品：结束代驾、下扫帚，并抹掉物品里的代驾数据。 */
    @SubscribeEvent
    public static void onMaidToItem(MaidAndItemTransformEvent.ToItem event) {
        try {
            EntityMaid maid = event.getMaid();
            if (maid == null) {
                return;
            }
            DriveData.Data data = DriveData.get(maid);
            if (maid.level() instanceof ServerLevel level) {
                MaidFlightService.release(level, maid, data);
            }
            data.finishTrip();
            DriveData.set(maid, data);
            Entity vehicle = maid.getVehicle();
            if (vehicle instanceof EntityBroom) {
                maid.stopRiding();
            }
            removeOurData(event.getData());
        } catch (Throwable t) {
            MaidDriverMod.LOGGER.warn("[Maid Driver] failed to clean up before storing maid", t);
        }
    }

    /** 从物品放出：先删掉物品 NBT 里的代驾数据，放出来就在原地待命。 */
    @SubscribeEvent
    public static void onMaidFromItem(MaidAndItemTransformEvent.ToMaid event) {
        try {
            removeOurData(event.getData());
        } catch (Throwable t) {
            MaidDriverMod.LOGGER.warn("[Maid Driver] failed to clean up before spawning maid", t);
        }
    }

    private static void removeOurData(CompoundTag data) {
        if (data == null || !data.contains(TAG_TASK_DATA_MAPS, 10)) {
            return;
        }
        CompoundTag taskData = data.getCompound(TAG_TASK_DATA_MAPS);
        taskData.remove(DriveData.LOCATION.toString());
    }
}