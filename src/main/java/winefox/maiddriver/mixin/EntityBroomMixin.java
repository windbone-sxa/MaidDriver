package winefox.maiddriver.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityBroom;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import winefox.maiddriver.drive.BroomAutopilot;
import winefox.maiddriver.drive.MaidFlightService;

/**
 * 扫帚自动驾驶（借鉴 maid_storage_manager_extension 的 {@code EntityBroomMixin}，MIT，作者 hzbj）。
 *
 * <p>注入点全部用 TLM 生产 jar 的 SRG 名 + {@code remap = false}，因此不需要 refmap：
 * <ul>
 *   <li>{@code m_8097_} defineSynchedData —— 注册 AUTOPILOT 同步数据；</li>
 *   <li>{@code m_6688_} getControllingPassenger —— 自动驾驶时返回 null（玩家按键不再控制扫帚）；</li>
 *   <li>{@code m_7023_} travel —— 自动驾驶时直接取消（冻结原版物理，避免和我们抢位置）。</li>
 * </ul>
 *
 * <p>刻意**不**往扫帚 NBT 里写自动驾驶标记：飞行的权威是女仆身上的代驾数据，
 * 每 tick 都会把自动驾驶重新打开。写进 NBT 反而会在异常场景（女仆数据丢失）留下
 * 一架「被冻结、玩家永远动不了」的扫帚。
 */
@Mixin(EntityBroom.class)
public abstract class EntityBroomMixin implements BroomAutopilot {
    @Unique
    private static final EntityDataAccessor<Boolean> MAID_DRIVER_AUTOPILOT =
            SynchedEntityData.defineId(EntityBroom.class, EntityDataSerializers.BOOLEAN);

    @Inject(method = "m_8097_()V", at = @At("TAIL"), remap = false)
    private void maidDriver$defineAutopilot(CallbackInfo ci) {
        this.maidDriver$entity().getEntityData().define(MAID_DRIVER_AUTOPILOT, false);
    }

    @Override
    public boolean maidDriver$isAutopilot() {
        Entity broom = this.maidDriver$entity();
        return broom.getEntityData().get(MAID_DRIVER_AUTOPILOT)
                || !broom.level().isClientSide() && MaidFlightService.isAutopilotBroom(broom);
    }

    @Override
    public void maidDriver$setAutopilot(boolean autopilot) {
        this.maidDriver$entity().getEntityData().set(MAID_DRIVER_AUTOPILOT, autopilot);
    }

    @Unique
    private Entity maidDriver$entity() {
        return (Entity) (Object) this;
    }

    /** 自动驾驶时不认玩家为控制者 → 玩家按键无效，扫帚由女仆/AI 控制。 */
    @Inject(method = "m_6688_()Lnet/minecraft/world/entity/LivingEntity;",
            at = @At("HEAD"), cancellable = true, remap = false)
    private void maidDriver$revokePlayerControl(CallbackInfoReturnable<LivingEntity> cir) {
        if (this.maidDriver$isAutopilot()) {
            cir.setReturnValue(null);
        }
    }

    /** 冻结原版 travel：位置完全由 {@link MaidFlightService} 每 tick 直接 move 驱动。 */
    @Inject(method = "m_7023_(Lnet/minecraft/world/phys/Vec3;)V",
            at = @At("HEAD"), cancellable = true, remap = false)
    private void maidDriver$freezeTravel(Vec3 movement, CallbackInfo ci) {
        if (this.maidDriver$isAutopilot()) {
            ci.cancel();
        }
    }
}
