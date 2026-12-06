package winefox.maiddriver.drive;

/**
 * 扫帚「自动驾驶」标记。
 *
 * <p>本接口由 {@code mixin/EntityBroomMixin} 在 TLM 的 {@code EntityBroom} 上实现，用于：
 * <ul>
 *   <li>让 {@code getControllingPassenger()} 返回 null（剥夺玩家操控 —— 由女仆开车）；</li>
 *   <li>让 {@code travel()} 直接取消（冻结原版物理，位置完全由服务端 {@link MaidFlightService} 驱动）；</li>
 *   <li>把标记写进 NBT，读档后仍然有效。</li>
 * </ul>
 *
 * <p>这套「冻结物理 + 服务端直接位移」的做法借鉴自 maid_storage_manager_extension（作者 hzbj，MIT）
 * 的 {@code BroomAutopilotAccess}，比「自己算 motion 再让原版 travel 执行」可靠得多：
 * 不会和原版重力/摩擦/乘客定位打架。
 */
public interface BroomAutopilot {
    boolean maidDriver$isAutopilot();

    void maidDriver$setAutopilot(boolean autopilot);
}