package winefox.maiddriver.mixin.plugin;

import java.util.List;
import java.util.Set;
import org.objectweb.asm.tree.ClassNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * Diorama 那套 mixin 的开关：只有真的装了 Diorama 才应用。
 *
 * <p>为什么需要：{@code DioramaMapScreenMixin} 的方法签名会用 Diorama 的类
 * （{@code MapLevel.Spot}、{@code MapMenu.Item}）。没装 Diorama 时如果让 Mixin 去加载这个类，
 * 就会因为找不到目标类/类型而报错；在配置阶段直接跳过最干净。
 *
 * <p><b>不能用 ModList 判断</b>：这个回调发生在 mixin 准备阶段，那时 {@code ModList.get()} 还是 null
 * （实测：在 1.20.1-47.4.28 上会拿到 null）。改为查 classpath 上有没有 Diorama 的类资源，
 * 任何阶段都可靠。
 */
public final class DioramaMixinPlugin implements IMixinConfigPlugin {
    /** Diorama 世界地图界面；拿它的类资源判断「装没装 Diorama」。 */
    private static final String TARGET_RESOURCE = "dev/diorama/MapScreen.class";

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
            ClassLoader loader = DioramaMixinPlugin.class.getClassLoader();
            boolean present = loader != null && loader.getResource(TARGET_RESOURCE) != null;
            LOGGER.debug("[Maid Driver] Diorama mixin {} (diorama present={})", mixinClassName, present);
            return present;
        } catch (Throwable t) {
            // 判断不了就当作没装：宁可不生效也不要崩
            LOGGER.warn("[Maid Driver] Diorama mixin check failed", t);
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