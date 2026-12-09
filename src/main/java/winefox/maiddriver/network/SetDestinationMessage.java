package winefox.maiddriver.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import winefox.maiddriver.MaidDriverMod;
import winefox.maiddriver.server.ServerDestinations;

/** 客户端 -> 服务端：把某个坐标设为「代驾女仆」的目的地。 */
public record SetDestinationMessage(ResourceLocation dimension, double x, double y, double z, String name)
        implements CustomPacketPayload {

    public static final Type<SetDestinationMessage> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(MaidDriverMod.MOD_ID, "set_destination"));

    public static final StreamCodec<FriendlyByteBuf, SetDestinationMessage> STREAM_CODEC = StreamCodec.of(
            (buf, msg) -> {
                buf.writeResourceLocation(msg.dimension());
                buf.writeDouble(msg.x());
                buf.writeDouble(msg.y());
                buf.writeDouble(msg.z());
                buf.writeUtf(msg.name(), 128);
            },
            buf -> new SetDestinationMessage(
                    buf.readResourceLocation(),
                    buf.readDouble(),
                    buf.readDouble(),
                    buf.readDouble(),
                    buf.readUtf(128)));

    public SetDestinationMessage {
        name = name == null ? "" : name;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public void handle(IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer sender)) {
            return;
        }
        context.enqueueWork(() -> ServerDestinations.setDestination(sender, dimension, x, y, z, name));
    }
}