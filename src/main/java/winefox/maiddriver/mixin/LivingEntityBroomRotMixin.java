package winefox.maiddriver.mixin;

import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import winefox.maiddriver.drive.BroomAutopilot;

/**
 * 自动驾驶时锁死扫帚的可见朝向。
 *
 * <p>为什么需要：扫帚用的是原版 {@code LivingEntityRenderer}，它按「身体朝向」
 * （{@code yBodyRot}，与 {@code yHeadRot} 的差值再转给模型）渲染。而原版
 * {@code LivingEntity#tickHeadTurn} 会**根据实体这一 tick 的实际位移**推算身体朝向，
 * 再以 0.3/tick 缓慢插值过去 —— 于是：
 * <ul>
 *   <li>转向、绕障、被顶起时，身体朝向会滞后好几 tick；</li>
 *   <li>当位移方向和身体朝向差 90° 以上时，模型还会再加 180° 翻面。</li>
 * </ul>
 * 表现出来就是「扫帚明明在横着平移」。服务端设的 {@code yRot} 会同步给客户端，但
 * {@code yBodyRot} 不在同步包内，所以必须两边都把身体/头部朝向锁到 {@code yRot}。
 *
 * <p>只在自动驾驶的扫帚上生效（其余实体走原版逻辑）。目标方法是 MC 的
 * {@code LivingEntity#tickHeadTurn}，用生产 jar 里的 SRG 名 + {@code remap = false}。
 */
@Mixin(LivingEntity.class)
public abstract class LivingEntityBroomRotMixin {

    /** m_5632_ = tickHeadTurn(float, float)：原版用来把身体朝向慢慢转向「位移方向」。 */
    @Inject(method = "m_5632_(FF)F", at = @At("HEAD"), cancellable = true, remap = false)
    private void maidDriver$lockBroomRotation(float bodyRotTarget, float walkAnim, CallbackInfoReturnable<Float> cir) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (self instanceof BroomAutopilot autopilot && autopilot.maidDriver$isAutopilot()) {
            // 朝向由 MaidFlightService 每 tick 直接写进 yRot；这里把身体/头部对齐，
            // 让渲染用的 (yRotO→yRot) 与 (yBodyRotO→yBodyRot) 完全一致，不再有滞后或翻面
            self.yBodyRot = self.getYRot();
            self.yHeadRot = self.getYRot();
            cir.setReturnValue(walkAnim);
        }
    }
}
