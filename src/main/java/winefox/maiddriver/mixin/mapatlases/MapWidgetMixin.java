package winefox.maiddriver.mixin.mapatlases;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ColumnPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import winefox.maiddriver.MaidDriverMod;
import winefox.maiddriver.client.ClientDestinations;

/**
 * Map Atlases 地图联动：在世界地图上 <b>右键</b> → 弹出「设为代驾目的地」菜单，点击即出发。
 *
 * <p>和 Xaero 世界地图的交互一致：右键先出菜单，再点菜单项确认，不会一点就跑。
 * Map Atlases 原来的右键在这张地图上没有用途（{@code m_6375_} 里只处理了放置图钉 /
 * 剪图 / 传送，且没区分按键），所以不会抢掉原功能。
 *
 * <p>坐标直接用它的 {@code getHoveredPos(mouseX, mouseY)}——那是它自己算「鼠标指到哪一格」
 * 用的方法，缩放和平移都已经包含在里面了。
 *
 * <p>方法名用数组兼容两个版本：1.20.1 是 {@code m_6375_}/{@code m_88315_}，
 * 1.21.1 是 {@code mouseClicked}/{@code render}。
 */
@Mixin(targets = "pepjebs.mapatlases.client.screen.MapWidget", remap = false)
public abstract class MapWidgetMixin {

    @Unique
    private static final int MAID_DRIVER_MENU_HEIGHT = 16;

    @Unique
    private int maiddriver$menuX = -1;
    @Unique
    private int maiddriver$menuY = -1;
    @Unique
    private int maiddriver$worldX;
    @Unique
    private int maiddriver$worldZ;

    @Shadow
    private boolean isHovered;

    @Shadow
    private ColumnPos getHoveredPos(double mouseX, double mouseY) {
        throw new AssertionError("mixin shadow");
    }

    @Inject(method = {"m_6375_", "mouseClicked"}, at = @At("HEAD"),
            cancellable = true, remap = false, require = 0)
    private void maiddriver$click(double mouseX, double mouseY, int button,
                                  CallbackInfoReturnable<Boolean> cir) {
        if (this.maiddriver$menuX >= 0) {
            boolean hit = maiddriver$insideMenu(mouseX, mouseY);
            if (hit && button == 0) {
                maiddriver$send();
            }
            maiddriver$closeMenu();
            cir.setReturnValue(true);
            return;
        }
        if (button != 1 || !this.isHovered) {
            return;
        }
        ColumnPos pos = this.getHoveredPos(mouseX, mouseY);
        this.maiddriver$worldX = pos.x();
        this.maiddriver$worldZ = pos.z();
        this.maiddriver$menuX = (int) mouseX;
        this.maiddriver$menuY = (int) mouseY;
        cir.setReturnValue(true);
    }

    @Inject(method = {"m_88315_", "render"}, at = @At("TAIL"), remap = false, require = 0)
    private void maiddriver$renderMenu(GuiGraphics graphics, int mouseX, int mouseY, float partialTick,
                                       CallbackInfo ci) {
        if (this.maiddriver$menuX < 0) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        Component text = Component.translatable("menu.maid_driver.set_destination");
        int width = maiddriver$menuWidth(mc);
        int x = this.maiddriver$menuX;
        int y = this.maiddriver$menuY;
        boolean hover = maiddriver$insideMenu(mouseX, mouseY);
        // 抬高 z：Map 的贴图和书页在 render 之后还会继续画，不抬会被压在下面。
        graphics.pose().pushPose();
        graphics.pose().translate(0.0F, 0.0F, 400.0F);
        graphics.fill(x, y, x + width, y + MAID_DRIVER_MENU_HEIGHT, hover ? 0xF02A4A8A : 0xE0101010);
        graphics.fill(x, y, x + width, y + 1, 0xFF909090);
        graphics.drawString(mc.font, text.getString(), x + 5, y + 4, 0xFFFFFF);
        graphics.pose().popPose();
    }

    @Unique
    private int maiddriver$menuWidth(Minecraft mc) {
        return mc.font.width(Component.translatable("menu.maid_driver.set_destination")) + 10;
    }

    @Unique
    private boolean maiddriver$insideMenu(double mouseX, double mouseY) {
        int width = maiddriver$menuWidth(Minecraft.getInstance());
        return mouseX >= this.maiddriver$menuX && mouseX <= this.maiddriver$menuX + width
                && mouseY >= this.maiddriver$menuY && mouseY <= this.maiddriver$menuY + MAID_DRIVER_MENU_HEIGHT;
    }

    @Unique
    private void maiddriver$closeMenu() {
        this.maiddriver$menuX = -1;
        this.maiddriver$menuY = -1;
    }

    @Unique
    private void maiddriver$send() {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            return;
        }
        MaidDriverMod.LOGGER.debug("[Maid Driver] Map Atlases menu destination ({}, {})",
                this.maiddriver$worldX, this.maiddriver$worldZ);
        // y 传 -1：服务端会按地表高度补全
        ClientDestinations.send(player.level().dimension().location(),
                this.maiddriver$worldX + 0.5D, -1.0D, this.maiddriver$worldZ + 0.5D, "");
    }
}