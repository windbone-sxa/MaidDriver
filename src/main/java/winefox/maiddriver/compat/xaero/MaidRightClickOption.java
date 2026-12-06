package winefox.maiddriver.compat.xaero;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import xaero.map.gui.IRightClickableElement;
import xaero.map.gui.dropdown.rightclick.RightClickOption;
import winefox.maiddriver.client.ClientDestinations;

/**
 * Xaero 世界地图右键菜单里的「设为女仆目的地」项。
 *
 * <p>坐标来自 Xaero 的 {@code GuiMap.rightClickX/Y/Z}（右键按下时复制的光标方块坐标）。
 * {@code rightClickY == 32767} 是「没有高度信息」的哨兵，换算成我们自己的「高度未知」。
 *
 * <p>提示语由服务端在 {@code ServerDestinations} 里统一回，这里不重复弹。
 */
public final class MaidRightClickOption extends RightClickOption {
    private static final int UNKNOWN_Y = 32767;

    private final ResourceKey<Level> dimension;
    private final int blockX;
    private final int blockY;
    private final int blockZ;
    private final String label;

    public MaidRightClickOption(int index, IRightClickableElement target, ResourceKey<Level> dimension,
                                int blockX, int blockY, int blockZ, String label) {
        super("xaero.winefox_maid_driver.set_destination", index, target);
        this.dimension = dimension;
        this.blockX = blockX;
        this.blockY = blockY;
        this.blockZ = blockZ;
        this.label = label == null ? "" : label;
    }

    @Override
    public void onAction(Screen screen) {
        // 世界地图的 Y 哨兵：表示「该位置没有已知高度」
        double y = (this.blockY == UNKNOWN_Y || this.blockY < -1000) ? -1.0D : this.blockY;
        ClientDestinations.send(this.dimension.location(),
                this.blockX + 0.5D, y, this.blockZ + 0.5D, this.label);
        // 菜单项点击后 Xaero 会自己关闭右键菜单，这里不需要动 screen
    }
}
