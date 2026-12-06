package winefox.maiddriver;

import com.github.tartaricacid.touhoulittlemaid.api.ILittleMaid;
import com.github.tartaricacid.touhoulittlemaid.api.LittleMaidExtension;
import com.github.tartaricacid.touhoulittlemaid.entity.data.TaskDataRegister;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;
import winefox.maiddriver.task.DriveData;
import winefox.maiddriver.task.TaskDrive;

/**
 * 车万女仆扩展入口。
 *
 * <p>TLM 用 {@code AnnotatedInstanceUtil} 扫描所有模组里带 {@link LittleMaidExtension} 注解的类，
 * 反射实例化后调用 {@link ILittleMaid} 的各个注册回调。这里注册：
 * <ul>
 *   <li>{@link #addMaidTask}：新增「代驾」工作（{@link TaskDrive}）；</li>
 *   <li>{@link #registerTaskData}：注册代驾过程数据 {@link DriveData}（相位/乘客/扫帚/巡航高度/落点）。</li>
 * </ul>
 *
 * <p>运动不靠 brain 行为：Minecraft 的 Brain 每个活动同时只允许一个 running 行为，
 * TLM 的跟随行为会长期占住 CORE 活动，抢不到调度。所以改由 {@code MaidDriverTicker}
 * 通过 {@code LivingTickEvent} 每 tick 驱动 {@code MaidTransportService}。
 */
@LittleMaidExtension
public final class MaidDriverExtension implements ILittleMaid {

    @Override
    public void addMaidTask(TaskManager manager) {
        manager.add(TaskDrive.INSTANCE);
        MaidDriverMod.LOGGER.info("[Maid Driver] registered task {}", TaskDrive.UID);
    }

    @Override
    public void registerTaskData(TaskDataRegister register) {
        register.register(DriveData.KEY);
        MaidDriverMod.LOGGER.info("[Maid Driver] registered task data {}", DriveData.KEY.getKey());
    }
}