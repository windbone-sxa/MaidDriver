package winefox.maiddriver.client;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.WeakHashMap;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ScreenEvent;
import winefox.maiddriver.MaidDriverMod;

/**
 * 探险者指南针 / 自然罗盘搜索界面里的「导航去此处」按钮。
 *
 * <p>刻意<b>不引用</b>这两个 mod 的任何类、也不 mixin 它们：只靠
 * <ul>
 *   <li>Screen 类名宽松匹配（官方版与「修改补丁版」FQCN 相同，但不做精确匹配以防换包名）；</li>
 *   <li>反射读 Screen 的 private {@code stack} 字段；</li>
 *   <li>反射拿两个 mod 主类里的 {@link DataComponentType} 常量，再 {@code stack.get(...)} 读状态。
 *       1.21 起物品数据从 NBT 换成了 DataComponent，键名也变成了字段名（见下）。</li>
 * </ul>
 *
 * <p><b>取值必须严格</b>（这里踩过坑）：
 * <ol>
 *   <li>必须带**和界面种类一致**的 ID 组件：探险者界面要 {@code STRUCTURE_ID_COMPONENT}、自然罗盘界面要
 *       {@code BIOME_ID} —— 否则可能读到另一个指南针的旧坐标；</li>
 *   <li>必须 {@code COMPASS_STATE == FOUND(2)} 才允许导航。搜索是异步的，{@code SEARCHING} 期间
 *       {@code FOUND_X/FOUND_Z} **还是上一次搜索的结果**，早用「有历史记录」当兜底会飞到上一个目的地；</li>
 *   <li>点击那一刻再读一次（界面开着期间物品可能被同步成新状态）。</li>
 * </ol>
 *
 * <p>任何一步失败都静默跳过（按钮不出现 / 点击无效），绝不把异常抛进事件总线。
 */
@EventBusSubscriber(modid = MaidDriverMod.MOD_ID, value = Dist.CLIENT)
public final class CompassNavHook {
    /** CompassState.FOUND —— 两个 mod 的枚举顺序一致（INACTIVE/SEARCHING/FOUND/NOT_FOUND）。 */
    private static final int STATE_FOUND = 2;
    private static final int BUTTON_WIDTH = 110;
    private static final int BUTTON_HEIGHT = 20;

    private static final String EXPLORERS_CLASS = "com.chaosthedude.explorerscompass.ExplorersCompass";
    private static final String NATURES_CLASS = "com.chaosthedude.naturescompass.NaturesCompass";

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

            Component label = Component.translatable("button.maid_driver.navigate_here");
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
        String idField = explorers ? "STRUCTURE_ID_COMPONENT" : "BIOME_ID";
        // 1) 必须是对应种类的指南针：避免误读另一个指南针的旧坐标
        if (!(readComponent(stack, explorers, idField) instanceof String key) || key.isEmpty()) {
            return null;
        }
        // 2) 必须搜索完成且找到：SEARCHING 时 FOUND_X/FOUND_Z 还是上一次的结果
        if (!(readComponent(stack, explorers, "COMPASS_STATE") instanceof Integer state) || state != STATE_FOUND) {
            return null;
        }
        if (!(readComponent(stack, explorers, "FOUND_X") instanceof Integer x)
                || !(readComponent(stack, explorers, "FOUND_Z") instanceof Integer z)) {
            return null;
        }
        return new Target(x, z, key);
    }

    /**
     * 读指南针物品上的 DataComponent。
     *
     * <p>两个 mod 的字段名不一样（探险者的 {@code COMPASS_STATE_COMPONENT} vs 自然罗盘的
     * {@code COMPASS_STATE}），这里统一按「自然罗盘名 + 探险者名」两套候选尝试。
     */
    @Nullable
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object readComponent(ItemStack stack, boolean explorers, String baseName) {
        String className = explorers ? EXPLORERS_CLASS : NATURES_CLASS;
        for (String fieldName : candidateFields(explorers, baseName)) {
            try {
                Class<?> cls = Class.forName(className);
                Object raw = cls.getField(fieldName).get(null);
                if (raw instanceof DataComponentType type) {
                    return stack.get(type);
                }
            } catch (Throwable ignored) {
                // 换下一个候选名
            }
        }
        return null;
    }

    private static String[] candidateFields(boolean explorers, String baseName) {
        return switch (baseName) {
            case "COMPASS_STATE" -> explorers
                    ? new String[]{"COMPASS_STATE_COMPONENT", "COMPASS_STATE"}
                    : new String[]{"COMPASS_STATE", "COMPASS_STATE_COMPONENT"};
            case "FOUND_X" -> explorers
                    ? new String[]{"FOUND_X_COMPONENT", "FOUND_X"}
                    : new String[]{"FOUND_X", "FOUND_X_COMPONENT"};
            case "FOUND_Z" -> explorers
                    ? new String[]{"FOUND_Z_COMPONENT", "FOUND_Z"}
                    : new String[]{"FOUND_Z", "FOUND_Z_COMPONENT"};
            case "STRUCTURE_ID_COMPONENT" -> new String[]{"STRUCTURE_ID_COMPONENT", "STRUCTURE_ID"};
            case "BIOME_ID" -> new String[]{"BIOME_ID", "BIOME_KEY"};
            default -> new String[]{baseName};
        };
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

    /** 物品是不是「对应种类的指南针」（只按 DataComponent 判断，不需要引用对方的类）。 */
    private static boolean isCompassKind(@Nullable ItemStack stack, boolean explorers) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        return readComponent(stack, explorers, explorers ? "STRUCTURE_ID_COMPONENT" : "BIOME_ID")
                instanceof String key && !key.isEmpty();
    }
}