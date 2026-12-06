package winefox.maiddriver.mixin.plugin;

import java.util.List;
import java.util.Set;
import org.objectweb.asm.tree.ClassNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * Xaero 那套 mixin 的开关：没装 Xaero 世界地图就整段跳过。
 *
 * <p>不加这个守卫时，Mixin 会为每个缺失的 target 打一条
 * {@code @Mixin target ... was not found} 警告 —— 虽然不影响运行，
 * 但会让「可选依赖」在日志里看起来像出错。这里改成：没装就直接不加载这套 mixin。
 *
 * <p>注意要查 classpath 资源而不是 {@code ModList}：{@code shouldApplyMixin} 在
 * mixin 准备阶段就会被调用，那时 {@code ModList.get()} 还是 null。
 */
public final class XaeroMixinPlugin implements IMixinConfigPlugin {
    /** Xaero 世界地图主界面；用它的类资源判断「装没装」。 */
    private static final String TARGET_RESOURCE = "xaero/map/gui/GuiMap.class";

    private static final Logger LOGGER = LoggerFactory.getLogger("winefox_maid_driver");

    @Override
    public void onLoad(String mixinPackage) {
        // 不需要额外初始化
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        try {
            ClassLoader loader = XaeroMixinPlugin.class.getClassLoader();
            boolean present = loader != null && loader.getResource(TARGET_RESOURCE) != null;
            LOGGER.debug("[Maid Driver] Xaero mixin {} (xaeroworldmap present={})", mixinClassName, present);
            return present;
        } catch (Throwable t) {
            LOGGER.warn("[Maid Driver] Xaero mixin check failed", t);
            return false;
        }
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
        // 不需要处理
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass,
                         String mixinClassName, IMixinInfo mixinInfo) {
        // 不需要处理
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass,
                          String mixinClassName, IMixinInfo mixinInfo) {
        // 不需要处理
    }
}