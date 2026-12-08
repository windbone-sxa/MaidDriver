package winefox.maiddriver.drive;

/** 速度上限独立于方向；爬升/下降只限制垂直速度，不把方向符号乘反。 */
public final class FlightMotionPolicy {
    public static final double HORIZONTAL_SPEED = 0.72;
    public static final double ASCEND_SPEED = 0.45;
    public static final double DESCEND_SPEED = 0.36;

    private FlightMotionPolicy() {}

    static double horizontalSpeed(double distance, boolean landing) {
        if (!landing || distance >= 12.0) return HORIZONTAL_SPEED;
        return 0.32 + 0.40 * Math.max(0.0, distance - 6.0) / 6.0;
    }
}
