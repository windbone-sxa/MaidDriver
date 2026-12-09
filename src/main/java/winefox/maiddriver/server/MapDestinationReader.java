package winefox.maiddriver.server;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.level.saveddata.maps.MapDecoration;
import net.minecraft.world.level.saveddata.maps.MapDecorationType;
import net.minecraft.world.level.saveddata.maps.MapDecorationTypes;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;

/**
 * 读取原版地图（含藏宝图、探险家地图、玩家插旗标记）上的标记点，换算成世界坐标。
 *
 * <p>Java 版填充地图右键没有原版行为，本模组借 Shift+右键触发；地图数据在服务端，
 * 直接读 {@link MapItemSavedData}，不需要客户端发包。
 */
public final class MapDestinationReader {
    /** 标记优先级：藏宝图 X &gt; 探险家地图目标叉 &gt; 府邸/神殿图标 &gt; 玩家旗帜。 */
    private static final int PRIORITY_TREASURE = 4;
    private static final int PRIORITY_TARGET = 3;
    private static final int PRIORITY_STRUCTURE = 2;
    private static final int PRIORITY_BANNER = 1;

    private MapDestinationReader() {
    }

    /** 地图上的一个标记点。 */
    public record Marker(Kind kind, int x, int z) {
    }

    /** 标记种类，用于选提示文案。 */
    public enum Kind {
        TREASURE("message.maid_driver.map_type.treasure"),
        TARGET("message.maid_driver.map_type.target"),
        MANSION("message.maid_driver.map_type.mansion"),
        MONUMENT("message.maid_driver.map_type.monument"),
        BANNER("message.maid_driver.map_type.banner");

        private final String translationKey;

        Kind(String translationKey) {
            this.translationKey = translationKey;
        }

        public String translationKey() {
            return this.translationKey;
        }
    }

    public enum Reason { OK, EMPTY, WRONG_DIMENSION }

    /** 按距离从近到远排好序的标记列表。 */
    public record ReadResult(List<Marker> markers, Reason reason) {
    }

    /**
     * @param stack    玩家手持的物品
     * @param level    玩家所在的服务端世界
     * @param position 玩家位置，用来按距离排序
     */
    public static ReadResult read(ItemStack stack, ServerLevel level, BlockPos position) {
        MapItemSavedData data = MapItem.getSavedData(stack, level);
        if (data == null) {
            // 空地图（minecraft:map）没有存档数据，原版右键是开始绘制，不参与本功能。
            return new ReadResult(List.of(), Reason.EMPTY);
        }
        if (!data.dimension.equals(level.dimension())) {
            return new ReadResult(List.of(), Reason.WRONG_DIMENSION);
        }
        List<Marker> markers = new ArrayList<>();
        for (MapDecoration decoration : data.getDecorations()) {
            Kind kind = kindOf(decoration.type());
            if (kind == null) {
                continue;
            }
            markers.add(new Marker(kind,
                    (int) Math.floor(worldCoordinate(data.centerX, decoration.x(), data.scale)),
                    (int) Math.floor(worldCoordinate(data.centerZ, decoration.y(), data.scale))));
        }
        if (markers.isEmpty()) {
            return new ReadResult(List.of(), Reason.EMPTY);
        }
        markers.sort(Comparator
                .comparingInt((Marker marker) -> -priorityOf(marker.kind()))
                .thenComparingDouble(marker -> distanceSqr(marker, position)));
        return new ReadResult(List.copyOf(markers), Reason.OK);
    }

    /**
     * 像素偏移换算成世界坐标。
     *
     * <p>原版 {@code MapItemSavedData.addDecoration} 写入的是「相对地图中心的像素偏移 × 2」
     * （有符号 byte，范围约 -126～126），所以这里要除 2 再乘每像素的格数 {@code 1 << scale}。
     */
    public static double worldCoordinate(int center, int pixelOffsetTimesTwo, int scale) {
        return center + (pixelOffsetTimesTwo / 2.0) * (double) (1 << scale);
    }

    static double distanceSqr(Marker marker, BlockPos position) {
        double dx = position.getX() - marker.x();
        double dz = position.getZ() - marker.z();
        return dx * dx + dz * dz;
    }

    @Nullable
    public static Kind kindOf(Holder<MapDecorationType> type) {
        if (type.is(MapDecorationTypes.RED_X)) {
            return Kind.TREASURE;
        }
        if (type.is(MapDecorationTypes.TARGET_X)) {
            return Kind.TARGET;
        }
        if (type.is(MapDecorationTypes.WOODLAND_MANSION)) {
            return Kind.MANSION;
        }
        if (type.is(MapDecorationTypes.OCEAN_MONUMENT)) {
            return Kind.MONUMENT;
        }
        // 1.21 起地图图标是注册表项：旗帜的 assetId 形如 white_banner / red_banner
        String assetPath = type.value().assetId().getPath();
        return assetPath.endsWith("_banner") ? Kind.BANNER : null;
    }

    private static int priorityOf(Kind kind) {
        return switch (kind) {
            case TREASURE -> PRIORITY_TREASURE;
            case TARGET -> PRIORITY_TARGET;
            case MANSION, MONUMENT -> PRIORITY_STRUCTURE;
            case BANNER -> PRIORITY_BANNER;
        };
    }
}