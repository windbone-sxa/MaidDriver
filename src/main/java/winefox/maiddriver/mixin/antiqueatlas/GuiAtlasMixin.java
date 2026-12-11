package winefox.maiddriver.mixin.antiqueatlas;

import java.lang.reflect.Field;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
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
 * Antique Atlas 地图联动：在手绘地图上 <b>右键</b> → 弹出「设为代驾目的地」菜单，点击即出发。
 *
 * <p>交互和 Xaero 世界地图那边保持一致：先在地图上右键，再点菜单项，
 * 而不是一点就直接把目的地交出去。菜单是小面板 + 一行文字，位置跟随右键点。
 *
 * <p>古式地图原本用右键「关闭地图」，这里被菜单占用；关地图改用 Esc（原版 Screen 行为）。
 *
 * <p>坐标优先用 {@code GuiAtlas#hoveredMarker}：标记图标有 32px 见方，
 * 直接按鼠标像素换算会点到图标的边缘、偏出几十格。鼠标没停在标记上时，
 * 才退回它自己的 {@code screenXToWorldX}/{@code screenYToWorldZ}（和它放标记时的算法一致，
 * 也用截断而不是四舍五入）。
 *
 * <p>方法名用数组兼容两个版本：1.20.1 是 {@code m_6375_}/{@code m_88315_}，
 * 1.21.1 是 {@code mouseClicked}/{@code render}。
 */
@Mixin(targets = "hunternif.mc.impl.atlas.client.gui.GuiAtlas", remap = false)
public abstract class GuiAtlasMixin {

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
    @Unique
    private String maiddriver$label = "";

    @Shadow
    private int screenXToWorldX(int screenX) {
        throw new AssertionError("mixin shadow");
    }

    @Shadow
    private int screenYToWorldZ(int screenY) {
        throw new AssertionError("mixin shadow");
    }

    @Inject(method = {"m_6375_", "mouseClicked"}, at = @At("HEAD"),
            cancellable = true, remap = false, require = 0)
    private void maiddriver$click(double mouseX, double mouseY, int button,
                                  CallbackInfoReturnable<Boolean> cir) {
        // 菜单开着的时候，这次点击只用来选菜单 / 关菜单
        if (this.maiddriver$menuX >= 0) {
            boolean hit = maiddriver$insideMenu(mouseX, mouseY);
            if (hit && button == 0) {
                maiddriver$send();
            }
            maiddriver$closeMenu();
            cir.setReturnValue(true);
            return;
        }
        if (button != 1) {
            return;
        }
        int worldX = this.screenXToWorldX((int) mouseX);
        int worldZ = this.screenYToWorldZ((int) mouseY);
        String label = "";
        int[] marker = maiddriver$hoveredMarkerPos(this);
        if (marker != null) {
            worldX = marker[0];
            worldZ = marker[1];
            label = maiddriver$hoveredMarkerLabel(this);
        }
        this.maiddriver$worldX = worldX;
        this.maiddriver$worldZ = worldZ;
        this.maiddriver$label = label;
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
        graphics.fill(x, y, x + width, y + MAID_DRIVER_MENU_HEIGHT, hover ? 0xF02A4A8A : 0xE0101010);
        graphics.fill(x, y, x + width, y + 1, 0xFF909090);
        graphics.drawString(mc.font, text.getString(), x + 5, y + 4, 0xFFFFFF);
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
        MaidDriverMod.LOGGER.debug("[Maid Driver] Antique Atlas menu destination ({}, {})",
                this.maiddriver$worldX, this.maiddriver$worldZ);
        player.displayClientMessage(Component.translatable("message.maid_driver.atlas_destination",
                this.maiddriver$worldX, this.maiddriver$worldZ), false);
        ClientDestinations.send(player.level().dimension().location(),
                this.maiddriver$worldX + 0.5D, -1.0D, this.maiddriver$worldZ + 0.5D, this.maiddriver$label);
    }

    /**
     * 反射读 {@code GuiAtlas#hoveredMarker} 的坐标：故意不用 {@code @Shadow}，
     * 免得为一个可选联动在构建里挂上古式地图的编译依赖。
     */
    @Unique
    private static int[] maiddriver$hoveredMarkerPos(Object self) {
        Object marker = maiddriver$hoveredMarker(self);
        if (marker == null) {
            return null;
        }
        try {
            Class<?> type = marker.getClass();
            int x = (int) type.getMethod("getX").invoke(marker);
            int z = (int) type.getMethod("getZ").invoke(marker);
            return new int[]{x, z};
        } catch (Throwable t) {
            return null;
        }
    }

    @Unique
    private static String maiddriver$hoveredMarkerLabel(Object self) {
        Object marker = maiddriver$hoveredMarker(self);
        if (marker == null) {
            return "";
        }
        try {
            Object label = marker.getClass().getMethod("getLabel").invoke(marker);
            return label instanceof Component component ? component.getString() : "";
        } catch (Throwable t) {
            return "";
        }
    }

    @Unique
    private static Object maiddriver$hoveredMarker(Object self) {
        try {
            Field field = self.getClass().getDeclaredField("hoveredMarker");
            field.setAccessible(true);
            return field.get(self);
        } catch (Throwable t) {
            return null;
        }
    }
}