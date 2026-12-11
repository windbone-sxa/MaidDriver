package winefox.maiddriver.mixin.plugin;

import java.util.List;
import java.util.Set;
import org.objectweb.asm.tree.ClassNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * Antique Atlas 那套 mixin 的开关：没装古式地图就整段跳过。
 *
 * <p>查 classpath 资源的理由同 {@link XaeroMixinPlugin}。
 */
public final class AntiqueAtlasMixinPlugin implements IMixinConfigPlugin {
    /** Antique Atlas 的地图界面；用它判断「装没装」。 */
    private static final String TARGET_RESOURCE = "hunternif/mc/impl/atlas/client/gui/GuiAtlas.class";

    private static final Logger LOGGER = LoggerFactory.getLogger("maid_driver");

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
            ClassLoader loader = AntiqueAtlasMixinPlugin.class.getClassLoader();
            boolean present = loader != null && loader.getResource(TARGET_RESOURCE) != null;
            LOGGER.debug("[Maid Driver] Antique Atlas mixin {} (antiqueatlas present={})", mixinClassName, present);
            return present;
        } catch (Throwable t) {
            LOGGER.warn("[Maid Driver] Antique Atlas mixin check failed", t);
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