package winefox.maiddriver.mixin.diorama;

import dev.diorama.MapMenu;
import dev.diorama.MapScreen;
import dev.diorama.render.MapLevel;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import winefox.maiddriver.MaidDriverMod;
import winefox.maiddriver.client.ClientDestinations;

/**
 * Diorama 地图联动：在世界地图里**右键**弹出的菜单里加一项「设为代驾目的地」。
 *
 * <p>Diorama 没有公开的菜单 API（它的 addon API 只覆盖路径点/标记/自己的地图视图），
 * 所以这里直接在每个「右键点」的菜单项列表构造完成时（{@code MapScreen#spotItems} 返回前）
 * 往列表里追加一项。追加发生在 {@link MapMenu} 创建**之前**，所以菜单宽度/高度都会把我们这一项算进去。
 *
 * <p>注入点说明：
 * <ul>
 *   <li>目标类用字符串 {@code targets}，没有装 Diorama 时由
 *       {@code DioramaMixinPlugin} 直接跳过，不会加载本类；</li>
 *   <li>{@code require = 0}：Diorama 以后改了方法名/签名也只是这一项消失，不会让游戏崩；</li>
 *   <li>取坐标：优先用 Diorama 解析好的精确方块（{@code Spot#pos}），解析不出来才退化为
 *       光标下的粗略坐标（{@code rough}）；维度用 {@code MapScreen#dimension()}
 *       （它返回的是「当前这张地图显示的维度」，包括切到其它维度的地图页）。</li>
 * </ul>
 */
@Mixin(targets = "dev.diorama.MapScreen", remap = false)
public abstract class DioramaMapScreenMixin {

    @Inject(method = "spotItems", at = @At("RETURN"), remap = false, require = 0)
    private void winefox$addDestinationItem(MapLevel.Spot found, BlockPos rough,
                                            CallbackInfoReturnable<List<MapMenu.Item>> cir) {
        List<MapMenu.Item> items = cir.getReturnValue();
        if (items == null || items.isEmpty()) {
            // 空列表 / 未知位置（「尚未绘制」那种只有提示的菜单）不追加
            return;
        }
        BlockPos target = found != null ? found.pos() : null;
        if (target == null) {
            target = rough;
        }
        if (target == null) {
            return;
        }
        BlockPos destination = target;
        String shownDimension = dimensionOf((MapScreen) (Object) this);
        items.add(MapMenu.Item.action(
                Component.translatable("menu.winefox_maid_driver.set_destination"),
                true,
                () -> {
                    ResourceLocation dimension = parseDimension(shownDimension);
                    if (dimension == null) {
                        dimension = playerDimension();
                    }
                    if (dimension != null) {
                        ClientDestinations.send(dimension,
                                destination.getX() + 0.5D, destination.getY(), destination.getZ() + 0.5D, "");
                    }
                }));
    }

    /**
     * 右键一个**路径点**时也加一项：用路径点自己的坐标和维度。
     *
     * <p>与 {@link #winefox$addDestinationItem} 同理，注入在列表构造完成、菜单创建之前。
     */
    @Inject(method = "waypointItems", at = @At("RETURN"), remap = false, require = 0)
    private void winefox$addDestinationItemForWaypoint(dev.diorama.waypoint.Waypoint waypoint,
                                                       CallbackInfoReturnable<List<MapMenu.Item>> cir) {
        List<MapMenu.Item> items = cir.getReturnValue();
        if (items == null || items.isEmpty() || waypoint == null) {
            return;
        }
        dev.diorama.waypoint.Waypoint source = waypoint.source();
        int x = source.x;
        int y = source.y;
        int z = source.z;
        String dimensionId = source.dimension;
        String name = source.name == null ? "" : source.name;
        items.add(MapMenu.Item.action(
                Component.translatable("menu.winefox_maid_driver.set_destination"),
                true,
                () -> {
                    ResourceLocation dimension = parseDimension(dimensionId);
                    if (dimension == null) {
                        dimension = playerDimension();
                    }
                    if (dimension != null) {
                        ClientDestinations.send(dimension, x + 0.5D, y, z + 0.5D, name);
                    }
                }));
    }

    /** {@code MapScreen#dimension()} 是 public；万一取不到就返回 null（回退到玩家所在维度）。 */
    private static String dimensionOf(MapScreen screen) {
        try {
            return screen.dimension();
        } catch (Throwable t) {
            MaidDriverMod.LOGGER.debug("[Maid Driver] Diorama dimension lookup failed: {}", t.toString());
            return null;
        }
    }

    private static ResourceLocation playerDimension() {
        var player = Minecraft.getInstance().player;
        return player == null ? null : player.level().dimension().location();
    }

    private static ResourceLocation parseDimension(String id) {
        return id == null || id.isBlank() ? null : ResourceLocation.tryParse(id);
    }
}