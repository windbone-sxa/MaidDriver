package winefox.maiddriver;

import net.minecraftforge.common.ForgeConfigSpec;

/** 仅开放调试开关，飞行权重和距离由代码统一控制。 */
public final class MaidDriverConfig {
    public static final ForgeConfigSpec SPEC;
    private static final ForgeConfigSpec.BooleanValue ACTIONBAR;
    private static final ForgeConfigSpec.BooleanValue PARTICLES;

    static {
        ForgeConfigSpec.Builder builder = new ForgeConfigSpec.Builder().push("debug");
        ACTIONBAR = builder.comment("仅向骑手显示飞行状态").define("actionbar", false);
        PARTICLES = builder.comment("同时向骑手显示选中方向的探测线；需要启用 actionbar").define("particles", false);
        builder.pop();
        SPEC = builder.build();
    }

    private MaidDriverConfig() {}

    public static boolean debugEnabled() { return SPEC.isLoaded() && ACTIONBAR.get(); }
    public static boolean debugParticles() { return PARTICLES.get(); }
}
