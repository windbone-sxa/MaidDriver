package winefox.maiddriver.server;

import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityBroom;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.DynamicCommandExceptionType;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.annotation.Nullable;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceOrTagArgument;
import net.minecraft.commands.arguments.ResourceOrTagKeyArgument;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import winefox.maiddriver.drive.MaidFlightService;
import winefox.maiddriver.task.DriveData;
import winefox.maiddriver.task.TaskDrive;

/**
 * 命令：
 * <pre>
 *   /maiddriver set &lt;x&gt; &lt;y&gt; &lt;z&gt; [name]      —— 设目的地（不需要权限）
 *   /maiddriver here                            —— 目的地设为玩家脚下
 *   /maiddriver clear                           —— 取消当前代驾
 *   /maiddriver list                            —— 列出附近代驾女仆与状态
 *   /maiddriver structure &lt;structure&gt;           —— 定位结构并导航（需要权限 2）
 *   /maiddriver biome &lt;biome&gt;                   —— 定位群系并导航（需要权限 2）
 *   /maiddriver poi &lt;poi&gt;                       —— 定位兴趣点并导航（需要权限 2）
 * </pre>
 *
 * <p>结构/群系/兴趣点的定位借原版 {@code /locate} 的结果，在**玩家当前维度**里搜索；
 * 只要 {@code /locate} 能搜到，就在该维度内导航过去（不跨维度）。
 */
public final class MaidDriverCommands {
    private static final DynamicCommandExceptionType ERROR_STRUCTURE_INVALID =
            new DynamicCommandExceptionType(id -> Component.translatable("commands.locate.structure.invalid", id));
    private static final Pattern TP_COMMAND_PATTERN = Pattern.compile(
            "^/tp\\s+\\S+\\s+(-?\\d+(?:\\.\\d+)?)\\s+(~|-?\\d+(?:\\.\\d+)?)\\s+(-?\\d+(?:\\.\\d+)?)$");

    private MaidDriverCommands() {
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        CommandBuildContext buildContext = event.getBuildContext();
        event.getDispatcher().register(Commands.literal("maiddriver")
                .then(coordinates("set"))
                .then(structureBranch("structure"))
                .then(biomeBranch("biome", buildContext))
                .then(poiBranch("poi", buildContext))
                .then(Commands.literal("here").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    return setDest(ctx.getSource(), player.getX(), player.getY(), player.getZ(), "here");
                }))
                .then(Commands.literal("death").executes(ctx -> navigateToDeathPoint(ctx.getSource())))
                .then(Commands.literal("clear").executes(ctx -> {
                    ServerDestinations.clearDestination(ctx.getSource().getPlayerOrException());
                    return 1;
                }))
                .then(Commands.literal("list").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    boolean canSeeAll = ctx.getSource().hasPermission(2);
                    List<EntityMaid> maids = player.level().getEntitiesOfClass(EntityMaid.class,
                            player.getBoundingBox().inflate(96.0D),
                            maid -> TaskDrive.UID.equals(maid.getTask().getUid())
                                    && (canSeeAll || player.getUUID().equals(maid.getOwnerUUID())));
                    if (maids.isEmpty()) {
                        ctx.getSource().sendSuccess(
                                () -> Component.translatable("message.maid_driver.no_maid"), false);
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

    /** {@code <x> <y> <z> [name]} 这一串参数（set 用）。 */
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

    private static LiteralArgumentBuilder<CommandSourceStack> structureBranch(String literal) {
        return Commands.literal(literal)
                .requires(source -> source.hasPermission(2))
                .then(Commands.argument("structure", ResourceOrTagKeyArgument.resourceOrTagKey(Registries.STRUCTURE))
                        .executes(ctx -> locateAndSetDestination(ctx.getSource(), "structure",
                                ResourceOrTagKeyArgument.getResourceOrTagKey(
                                        ctx, "structure", Registries.STRUCTURE, ERROR_STRUCTURE_INVALID).asPrintable())));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> biomeBranch(String literal, CommandBuildContext context) {
        return Commands.literal(literal)
                .requires(source -> source.hasPermission(2))
                .then(Commands.argument("biome", ResourceOrTagArgument.resourceOrTag(context, Registries.BIOME))
                        .executes(ctx -> locateAndSetDestination(ctx.getSource(), "biome",
                                ResourceOrTagArgument.getResourceOrTag(ctx, "biome", Registries.BIOME).asPrintable())));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> poiBranch(String literal, CommandBuildContext context) {
        return Commands.literal(literal)
                .requires(source -> source.hasPermission(2))
                .then(Commands.argument("poi", ResourceOrTagArgument.resourceOrTag(context, Registries.POINT_OF_INTEREST_TYPE))
                        .executes(ctx -> locateAndSetDestination(ctx.getSource(), "poi",
                                ResourceOrTagArgument.getResourceOrTag(ctx, "poi", Registries.POINT_OF_INTEREST_TYPE).asPrintable())));
    }

    private static int setDest(CommandSourceStack source, double x, double y, double z, String name) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            return 0;
        }
        ServerDestinations.setDestination(player, player.level().dimension().location(), x, y, z, name);
        return 1;
    }

    /** {@code /maiddriver death}：把最近一次死亡点设为目的地。 */
    private static int navigateToDeathPoint(CommandSourceStack source) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        DeathPointEvents.DeathPoint point = DeathPointEvents.last(player);
        if (point == null) {
            source.sendFailure(Component.translatable("message.maid_driver.no_death_point"));
            return 0;
        }
        ResourceLocation dimension = point.dimension();
        if (!player.level().dimension().location().equals(dimension)) {
            source.sendFailure(Component.translatable("message.maid_driver.death_point_other_dimension",
                    dimension.toString()));
            return 0;
        }
        ServerDestinations.setDestination(player, dimension,
                point.x() + 0.5D, point.y(), point.z() + 0.5D,
                Component.translatable("message.maid_driver.death_point").getString());
        return 1;
    }

    /**
     * 在玩家当前维度执行原版 {@code /locate <type> <target>}，拦截输出消息里的 {@code /tp} 坐标，
     * 提示定位结果与距离，再交给 {@link ServerDestinations} 设置目的地。
     */
    private static int locateAndSetDestination(CommandSourceStack source, String locateType, String targetArg)
            throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        ServerLevel level = source.getLevel();

        if (MaidTransportService.findMaidForPlayer(level, player) == null) {
            player.displayClientMessage(Component.translatable("message.maid_driver.no_maid"), true);
            return 0;
        }

        CapturingCommandSource capture = new CapturingCommandSource();
        CommandSourceStack locateSource = new CommandSourceStack(
                capture,
                source.getPosition(),
                source.getRotation(),
                level,
                2,
                source.getTextName(),
                source.getDisplayName(),
                source.getServer(),
                source.getEntity());

        source.getServer().getCommands().performPrefixedCommand(locateSource, "locate " + locateType + " " + targetArg);

        LocatedCoord located = extractCoordinates(capture.messages);
        if (located == null) {
            Component failure = capture.lastMessage();
            source.sendFailure(failure != null
                    ? failure
                    : Component.translatable("message.maid_driver.locate_failed", targetArg));
            return 0;
        }

        int blockX = Mth.floor(located.x());
        int blockZ = Mth.floor(located.z());
        String yLabel = located.y() < 0.0D ? "~" : String.valueOf(Mth.floor(located.y()));
        double distance = Math.sqrt(player.distanceToSqr(located.x(), located.y(), located.z()));
        String distanceText = String.format("%.0f", distance);
        source.sendSuccess(() -> Component.translatable("message.maid_driver.locate_success",
                targetArg, blockX, yLabel, blockZ, distanceText), false);

        ServerDestinations.setDestination(player, level.dimension().location(),
                located.x(), located.y(), located.z(), targetArg);
        return 1;
    }

    @Nullable
    private static LocatedCoord extractCoordinates(List<Component> messages) {
        for (Component msg : messages) {
            LocatedCoord coord = extractFromComponent(msg);
            if (coord != null) {
                return coord;
            }
        }
        return null;
    }

    @Nullable
    private static LocatedCoord extractFromComponent(Component component) {
        ClickEvent clickEvent = component.getStyle().getClickEvent();
        if (clickEvent != null && clickEvent.getAction() == ClickEvent.Action.SUGGEST_COMMAND) {
            Matcher matcher = TP_COMMAND_PATTERN.matcher(clickEvent.getValue().trim());
            if (matcher.matches()) {
                double x = Double.parseDouble(matcher.group(1));
                String yRaw = matcher.group(2);
                double y = "~".equals(yRaw) ? -1.0D : Double.parseDouble(yRaw);
                double z = Double.parseDouble(matcher.group(3));
                return new LocatedCoord(x, y, z);
            }
        }
        if (component.getContents() instanceof TranslatableContents tc) {
            for (Object arg : tc.getArgs()) {
                if (arg instanceof Component argComponent) {
                    LocatedCoord coord = extractFromComponent(argComponent);
                    if (coord != null) {
                        return coord;
                    }
                }
            }
        }
        for (Component sibling : component.getSiblings()) {
            LocatedCoord coord = extractFromComponent(sibling);
            if (coord != null) {
                return coord;
            }
        }
        return null;
    }

    private record LocatedCoord(double x, double y, double z) {
    }

    private static final class CapturingCommandSource implements CommandSource {
        private final List<Component> messages = new ArrayList<>();

        @Override
        public void sendSystemMessage(Component component) {
            this.messages.add(component);
        }

        @Override
        public boolean acceptsSuccess() {
            return true;
        }

        @Override
        public boolean acceptsFailure() {
            return true;
        }

        @Override
        public boolean shouldInformAdmins() {
            return false;
        }

        @Nullable
        private Component lastMessage() {
            return this.messages.isEmpty() ? null : this.messages.get(this.messages.size() - 1);
        }
    }
}