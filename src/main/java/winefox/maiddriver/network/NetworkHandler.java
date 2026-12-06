package winefox.maiddriver.network;

import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;
import winefox.maiddriver.MaidDriverMod;

/** 自定义网络通道（客户端 -> 服务端，主要用来提交目的地）。 */
public final class NetworkHandler {
    private static final String PROTOCOL = "1";

    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            MaidDriverMod.id("main"),
            () -> PROTOCOL,
            PROTOCOL::equals,
            PROTOCOL::equals);

    private NetworkHandler() {
    }

    public static void register() {
        int id = 0;
        CHANNEL.registerMessage(id++, SetDestinationMessage.class,
                SetDestinationMessage::encode,
                SetDestinationMessage::decode,
                SetDestinationMessage::handle);
        CHANNEL.registerMessage(id++, ClearDestinationMessage.class,
                ClearDestinationMessage::encode,
                ClearDestinationMessage::decode,
                ClearDestinationMessage::handle);
        MaidDriverMod.LOGGER.info("[Maid Driver] network channel registered");
    }
}