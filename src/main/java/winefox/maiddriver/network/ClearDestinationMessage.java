package winefox.maiddriver.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import winefox.maiddriver.MaidDriverMod;
import winefox.maiddriver.server.ServerDestinations;

/** 客户端 -> 服务端：取消「代驾女仆」的目的地。 */
public record ClearDestinationMessage() implements CustomPacketPayload {

    public static final Type<ClearDestinationMessage> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(MaidDriverMod.MOD_ID, "clear_destination"));

    public static final StreamCodec<FriendlyByteBuf, ClearDestinationMessage> STREAM_CODEC =
            StreamCodec.unit(new ClearDestinationMessage());

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public void handle(IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer sender)) {
            return;
        }
        context.enqueueWork(() -> ServerDestinations.clearDestination(sender));
    }
}