package winefox.maiddriver.client;

import net.minecraft.resources.ResourceLocation;
import winefox.maiddriver.MaidDriverMod;
import winefox.maiddriver.network.ClearDestinationMessage;
import winefox.maiddriver.network.NetworkHandler;
import winefox.maiddriver.network.SetDestinationMessage;

/**
 * 客户端发包工具：把目的地交给服务端的女仆。
 *
 * <p>这里**不再**自己弹提示：服务端在 {@code ServerDestinations} 里会按结果回
 * 「出发 / 已排队 / 正在给别人代驾 / 附近没有代驾女仆」——客户端再弹一次只会重复（
 * 而且之前那条提示用的 lang key 还漏了）。
 */
public final class ClientDestinations {

    private ClientDestinations() {
    }

    /**
     * @param y 传负数表示「高度未知」（指南针搜索只有 X/Z），服务端会自行按地表高度补全
     */
    public static void send(ResourceLocation dimension, double x, double y, double z, String name) {
        try {
            NetworkHandler.CHANNEL.sendToServer(new SetDestinationMessage(dimension, x, y, z, name));
        } catch (Throwable t) {
            MaidDriverMod.LOGGER.warn("[Maid Driver] failed to send destination", t);
        }
    }

    public static void clear() {
        try {
            NetworkHandler.CHANNEL.sendToServer(new ClearDestinationMessage());
        } catch (Throwable t) {
            MaidDriverMod.LOGGER.warn("[Maid Driver] failed to send clear", t);
        }
    }
}
