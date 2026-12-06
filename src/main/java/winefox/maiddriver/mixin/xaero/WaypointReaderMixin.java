package winefox.maiddriver.mixin.xaero;

import java.util.ArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import winefox.maiddriver.compat.xaero.MaidRightClickOption;
import xaero.map.gui.IRightClickableElement;
import xaero.map.gui.dropdown.rightclick.RightClickOption;
import xaero.map.mods.gui.Waypoint;

/**
 * Xaero：装了 Xaero's Minimap 时，右键「路径点(waypoint)」的菜单里追加「设为女仆目的地」。
 *
 * <p>没有装小地图时这个类不会被实例化（世界地图的 SupportMods 用 {@code Class.forName} 守卫），
 * 本 mixin 也就静默不生效；<b>绝不</b>在这里引用 {@code xaero.common.*}，否则无小地图时会
 * {@code NoClassDefFoundError}。
 */
@Mixin(targets = "xaero.map.mods.gui.WaypointReader", remap = false)
public abstract class WaypointReaderMixin {

    @Inject(method = "getRightClickOptions(Lxaero/map/mods/gui/Waypoint;Lxaero/map/gui/IRightClickableElement;)Ljava/util/ArrayList;",
            at = @At("RETURN"), remap = false, require = 0)
    private void winefox$appendWaypointDestination(Waypoint element, IRightClickableElement target,
                                                   CallbackInfoReturnable<ArrayList<RightClickOption>> cir) {
        ArrayList<RightClickOption> options = cir.getReturnValue();
        if (options == null || element == null) {
            return;
        }
        var player = Minecraft.getInstance().player;
        if (player == null) {
            return;
        }
        ResourceKey<Level> dimension = player.level().dimension();
        int y = element.isyIncluded() ? element.getY() : 32767;
        options.add(new MaidRightClickOption(options.size(), target, dimension,
                element.getX(), y, element.getZ(), element.getName()));
    }
}