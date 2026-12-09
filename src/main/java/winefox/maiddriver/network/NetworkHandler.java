package winefox.maiddriver.network;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import winefox.maiddriver.MaidDriverMod;

/** 自定义网络通道（客户端 -> 服务端，主要用来提交目的地）。 */
public final class NetworkHandler {
    private static final String PROTOCOL = "1";

    private NetworkHandler() {
    }

    public static void register(IEventBus modEventBus) {
        modEventBus.addListener(NetworkHandler::onRegisterPayloads);
    }

    private static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(PROTOCOL);
        registrar.playToServer(
                SetDestinationMessage.TYPE,
                SetDestinationMessage.STREAM_CODEC,
                SetDestinationMessage::handle);
        registrar.playToServer(
                ClearDestinationMessage.TYPE,
                ClearDestinationMessage.STREAM_CODEC,
                ClearDestinationMessage::handle);
        MaidDriverMod.LOGGER.info("[Maid Driver] network payloads registered");
    }
}