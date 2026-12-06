package winefox.maiddriver.task;

import com.github.tartaricacid.touhoulittlemaid.api.task.IMaidTask;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.mojang.datafixers.util.Pair;
import java.util.List;
import java.util.function.Predicate;
import javax.annotation.Nullable;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.item.ItemStack;
import winefox.maiddriver.MaidDriverMod;

/**
 * 新工作「代驾」：主人骑着魔理沙的扫帚飞的时候，女仆坐后座并帮忙导航。
 *
 * <p>流程（状态机见 {@link DriveData.Phase}，由 {@code server/MaidTransportService} 每 tick 驱动）：
 * <ol>
 *   <li>玩家设目的地（Xaero 地图右键 / 指南针「导航去此处」/ {@code /maiddriver dest}）——
 *       <b>骑上扫帚之前设也可以</b>，会先排队；</li>
 *   <li>玩家放下扫帚并骑上去，女仆由 TLM 原版逻辑（{@code MaidFollowOwnerVehicleTask} /
 *       {@code EntityBroom.pushEntities}）自动坐上后座；</li>
 *   <li>两人都在扫帚上 → 女仆接管驾驶，飞向目的地（前方地形动态抬升巡航高度、碰撞预检查、安全落点搜索）；</li>
 *   <li>落地 → 立刻关闭自动驾驶、把扫帚控制权交还玩家，回到 TLM 原本的扫帚操控（按 C 下扫帚）。</li>
 * </ol>
 *
 * <p><b>为什么不写 brain 行为</b>：Minecraft 的 Brain 每个活动同一时刻只允许一个 running 行为，
 * TLM 的 {@code MaidFollowOwnerTask} 在主人附近时会长期占住 CORE 活动，自定义行为根本抢不到调度
 * （实测「玩家骑着扫帚时女仆完全不动」就是这个原因）。所以运动全部交给
 * {@code LivingTickEvent} + {@code MaidTransportService} 的外部驱动。
 */
public final class TaskDrive implements IMaidTask {
    public static final ResourceLocation UID = MaidDriverMod.id("drive");
    public static final TaskDrive INSTANCE = new TaskDrive();

    private TaskDrive() {
    }

    @Override
    public ResourceLocation getUid() {
        return UID;
    }

    @Override
    public ItemStack getIcon() {
        return new ItemStack(InitItems.BROOM.get());
    }

    @Nullable
    @Override
    public SoundEvent getAmbientSound(EntityMaid maid) {
        return null;
    }

    @Override
    public List<Pair<Integer, BehaviorControl<? super EntityMaid>>> createBrainTasks(EntityMaid maid) {
        // 代驾的全部运动由外部 tick 驱动，brain 里不需要行为
        return List.of();
    }

    @Override
    public boolean enableLookAndRandomWalk(EntityMaid maid) {
        return true;
    }

    /**
     * 代驾进行中返回 true：TLM 的 {@code MaidUpdateActivityFromSchedule} 在「骑乘活动不是 RIDE_WORK」
     * （夜间/休息时段）时会把 {@code workPointTask == false} 的女仆从坐骑上放下来。
     * 导航中显然不能把她半路丢下扫帚，所以只在真正的代驾期间声明这是「工作点任务」；
     * 导航结束（回到 IDLE）后立刻恢复默认，回到原版行为。
     */
    @Override
    public boolean workPointTask(EntityMaid maid) {
        DriveData.Data data = DriveData.peek(maid);
        return data != null && data.activeTrip();
    }

    @Override
    public List<Pair<String, Predicate<EntityMaid>>> getEnableConditionDesc(EntityMaid maid) {
        return List.of(Pair.of("task.winefox_maid_driver.drive.condition.broom",
                m -> m.getOwnerUUID() != null));
    }

    @Override
    public String getMaidActionSummary() {
        return "Navigate the owner's Marisa's broom to the marked destination, then hand control back";
    }
}
