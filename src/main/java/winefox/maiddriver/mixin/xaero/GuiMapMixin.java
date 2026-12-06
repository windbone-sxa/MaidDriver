package winefox.maiddriver.mixin.xaero;

import java.util.ArrayList;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import winefox.maiddriver.compat.xaero.MaidRightClickOption;
import xaero.map.gui.IRightClickableElement;
import xaero.map.gui.dropdown.rightclick.RightClickOption;

/**
 * Xaero 世界地图：右键「地图任意位置」的菜单里追加一项「设为女仆目的地」。
 *
 * <p>本实例只装了世界地图、没装 Xaero's Minimap，路径点(waypoint)功能整体不可用，
 * 所以主入口是 {@code GuiMap.getRightClickOptions()}（不需要 minimap）。
 * 坐标直接读 {@code GuiMap} 里右键按下时快照的 {@code rightClickX/Y/Z/Dim}。
 */
@Mixin(targets = "xaero.map.gui.GuiMap", remap = false)
public abstract class GuiMapMixin {

    @Shadow(remap = false)
    private int rightClickX;

    @Shadow(remap = false)
    private int rightClickY;

    @Shadow(remap = false)
    private int rightClickZ;

    @Shadow(remap = false)
    private ResourceKey<Level> rightClickDim;

    @Inject(method = "getRightClickOptions()Ljava/util/ArrayList;",
            at = @At("RETURN"), remap = false, require = 0)
    private void winefox$appendMaidDestination(CallbackInfoReturnable<ArrayList<RightClickOption>> cir) {
        ArrayList<RightClickOption> options = cir.getReturnValue();
        if (options == null || this.rightClickDim == null) {
            return;
        }
        options.add(new MaidRightClickOption(options.size(),
                (IRightClickableElement) (Object) this,
                this.rightClickDim,
                this.rightClickX, this.rightClickY, this.rightClickZ,
                ""));
    }
}