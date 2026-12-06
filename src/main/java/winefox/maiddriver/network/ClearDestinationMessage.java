package winefox.maiddriver.network;

import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;
import winefox.maiddriver.server.ServerDestinations;

/** 客户端 -> 服务端：取消「代驾女仆」的目的地。 */
public final class ClearDestinationMessage {

    public static void encode(ClearDestinationMessage msg, FriendlyByteBuf buf) {
    }

    public static ClearDestinationMessage decode(FriendlyByteBuf buf) {
        return new ClearDestinationMessage();
    }

    public static void handle(ClearDestinationMessage msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ServerPlayer sender = ctx.getSender();
        ctx.enqueueWork(() -> ServerDestinations.clearDestination(sender));
        ctx.setPacketHandled(true);
    }
}