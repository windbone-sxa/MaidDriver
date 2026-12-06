package winefox.maiddriver.server;

import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityBroom;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import winefox.maiddriver.drive.MaidFlightService;
import winefox.maiddriver.task.DriveData;
import winefox.maiddriver.task.TaskDrive;

/**
 * 命令：
 * <pre>
 *   /maiddriver set &lt;x&gt; &lt;y&gt; &lt;z&gt; [name]    —— 给最近的代驾女仆设目的地（骑不骑扫帚都能设）
 *   /maiddriver dest &lt;x&gt; &lt;y&gt; &lt;z&gt; [name]   —— 同上，旧名字，保留兼容
 *   /maiddriver here                          —— 目的地设为玩家脚下
 *   /maiddriver clear                         —— 取消当前代驾
 *   /maiddriver list                          —— 列出附近代驾女仆与状态（诊断用）
 * </pre>
 *
 * <p>{@code set} 是**不依赖任何地图/指南针模组**的通用入口：只要拿到坐标（F3 调试屏、
 * 聊天里别人报的坐标、网页地图…）就能叫女仆送过去。
 */
public final class MaidDriverCommands {

    private MaidDriverCommands() {
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("maiddriver")
                .requires(source -> source.hasPermission(2))
                .then(coordinates("set"))
                .then(coordinates("dest"))
                .then(Commands.literal("here").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    return setDest(ctx.getSource(), player.getX(), player.getY(), player.getZ(), "here");
                }))
                .then(Commands.literal("clear").executes(ctx -> {
                    ServerDestinations.clearDestination(ctx.getSource().getPlayerOrException());
                    return 1;
                }))
                .then(Commands.literal("list").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    List<EntityMaid> maids = player.level().getEntitiesOfClass(EntityMaid.class,
                            player.getBoundingBox().inflate(96.0D),
                            maid -> TaskDrive.UID.equals(maid.getTask().getUid()));
                    if (maids.isEmpty()) {
                        ctx.getSource().sendSuccess(
                                () -> Component.translatable("message.winefox_maid_driver.no_maid"), false);
                        return 0;
                    }
                    for (EntityMaid maid : maids) {
                        DriveData.Data data = DriveData.get(maid);
                        ServerLevel level = (ServerLevel) maid.level();
                        EntityBroom broom = MaidFlightService.findBroom(level, maid, data);
                        String broomInfo = broom == null
                                ? "broom=none"
                                : String.format("broom=%.1f格 riding=%s passengers=%d",
                                        maid.distanceTo(broom), maid.getVehicle() == broom,
                                        broom.getPassengers().size());
                        String line = String.format(
                                "%s task=%s phase=%s rider=%s passenger=%s canMove=%s %s dest=%s landing=%s",
                                maid.getName().getString(),
                                maid.getTask().getUid(),
                                data.phase(),
                                data.rider(),
                                maid.isPassenger(),
                                maid.canBrainMoving(),
                                broomInfo,
                                data.destinationAnchor(),
                                data.landing());
                        ctx.getSource().sendSuccess(() -> Component.literal(line), false);
                    }
                    return maids.size();
                })));
    }

    /** {@code <x> <y> <z> [name]} 这一串参数（set / dest 共用，各建一份新节点）。 */
    private static LiteralArgumentBuilder<CommandSourceStack> coordinates(String literal) {
        return Commands.literal(literal)
                .then(Commands.argument("x", DoubleArgumentType.doubleArg())
                        .then(Commands.argument("y", DoubleArgumentType.doubleArg())
                                .then(Commands.argument("z", DoubleArgumentType.doubleArg())
                                        .executes(ctx -> setDest(ctx.getSource(),
                                                DoubleArgumentType.getDouble(ctx, "x"),
                                                DoubleArgumentType.getDouble(ctx, "y"),
                                                DoubleArgumentType.getDouble(ctx, "z"),
                                                ""))
                                        .then(Commands.argument("name", StringArgumentType.greedyString())
                                                .executes(ctx -> setDest(ctx.getSource(),
                                                        DoubleArgumentType.getDouble(ctx, "x"),
                                                        DoubleArgumentType.getDouble(ctx, "y"),
                                                        DoubleArgumentType.getDouble(ctx, "z"),
                                                        StringArgumentType.getString(ctx, "name")))))));
    }

    private static int setDest(CommandSourceStack source, double x, double y, double z, String name) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            return 0;
        }
        ServerDestinations.setDestination(player, player.level().dimension().location(), x, y, z, name);
        return 1;
    }
}