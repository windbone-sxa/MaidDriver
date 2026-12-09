package winefox.maiddriver.server;

import com.mojang.datafixers.util.Either;
import java.util.Optional;
import net.minecraft.commands.arguments.ResourceOrTagArgument;
import net.minecraft.commands.arguments.ResourceOrTagKeyArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import winefox.maiddriver.MaidDriverMod;

/**
 * 开发自检：服务器启动后跑一次 structure / biome / poi 三个查找内核，结果写进日志。
 *
 * <p>只在 JVM 参数 {@code -Dmaid_driver.selftest=true} 时执行，正常游戏不受影响。
 * 用途：{@code /maiddriver structure|biome|poi} 报「找不到」时，快速区分是查找 API 的问题
 * 还是命令注册/玩家上下文的问题。
 */
@EventBusSubscriber(modid = MaidDriverMod.MOD_ID)
public final class LocateSelfTest {

    private LocateSelfTest() {
    }

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        if (!Boolean.getBoolean("maid_driver.selftest")) {
            return;
        }
        MinecraftServer server = event.getServer();
        ServerLevel level = server.overworld();
        BlockPos origin = level.getSharedSpawnPos();
        try {
            BlockPos structure = MaidDriverCommands.findStructure(level, origin, structureArg(
                    ResourceKey.create(Registries.STRUCTURE, ResourceLocation.withDefaultNamespace("village_plains"))));
            Registry<Biome> biomes = level.registryAccess().registryOrThrow(Registries.BIOME);
            Holder.Reference<Biome> plains = biomes.getHolder(
                    ResourceKey.create(Registries.BIOME, ResourceLocation.withDefaultNamespace("plains"))).orElseThrow();
            BlockPos biome = MaidDriverCommands.findBiome(level, origin, biomeArg(plains));
            Registry<PoiType> poiTypes = level.registryAccess().registryOrThrow(Registries.POINT_OF_INTEREST_TYPE);
            Holder.Reference<PoiType> village = poiTypes.getHolder(
                    ResourceKey.create(Registries.POINT_OF_INTEREST_TYPE,
                            ResourceLocation.withDefaultNamespace("home"))).orElseThrow();
            BlockPos poi = MaidDriverCommands.findPoi(level, origin, poiArg(village));
            MaidDriverMod.LOGGER.info("[Maid Driver] selftest locate: village_plains={} plains={} poi_home={}",
                    structure, biome, poi);
        } catch (Throwable t) {
            MaidDriverMod.LOGGER.error("[Maid Driver] selftest locate failed", t);
        }
    }

    private static ResourceOrTagKeyArgument.Result<Structure> structureArg(ResourceKey<Structure> key) {
        return new ResourceOrTagKeyArgument.Result<>() {
            @Override
            public Either<ResourceKey<Structure>, TagKey<Structure>> unwrap() {
                return Either.left(key);
            }

            @Override
            public <E> Optional<ResourceOrTagKeyArgument.Result<E>> cast(ResourceKey<? extends Registry<E>> registryKey) {
                return Optional.empty();
            }

            @Override
            public boolean test(Holder<Structure> holder) {
                return true;
            }

            @Override
            public String asPrintable() {
                return key.location().toString();
            }
        };
    }

    private static ResourceOrTagArgument.Result<Biome> biomeArg(Holder.Reference<Biome> ref) {
        return new ResourceOrTagArgument.Result<>() {
            @Override
            public Either<Holder.Reference<Biome>, HolderSet.Named<Biome>> unwrap() {
                return Either.left(ref);
            }

            @Override
            public <E> Optional<ResourceOrTagArgument.Result<E>> cast(ResourceKey<? extends Registry<E>> registryKey) {
                return Optional.empty();
            }

            @Override
            public boolean test(Holder<Biome> holder) {
                return holder.equals(ref);
            }

            @Override
            public String asPrintable() {
                return ref.key().location().toString();
            }
        };
    }

    private static ResourceOrTagArgument.Result<PoiType> poiArg(Holder.Reference<PoiType> ref) {
        return new ResourceOrTagArgument.Result<>() {
            @Override
            public Either<Holder.Reference<PoiType>, HolderSet.Named<PoiType>> unwrap() {
                return Either.left(ref);
            }

            @Override
            public <E> Optional<ResourceOrTagArgument.Result<E>> cast(ResourceKey<? extends Registry<E>> registryKey) {
                return Optional.empty();
            }

            @Override
            public boolean test(Holder<PoiType> holder) {
                return holder.equals(ref);
            }

            @Override
            public String asPrintable() {
                return ref.key().location().toString();
            }
        };
    }
}