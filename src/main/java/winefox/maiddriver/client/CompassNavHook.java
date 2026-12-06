package winefox.maiddriver.client;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.WeakHashMap;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import winefox.maiddriver.MaidDriverMod;

/**
 * 探险者指南针 / 自然罗盘搜索界面里的「导航去此处」按钮。
 *
 * <p>刻意<b>不引用</b>这两个 mod 的任何类、也不 mixin 它们：只靠
 * <ul>
 *   <li>Screen 类名宽松匹配（官方版与「修改补丁版」FQCN 相同，但不做精确匹配以防换包名）；</li>
 *   <li>反射读 Screen 的 private {@code stack} 字段；</li>
 *   <li>直接读指南针 ItemStack 的 NBT：{@code State}(int，2=FOUND) / {@code FoundX} / {@code FoundZ} /
 *       {@code StructureKey} 或 {@code BiomeKey}。</li>
 * </ul>
 *
 * <p><b>取值必须严格</b>（这里踩过坑）：
 * <ol>
 *   <li>物品 NBT 里必须带**和界面种类一致**的键：探险者界面要 {@code StructureKey}、自然罗盘界面要
 *       {@code BiomeKey} —— 否则可能读到另一个指南针（比如自然罗盘的群系坐标）的旧数据；</li>
 *   <li>必须 {@code State == FOUND} 才允许导航。搜索是异步的，{@code SEARCHING} 期间顶层的
 *       {@code FoundX/FoundZ} **还是上一次搜索的结果** —— 早先这里用「{@code HaveSearched} 有历史记录」
 *       当兜底，导致搜索还没完成按钮就出现、点下去拿到上一次的坐标（表现为「明明搜的是丛林神庙，
 *       却飞去了上一次的目的地」）。现在只认当前这次搜索的结果。</li>
 *   <li>点击那一刻再读一次（界面开着期间物品可能被同步成新状态）。</li>
 * </ol>
 *
 * <p>任何一步失败都静默跳过（按钮不出现 / 点击无效），绝不把异常抛进事件总线。
 */
@Mod.EventBusSubscriber(modid = MaidDriverMod.MOD_ID, value = Dist.CLIENT)
public final class CompassNavHook {
    /** CompassState.FOUND.getID() */
    private static final int STATE_FOUND = 2;
    private static final int BUTTON_WIDTH = 110;
    private static final int BUTTON_HEIGHT = 20;
    /** 反射字段缓存（类 → Field）。 */
    private static final Map<Class<?>, Field> STACK_FIELDS = new WeakHashMap<>();

    private CompassNavHook() {
    }

    // ---------------------------------------------------------------- 类名判定

    private static boolean isExplorerCompassScreen(String className) {
        String lower = className.toLowerCase(java.util.Locale.ROOT);
        return (lower.contains("screen") || lower.contains("gui"))
                && (lower.contains("explorerscompass") || lower.contains("explorers_compass"));
    }

    private static boolean isNatureCompassScreen(String className) {
        String lower = className.toLowerCase(java.util.Locale.ROOT);
        return (lower.contains("screen") || lower.contains("gui"))
                && (lower.contains("naturescompass") || lower.contains("natures_compass"));
    }

    private static boolean isCompassScreen(Screen screen) {
        String className = screen.getClass().getName();
        return isExplorerCompassScreen(className) || isNatureCompassScreen(className);
    }

    private static boolean isExplorers(Screen screen) {
        return isExplorerCompassScreen(screen.getClass().getName());
    }

    // ---------------------------------------------------------------- 按钮几何（自绘，每帧同公式）

    private static int buttonX(Screen screen) {
        return 10;
    }

    private static int buttonY(Screen screen) {
        // 左下角、取消按钮正上方：避开自带的「传送」按钮 (width-120,10) 与右侧列表
        return Math.max(40, screen.height - 55);
    }

    // ---------------------------------------------------------------- 事件

    /** 每帧：有「当前这次搜索」的结果就画按钮。 */
    @SubscribeEvent
    public static void onScreenRender(ScreenEvent.Render.Post event) {
        Screen screen = event.getScreen();
        if (!isCompassScreen(screen)) {
            return;
        }
        try {
            Target target = resolveTarget(screen, isExplorers(screen));
            if (target == null) {
                return;
            }
            GuiGraphics graphics = event.getGuiGraphics();
            int x = buttonX(screen);
            int y = buttonY(screen);
            boolean hovered = isHovered(screen, event.getMouseX(), event.getMouseY());
            graphics.fill(x, y, x + BUTTON_WIDTH, y + BUTTON_HEIGHT, hovered ? 0xC0606060 : 0xC0202020);
            // 1px 边框
            graphics.fill(x, y, x + BUTTON_WIDTH, y + 1, 0xFFA0A0A0);
            graphics.fill(x, y + BUTTON_HEIGHT - 1, x + BUTTON_WIDTH, y + BUTTON_HEIGHT, 0xFFA0A0A0);
            graphics.fill(x, y, x + 1, y + BUTTON_HEIGHT, 0xFFA0A0A0);
            graphics.fill(x + BUTTON_WIDTH - 1, y, x + BUTTON_WIDTH, y + BUTTON_HEIGHT, 0xFFA0A0A0);

            Component label = Component.translatable("button.winefox_maid_driver.navigate_here");
            var font = Minecraft.getInstance().font;
            int textWidth = font.width(label);
            graphics.drawString(font, label, x + (BUTTON_WIDTH - textWidth) / 2, y + 6, 0xFFFFFFFF, false);
        } catch (Throwable t) {
            MaidDriverMod.LOGGER.debug("[Maid Driver] compass button render skipped: {}", t.toString());
        }
    }

    /** 点击：命中同一块矩形就发包，并吃掉这次点击。 */
    @SubscribeEvent
    public static void onMousePressed(ScreenEvent.MouseButtonPressed.Pre event) {
        Screen screen = event.getScreen();
        if (!isCompassScreen(screen) || event.getButton() != 0) {
            return;
        }
        try {
            if (!isHovered(screen, event.getMouseX(), event.getMouseY())) {
                return;
            }
            boolean explorers = isExplorers(screen);
            // 点击这一刻重新读一次：界面开着期间指南针的物品数据可能已经变了
            Target target = resolveTarget(screen, explorers);
            if (target == null) {
                return;
            }
            send(target, explorers);
            event.setCanceled(true);
        } catch (Throwable t) {
            MaidDriverMod.LOGGER.debug("[Maid Driver] compass button click skipped: {}", t.toString());
        }
    }

    private static boolean isHovered(Screen screen, double mouseX, double mouseY) {
        int x = buttonX(screen);
        int y = buttonY(screen);
        return mouseX >= x && mouseX <= x + BUTTON_WIDTH && mouseY >= y && mouseY <= y + BUTTON_HEIGHT;
    }

    private static void send(Target target, boolean explorers) {
        var player = Minecraft.getInstance().player;
        if (player == null) {
            return;
        }
        ResourceLocation dimension = player.level().dimension().location();
        // 指南针只有 X/Z（没有 FoundY），y 传负数当哨兵，服务端按地表高度补全
        ClientDestinations.send(dimension, target.x + 0.5D, -1.0D, target.z + 0.5D, target.name);
        MaidDriverMod.LOGGER.info("[Maid Driver] compass nav ({}): name={} pos=({}, {})",
                explorers ? "structure" : "biome", target.name, target.x, target.z);
        Minecraft.getInstance().setScreen(null);
    }

    // ---------------------------------------------------------------- 目标解析（严格）

    /** 一次「当前这次搜索」的结果。 */
    private record Target(int x, int z, String name) {
    }

    @Nullable
    private static Target resolveTarget(Screen screen, boolean explorers) {
        ItemStack stack = resolveCompassStack(screen, explorers);
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        CompoundTag tag = stack.getTag();
        if (tag == null) {
            return null;
        }
        String kindKey = explorers ? "StructureKey" : "BiomeKey";
        // 1) 必须是对应种类的指南针：避免误读另一个指南针的旧坐标（两 mod 的 State/FoundX/FoundZ 键名一样）
        if (!tag.contains(kindKey, Tag.TAG_STRING)) {
            return null;
        }
        // 2) 必须搜索完成且找到：SEARCHING 时 FoundX/FoundZ 还是上一次的结果
        if (tag.getInt("State") != STATE_FOUND) {
            return null;
        }
        if (!tag.contains("FoundX", Tag.TAG_INT) || !tag.contains("FoundZ", Tag.TAG_INT)) {
            return null;
        }
        return new Target(tag.getInt("FoundX"), tag.getInt("FoundZ"), tag.getString(kindKey));
    }

    /** 先反射 Screen 的 private {@code stack}；反射失败才退化为「玩家手持的同类指南针」。 */
    @Nullable
    private static ItemStack resolveCompassStack(Screen screen, boolean explorers) {
        ItemStack own = readScreenStack(screen);
        if (own != null) {
            // 屏幕里的物品就是唯一可信来源：种类不对就当作「没有结果」，不要去别处乱找
            return isCompassKind(own, explorers) ? own : null;
        }
        var player = Minecraft.getInstance().player;
        if (player == null) {
            return null;
        }
        ItemStack main = player.getMainHandItem();
        if (isCompassKind(main, explorers)) {
            return main;
        }
        ItemStack off = player.getOffhandItem();
        return isCompassKind(off, explorers) ? off : null;
    }

    @Nullable
    private static ItemStack readScreenStack(Screen screen) {
        try {
            Field field = STACK_FIELDS.get(screen.getClass());
            if (field == null) {
                field = screen.getClass().getDeclaredField("stack");
                field.setAccessible(true);
                STACK_FIELDS.put(screen.getClass(), field);
            }
            Object value = field.get(screen);
            if (value instanceof ItemStack stack) {
                return stack;
            }
        } catch (Throwable ignored) {
            // fallthrough：交给手持物兜底
        }
        return null;
    }

    /** 物品是不是「对应种类的指南针」（只按 NBT 键判断，不需要引用对方的类）。 */
    private static boolean isCompassKind(@Nullable ItemStack stack, boolean explorers) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        CompoundTag tag = stack.getTag();
        return tag != null && tag.contains(explorers ? "StructureKey" : "BiomeKey", Tag.TAG_STRING);
    }
}
