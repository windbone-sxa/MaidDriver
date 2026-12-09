package winefox.maiddriver.server;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MapItem;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.bus.api.SubscribeEvent;
import winefox.maiddriver.MaidDriverMod;

/**
 * 原版地图入口：玩家手持地图（藏宝图 / 探险家地图 / 带旗帜标记的自绘地图）按 Shift+右键。
 *
 * <p>图上只有一个标记时直接设目的地；有多个时在聊天栏逐条列出，点击某一条即设为目的地。
 *
 * <p>Java 版填充地图右键没有原版行为，这个事件仍然会派发；空地图（{@code minecraft:map}）
 * 的右键是原版「开始绘制」，这里不处理，避免抢功能。
 */
public final class MapDestinationEvents {
    /** 列表最多显示多少条，避免几十面旗帜刷屏。 */
    private static final int MAX_LISTED = 8;

    private MapDestinationEvents() {
    }

    @SubscribeEvent
    public static void onRightClickItem(PlayerInteractEvent.RightClickItem event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (!player.isShiftKeyDown() || !(player.level() instanceof ServerLevel level)) {
            return;
        }
        ItemStack stack = event.getItemStack();
        if (!(stack.getItem() instanceof MapItem)) {
            return;
        }
        MapDestinationReader.ReadResult result = MapDestinationReader.read(stack, level, player.blockPosition());
        switch (result.reason()) {
            case EMPTY -> {
                if (stack.get(net.minecraft.core.component.DataComponents.MAP_ID) == null) {
                    // 空地图（minecraft:map）：右键是原版开始绘制，这里不提示也不接管。
                    return;
                }
                player.displayClientMessage(Component.translatable("message.maid_driver.map_empty"), false);
            }
            case WRONG_DIMENSION -> player.displayClientMessage(
                    Component.translatable("message.maid_driver.map_wrong_dimension"), false);
            case OK -> {
                List<MapDestinationReader.Marker> markers = result.markers();
                if (markers.isEmpty()) {
                    return;
                }
                if (markers.size() == 1) {
                    apply(player, level, markers.get(0));
                    return;
                }
                listMarkers(player, level, markers);
            }
        }
    }

    /** 多个标记：逐条列出，点击即把该点设为目的地。 */
    private static void listMarkers(ServerPlayer player, ServerLevel level,
                                    List<MapDestinationReader.Marker> markers) {
        player.displayClientMessage(Component.translatable(
                "message.maid_driver.map_list_header", markers.size()), false);
        int shown = Math.min(markers.size(), MAX_LISTED);
        for (int i = 0; i < shown; i++) {
            MapDestinationReader.Marker marker = markers.get(i);
            double distance = Math.sqrt(MapDestinationReader.distanceSqr(marker, player.blockPosition()));
            String command = "/maiddriver set " + marker.x() + " " + player.getBlockY() + " " + marker.z();
            Component line = Component.translatable("message.maid_driver.map_list_entry",
                            i + 1,
                            Component.translatable(marker.kind().translationKey()),
                            marker.x(), marker.z(), String.format("%.0f", distance))
                    .withStyle(style -> style
                            .withColor(ChatFormatting.AQUA)
                            .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
                            .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                    Component.translatable("message.maid_driver.map_list_hover"))));
            player.displayClientMessage(line, false);
        }
        if (markers.size() > shown) {
            player.displayClientMessage(Component.translatable(
                    "message.maid_driver.map_list_more", markers.size() - shown), false);
        }
    }

    private static void apply(ServerPlayer player, ServerLevel level, MapDestinationReader.Marker marker) {
        Component name = Component.translatable(marker.kind().translationKey());
        double distance = Math.sqrt(MapDestinationReader.distanceSqr(marker, player.blockPosition()));
        player.displayClientMessage(Component.translatable("message.maid_driver.map_selected",
                name, marker.x(), marker.z(), String.format("%.0f", distance)), false);
        // 地图只有 X/Z，Y 交给 ServerDestinations 按玩家高度估值，飞行时再按目的地地表重算。
        ServerDestinations.setDestination(player, level.dimension().location(),
                marker.x(), -1.0D, marker.z(), name.getString());
        MaidDriverMod.LOGGER.debug("[Maid Driver] {} set destination from map marker {} at {},{}",
                player.getGameProfile().getName(), marker.kind(), marker.x(), marker.z());
    }
}