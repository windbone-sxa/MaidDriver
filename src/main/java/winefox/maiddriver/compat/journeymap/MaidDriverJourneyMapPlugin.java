package winefox.maiddriver.compat.journeymap;

import journeymap.api.v2.client.IClientAPI;
import journeymap.api.v2.client.IClientPlugin;
import journeymap.api.v2.client.event.PopupMenuEvent;
import journeymap.api.v2.common.JourneyMapPlugin;
import journeymap.api.v2.common.event.FullscreenEventRegistry;
import journeymap.api.v2.common.waypoint.Waypoint;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import winefox.maiddriver.MaidDriverMod;
import winefox.maiddriver.client.ClientDestinations;

/**
 * 旅行地图（JourneyMap）联动：在世界地图里**右键**弹出的菜单中加一项「设为代驾目的地」。
 *
 * <p>用的是 JourneyMap 官方的插件 API（v2.0.0），两个注入点：
 * <ul>
 *   <li>{@code FULLSCREEN_POPUP_MENU_EVENT}：右键地图空白处 —— 带回被右键的方块坐标；</li>
 *   <li>{@code WAYPOINT_POPUP_MENU_EVENT}：右键路径点 —— 用路径点自己的坐标与维度。</li>
 * </ul>
 *
 * <p>本类由 JourneyMap 自己按 {@link JourneyMapPlugin} 注解扫描加载（我们主动注册不了），
 * 所以没装旅行地图时这个类根本不会被加载，也就不需要额外判空。
 * 编译期依赖是工程 {@code libs/journeymap-api-2.0.0.jar}（从旅行地图 jar 里的
 * {@code META-INF/jarjar/journeymap-api-forge-*.jar} 抽出来的，只用于编译）。
 */
@JourneyMapPlugin(apiVersion = "2.0.0", dependencies = {}, require = false)
public final class MaidDriverJourneyMapPlugin implements IClientPlugin {
    private static final String LABEL_KEY = "menu.winefox_maid_driver.set_destination";

    @Override
    public String getModId() {
        return MaidDriverMod.MOD_ID;
    }

    @Override
    public void initialize(IClientAPI api) {
        subscribeFullscreenMenu();
        subscribeWaypointMenu();
        MaidDriverMod.LOGGER.info("[Maid Driver] JourneyMap popup menu registered");
    }

    /** 右键地图上的某个位置。 */
    private static void subscribeFullscreenMenu() {
        FullscreenEventRegistry.FULLSCREEN_POPUP_MENU_EVENT.subscribe(MaidDriverMod.MOD_ID, event -> {
            try {
                event.getPopupMenu().addMenuItem(label(), pos -> {
                    if (pos == null || Minecraft.getInstance().player == null) {
                        return;
                    }
                    setDestination(currentDimension(), pos.getX(), pos.getY(), pos.getZ(), "");
                });
            } catch (Throwable t) {
                MaidDriverMod.LOGGER.debug("[Maid Driver] JourneyMap fullscreen menu hook failed: {}", t.toString());
            }
        });
    }

    /** 右键一个路径点：用它自己的坐标与所在维度。 */
    private static void subscribeWaypointMenu() {
        FullscreenEventRegistry.WAYPOINT_POPUP_MENU_EVENT.subscribe(MaidDriverMod.MOD_ID, event -> {
            try {
                Waypoint waypoint = event.getWaypoint();
                if (waypoint == null) {
                    return;
                }
                ResourceLocation dimension = parseDimension(waypoint.getPrimaryDimension());
                String name = waypoint.getName() == null ? "" : waypoint.getName();
                int x = waypoint.getX();
                int y = waypoint.getY();
                int z = waypoint.getZ();
                event.getPopupMenu().addMenuItem(label(), pos -> setDestination(
                        dimension != null ? dimension : currentDimension(), x, y, z, name));
            } catch (Throwable t) {
                MaidDriverMod.LOGGER.debug("[Maid Driver] JourneyMap waypoint menu hook failed: {}", t.toString());
            }
        });
    }

    private static String label() {
        return Component.translatable(LABEL_KEY).getString();
    }

    private static void setDestination(ResourceLocation dimension, int x, int y, int z, String name) {
        ClientDestinations.send(dimension, x + 0.5D, y, z + 0.5D, name);
    }

    private static ResourceLocation currentDimension() {
        var player = Minecraft.getInstance().player;
        return player == null
                ? ResourceLocation.tryParse("minecraft:overworld")
                : player.level().dimension().location();
    }

    private static ResourceLocation parseDimension(String id) {
        return id == null || id.isBlank() ? null : ResourceLocation.tryParse(id);
    }
}