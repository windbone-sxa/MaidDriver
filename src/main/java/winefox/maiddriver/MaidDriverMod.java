package winefox.maiddriver;

import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import winefox.maiddriver.network.NetworkHandler;
import winefox.maiddriver.server.MaidDriverCommands;

/**
 * 入口类：女仆代驾（Maid Driver）。
 *
 * <p>功能：
 * <ul>
 *   <li>给车万女仆（Touhou Little Maid）新增工作「代驾」；</li>
 *   <li>玩家放下「魔理沙的扫帚」并骑上去，女仆会按 TLM 原版逻辑自动坐上后座；</li>
 *   <li>两人都在扫帚上之后，女仆接管导航飞向设定的目的地，落地后把扫帚控制权交还玩家；</li>
 *   <li>目的地来源：Xaero 世界地图路径点右键、探险者指南针 / 自然罗盘搜索结果界面的「导航去此处」按钮、
 *       {@code /maiddriver dest}。</li>
 * </ul>
 */
@Mod(MaidDriverMod.MOD_ID)
public final class MaidDriverMod {
    public static final String MOD_ID = "maid_driver";
    public static final Logger LOGGER = LoggerFactory.getLogger("maid_driver");

    public MaidDriverMod() {
        // 触摸一次事件总线，确保 mod 构造期完成初始化（后续如需注册事件在这里加）
        FMLJavaModLoadingContext.get().getModEventBus();
        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, MaidDriverConfig.SPEC);
        NetworkHandler.register();
        MinecraftForge.EVENT_BUS.register(MaidDriverCommands.class);
        LOGGER.info("[Maid Driver] loaded");
    }

    public static ResourceLocation id(String path) {
        return new ResourceLocation(MOD_ID, path);
    }
}