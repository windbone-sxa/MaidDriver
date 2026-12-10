package winefox.maiddriver;

import net.neoforged.neoforge.common.ModConfigSpec;

/** 玩家可见的开关；飞行权重和距离由代码统一控制。 */
public final class MaidDriverConfig {
    public static final ModConfigSpec SPEC;
    private static final ModConfigSpec.BooleanValue HUD;
    private static final ModConfigSpec.BooleanValue ACTIONBAR;
    private static final ModConfigSpec.BooleanValue PARTICLES;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        HUD = builder.comment("飞行中在快捷栏上方显示剩余距离、速度与预计到达时间")
                .define("hud", true);
        builder.push("debug");
        ACTIONBAR = builder.comment("仅向骑手显示飞行状态").define("actionbar", false);
        PARTICLES = builder.comment("同时向骑手显示选中方向的探测线；需要启用 actionbar").define("particles", false);
        builder.pop();
        SPEC = builder.build();
    }

    private MaidDriverConfig() {}

    public static boolean hudEnabled() { return SPEC.isLoaded() && HUD.get(); }
    public static boolean debugEnabled() { return SPEC.isLoaded() && ACTIONBAR.get(); }
    public static boolean debugParticles() { return PARTICLES.get(); }
}