package winefox.maiddriver.server;

import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityBroom;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.DynamicCommandExceptionType;
import com.mojang.datafixers.util.Either;
import com.mojang.datafixers.util.Pair;
import java.util.List;
import java.util.Optional;
import javax.annotation.Nullable;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceOrTagArgument;
import net.minecraft.commands.arguments.ResourceOrTagKeyArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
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
 * <p>结构/群系/兴趣点直接调用原版 {@code /locate} 背后的那几个查找 API
 * （{@code ChunkGenerator#findNearestMapStructure} / {@code ServerLevel#findClosestBiome3d} /
 * {@code PoiManager#findClosestWithType}），在**玩家当前维度**里搜索，不跨维度。
 *
 * <p>早先的实现是「执行 {@code /locate} 再解析它输出的可点击 {@code /tp} 文本」，
 * 在 1.21.1 上不可靠（命令输出结构变了），现在改成直连数据层，不再依赖聊天消息格式。
 */
public final class MaidDriverCommands {
    private static final DynamicCommandExceptionType ERROR_STRUCTURE_INVALID =
            new DynamicCommandExceptionType(id -> Component.translatable("commands.locate.structure.invalid", id));
    /** 与原版 /locate structure 一致：最大搜索半径（单位是区块）。 */
    private static final int STRUCTURE_SEARCH_RADIUS = 100;
    /** 与原版 /locate biome 一致。 */
    private static final int BIOME_SEARCH_RADIUS = 6400;
    private static final int BIOME_HORIZONTAL_RESOLUTION = 32;
    private static final int BIOME_VERTICAL_RESOLUTION = 64;
    /** 与原版 /locate poi 一致。 */
    private static final int POI_SEARCH_RADIUS = 256;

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
                        .executes(ctx -> locateStructure(ctx.getSource(),
                                ResourceOrTagKeyArgument.getResourceOrTagKey(
                                        ctx, "structure", Registries.STRUCTURE, ERROR_STRUCTURE_INVALID))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> biomeBranch(String literal, CommandBuildContext context) {
        return Commands.literal(literal)
                .requires(source -> source.hasPermission(2))
                .then(Commands.argument("biome", ResourceOrTagArgument.resourceOrTag(context, Registries.BIOME))
                        .executes(ctx -> locateBiome(ctx.getSource(),
                                ResourceOrTagArgument.getResourceOrTag(ctx, "biome", Registries.BIOME))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> poiBranch(String literal, CommandBuildContext context) {
        return Commands.literal(literal)
                .requires(source -> source.hasPermission(2))
                .then(Commands.argument("poi", ResourceOrTagArgument.resourceOrTag(context, Registries.POINT_OF_INTEREST_TYPE))
                        .executes(ctx -> locatePoi(ctx.getSource(),
                                ResourceOrTagArgument.getResourceOrTag(ctx, "poi", Registries.POINT_OF_INTEREST_TYPE))));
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

    // ------------------------------------------------------------------ locate

    private static int locateStructure(CommandSourceStack source,
                                       ResourceOrTagKeyArgument.Result<Structure> arg)
            throws CommandSyntaxException {
        BlockPos found = findStructure(source.getLevel(), BlockPos.containing(source.getPosition()), arg);
        if (found == null) {
            source.sendFailure(Component.translatable("commands.locate.structure.not_found", arg.asPrintable()));
            return 0;
        }
        // 结构定位只给 X/Z（原版也显示 ~），高度交给目标处地表重算
        return navigateTo(source, new BlockPos(found.getX(), -1, found.getZ()), arg.asPrintable());
    }

    /** 原版 /locate structure 的查找内核；找不到返回 {@code null}。 */
    @Nullable
    public static BlockPos findStructure(ServerLevel level, BlockPos origin,
                                         ResourceOrTagKeyArgument.Result<Structure> arg) {
        Registry<Structure> registry = level.registryAccess().registryOrThrow(Registries.STRUCTURE);
        HolderSet<Structure> holders = resolveStructureHolders(arg, registry);
        if (holders == null) {
            return null;
        }
        Pair<BlockPos, Holder<Structure>> found = level.getChunkSource().getGenerator()
                .findNearestMapStructure(level, holders, origin, STRUCTURE_SEARCH_RADIUS, false);
        return found == null ? null : found.getFirst();
    }

    /** 把「结构 ID 或结构标签」解析成一个具体的 HolderSet，等价于原版 /locate 的那一步。 */
    private static HolderSet<Structure> resolveStructureHolders(ResourceOrTagKeyArgument.Result<Structure> arg,
                                                               Registry<Structure> registry) {
        Either<ResourceKey<Structure>, TagKey<Structure>> either = arg.unwrap();
        if (either.left().isPresent()) {
            return registry.getHolder(either.left().get()).map(HolderSet::direct).orElse(null);
        }
        if (either.right().isPresent()) {
            return registry.getTag(either.right().get()).orElse(null);
        }
        return null;
    }

    private static int locateBiome(CommandSourceStack source, ResourceOrTagArgument.Result<Biome> arg)
            throws CommandSyntaxException {
        BlockPos found = findBiome(source.getLevel(), BlockPos.containing(source.getPosition()), arg);
        if (found == null) {
            source.sendFailure(Component.translatable("commands.locate.biome.not_found", arg.asPrintable()));
            return 0;
        }
        return navigateTo(source, found, arg.asPrintable());
    }

    /** 原版 /locate biome 的查找内核；找不到返回 {@code null}。 */
    @Nullable
    public static BlockPos findBiome(ServerLevel level, BlockPos origin, ResourceOrTagArgument.Result<Biome> arg) {
        Pair<BlockPos, Holder<Biome>> found = level.findClosestBiome3d(
                arg, origin, BIOME_SEARCH_RADIUS, BIOME_HORIZONTAL_RESOLUTION, BIOME_VERTICAL_RESOLUTION);
        return found == null ? null : found.getFirst();
    }

    private static int locatePoi(CommandSourceStack source, ResourceOrTagArgument.Result<PoiType> arg)
            throws CommandSyntaxException {
        BlockPos found = findPoi(source.getLevel(), BlockPos.containing(source.getPosition()), arg);
        if (found == null) {
            source.sendFailure(Component.translatable("commands.locate.poi.not_found", arg.asPrintable()));
            return 0;
        }
        return navigateTo(source, found, arg.asPrintable());
    }

    /** 原版 /locate poi 的查找内核；找不到返回 {@code null}。 */
    @Nullable
    public static BlockPos findPoi(ServerLevel level, BlockPos origin, ResourceOrTagArgument.Result<PoiType> arg) {
        Optional<Pair<Holder<PoiType>, BlockPos>> found = level.getPoiManager()
                .findClosestWithType(arg, origin, POI_SEARCH_RADIUS, PoiManager.Occupancy.ANY);
        return found.map(Pair::getSecond).orElse(null);
    }

    /** 定位成功后的统一出口：报坐标与距离，再把目的地交给代驾流程。 */
    private static int navigateTo(CommandSourceStack source, BlockPos target, String label)
            throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        ServerLevel level = source.getLevel();

        if (MaidTransportService.findMaidForPlayer(level, player) == null) {
            player.displayClientMessage(Component.translatable("message.maid_driver.no_maid"), true);
            return 0;
        }

        String distanceText = String.format("%.0f",
                Math.sqrt(player.distanceToSqr(target.getX(), target.getY(), target.getZ())));
        // 结构定位的高度未知（-1 哨兵），聊天里按原版习惯显示 ~
        String yLabel = target.getY() < 0 ? "~" : String.valueOf(target.getY());
        source.sendSuccess(() -> Component.translatable("message.maid_driver.locate_success",
                label, target.getX(), yLabel, target.getZ(), distanceText), false);

        ServerDestinations.setDestination(player, level.dimension().location(),
                target.getX(), target.getY(), target.getZ(), label);
        return 1;
    }
}