package winefox.maiddriver.mixin.compassminimap;

import java.util.ArrayList;
import java.util.List;
import net.cztx.compassminimap.client.screen.worldmap.DimensionView;
import net.cztx.compassminimap.client.screen.worldmap.EdgePointer;
import net.cztx.compassminimap.client.screen.widget.ContextMenu;
import net.cztx.compassminimap.client.waypoint.Waypoint;
import net.cztx.compassminimap.client.waypoint.WaypointIcon;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import winefox.maiddriver.MaidDriverMod;
import winefox.maiddriver.client.ClientDestinations;

/**
 * Minimap | Compass Minimap 联动：在它的全屏地图里 <b>右键</b> → 菜单里多一项「设为代驾目的地」。
 *
 * <p>和 Xaero 世界地图 / JourneyMap / Diorama 的交互一致：右键先出它自己的菜单，再点我们这一项。
 * 两种右键菜单都要加：
 * <ul>
 *   <li>右键地图空白处：用 {@code cursorBlock(mouseX, mouseY)} 算出的方块 X/Z（缩放、3D 透视它都算好了）；</li>
 *   <li>右键路径点（含边缘指针）：用路径点自己的坐标、维度与名字。</li>
 * </ul>
 *
 * <p>注入点是 {@code openEmptyMenuAt} / {@code openMenuAt} 里新建 {@code ContextMenu} 的那一条
 * {@code NEW}：在那时把 entries 扩成含我们这一项的新列表，再原样调它的构造器。
 * 必须在构造前加，菜单的宽高才会把我们这一项算进去（它的 {@code entries} 有不可变的 {@code List.of}）。
 *
 * <p>方法名/字段名都是 Compass Minimap 自己的名字（两版 1.0.5 完全一致，不存在 SRG 与 Mojang 名差异）。
 * 注入全部 {@code require = 0}：它以后改了方法名也只是这一项消失，不会让游戏崩。
 */
@Mixin(targets = "net.cztx.compassminimap.client.screen.WorldMapScreen", remap = false)
public abstract class WorldMapScreenMixin {

    @Shadow
    @Final
    private DimensionView view;

    @Shadow
    @Final
    private List<EdgePointer> pointers;

    /** 刚进入 openEmptyMenuAt/openMenuAt 时的鼠标位置（两个入口都能来，包括 3D 的 mouseReleased 路径）。 */
    @Unique
    private double maiddriver$menuMouseX;
    @Unique
    private double maiddriver$menuMouseY;

    @Shadow
    private double[] cursorBlock(double mouseX, double mouseY) {
        throw new AssertionError("mixin shadow");
    }

    @Shadow
    private List<Waypoint> waypointsHere() {
        throw new AssertionError("mixin shadow");
    }

    @Shadow
    private float screenX(Waypoint waypoint, double minX) {
        throw new AssertionError("mixin shadow");
    }

    @Shadow
    private float screenY(Waypoint waypoint, double minZ) {
        throw new AssertionError("mixin shadow");
    }

    @Shadow
    private double minX() {
        throw new AssertionError("mixin shadow");
    }

    @Shadow
    private double minZ() {
        throw new AssertionError("mixin shadow");
    }

    @Shadow
    private static float waypointSize() {
        throw new AssertionError("mixin shadow");
    }

    @Inject(method = "openEmptyMenuAt", at = @At("HEAD"), remap = false, require = 0)
    private void maiddriver$rememberEmptyMenuCursor(double mouseX, double mouseY, CallbackInfo ci) {
        this.maiddriver$menuMouseX = mouseX;
        this.maiddriver$menuMouseY = mouseY;
    }

    @Inject(method = "openMenuAt", at = @At("HEAD"), remap = false, require = 0)
    private void maiddriver$rememberPointMenuCursor(double mouseX, double mouseY,
                                                     CallbackInfoReturnable<Boolean> cir) {
        this.maiddriver$menuMouseX = mouseX;
        this.maiddriver$menuMouseY = mouseY;
    }

    /**
     * 右键地图空白处时它自己会新建一个 cursor 菜单（「Add waypoint / Measure ...」）。
     * 在这里把「设为代驾目的地」追加进 entries，再用同一个构造器建菜单。
     */
    @Redirect(method = "openEmptyMenuAt",
            at = @At(value = "NEW",
                    target = "net/cztx/compassminimap/client/screen/widget/ContextMenu"),
            remap = false, require = 0)
    private ContextMenu maiddriver$addEmptyMenuEntry(Font font, int screenWidth, int screenHeight,
                                                      Component title, float besideX, float centerY,
                                                      List<ContextMenu.Entry> entries) {
        try {
            double[] at = this.cursorBlock(this.maiddriver$menuMouseX, this.maiddriver$menuMouseY);
            ResourceLocation dimension = this.maiddriver$shownDimension();
            if (at != null && dimension != null) {
                int blockX = Mth.floor(at[0]);
                int blockZ = Mth.floor(at[1]);
                List<ContextMenu.Entry> grown = new ArrayList<>(entries);
                grown.add(new ContextMenu.Entry(
                        Component.translatable("menu.maid_driver.set_destination"), true,
                        () -> ClientDestinations.send(dimension,
                                blockX + 0.5D, -1.0D, blockZ + 0.5D, "")));
                entries = grown;
            }
        } catch (Throwable t) {
            MaidDriverMod.LOGGER.debug("[Maid Driver] Compass Minimap cursor menu hook failed: {}", t.toString());
        }
        return new ContextMenu(font, screenWidth, screenHeight, title, besideX, centerY, entries);
    }

    /**
     * 右键路径点（或地图边缘的路径点指针）时它新建的是路径点菜单（Teleport / Edit）。
     * 用和它 {@code openMenuAt} 完全一样的命中判定，找回鼠标下的路径点；没命中路径点
     * （比如右键的是实体图标）就原样建菜单，不追加。
     */
    @Redirect(method = "openMenuAt",
            at = @At(value = "NEW",
                    target = "net/cztx/compassminimap/client/screen/widget/ContextMenu"),
            remap = false, require = 0)
    private ContextMenu maiddriver$addWaypointMenuEntry(Font font, int screenWidth, int screenHeight,
                                                        Component title, float besideX, float centerY,
                                                        List<ContextMenu.Entry> entries) {
        try {
            Waypoint target = this.maiddriver$waypointAt(this.maiddriver$menuMouseX, this.maiddriver$menuMouseY);
            if (target != null) {
                List<ContextMenu.Entry> grown = new ArrayList<>(entries);
                grown.add(new ContextMenu.Entry(
                        Component.translatable("menu.maid_driver.set_destination"), true,
                        () -> this.maiddriver$sendWaypoint(target)));
                entries = grown;
            }
        } catch (Throwable t) {
            MaidDriverMod.LOGGER.debug("[Maid Driver] Compass Minimap waypoint menu hook failed: {}", t.toString());
        }
        return new ContextMenu(font, screenWidth, screenHeight, title, besideX, centerY, entries);
    }

    /** 与 WorldMapScreen#openMenuAt 里的命中判定同序：先屏幕内路径点，再边缘指针。 */
    @Unique
    private Waypoint maiddriver$waypointAt(double mouseX, double mouseY) {
        double minX = this.minX();
        double minZ = this.minZ();
        float size = waypointSize();
        Waypoint nearest = null;
        double nearestDistance = Double.MAX_VALUE;

        for (Waypoint each : this.waypointsHere()) {
            float x = this.screenX(each, minX);
            float y = this.screenY(each, minZ);
            double distance = Math.hypot((double) x - mouseX, (double) y - mouseY);
            if (distance <= (double) (WaypointIcon.radius(each) * size + 1.0F) && distance < nearestDistance) {
                nearest = each;
                nearestDistance = distance;
            }
        }

        for (EdgePointer pointer : this.pointers) {
            double distance = Math.hypot((double) pointer.x() - mouseX, (double) pointer.y() - mouseY);
            if (distance <= (double) pointer.hitRadius(size) && distance < nearestDistance) {
                nearest = pointer.waypoint();
                nearestDistance = distance;
            }
        }

        return nearest;
    }

    @Unique
    private void maiddriver$sendWaypoint(Waypoint waypoint) {
        ResourceLocation dimension = ResourceLocation.tryParse(waypoint.dimension());
        if (dimension == null) {
            return;
        }
        ClientDestinations.send(dimension,
                waypoint.x() + 0.5D, waypoint.y(), waypoint.z() + 0.5D, waypoint.name());
    }

    /** 地图正显示的维度（可能不是玩家所在维度——它的地图可以切维度看）。 */
    @Unique
    private ResourceLocation maiddriver$shownDimension() {
        String shown = this.view == null ? null : this.view.shown();
        return shown == null ? null : ResourceLocation.tryParse(shown);
    }
}
