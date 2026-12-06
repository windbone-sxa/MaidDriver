package winefox.maiddriver.network;

import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;
import winefox.maiddriver.server.ServerDestinations;

/** 客户端 -> 服务端：把某个坐标设为「代驾女仆」的目的地。 */
public final class SetDestinationMessage {
    private final ResourceLocation dimension;
    private final double x;
    private final double y;
    private final double z;
    private final String name;

    public SetDestinationMessage(ResourceLocation dimension, double x, double y, double z, String name) {
        this.dimension = dimension;
        this.x = x;
        this.y = y;
        this.z = z;
        this.name = name == null ? "" : name;
    }

    public static void encode(SetDestinationMessage msg, FriendlyByteBuf buf) {
        buf.writeUtf(msg.dimension.toString());
        buf.writeDouble(msg.x);
        buf.writeDouble(msg.y);
        buf.writeDouble(msg.z);
        buf.writeUtf(msg.name, 128);
    }

    public static SetDestinationMessage decode(FriendlyByteBuf buf) {
        ResourceLocation dim = ResourceLocation.tryParse(buf.readUtf());
        double x = buf.readDouble();
        double y = buf.readDouble();
        double z = buf.readDouble();
        String name = buf.readUtf(128);
        return new SetDestinationMessage(dim == null ? ResourceLocation.tryParse("minecraft:overworld") : dim,
                x, y, z, name);
    }

    public static void handle(SetDestinationMessage msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ServerPlayer sender = ctx.getSender();
        ctx.enqueueWork(() -> ServerDestinations.setDestination(sender,
                msg.dimension, msg.x, msg.y, msg.z, msg.name));
        ctx.setPacketHandled(true);
    }
}