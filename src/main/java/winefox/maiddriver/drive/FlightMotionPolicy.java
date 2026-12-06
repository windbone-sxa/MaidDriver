package winefox.maiddriver.drive;

/**
 * 扫帚飞行运动策略。
 *
 * <p><b>逐字移植</b>自 maid_storage_manager_extension 的 {@code CourierFlightMotionPolicy}
 * （MIT，作者 hzbj），数值与分支完全一致：
 * <ol>
 *   <li>水平 &gt; 6 且 y &lt; 巡航高度 → <b>纯垂直爬升</b>（水平速度 0），先升到高度再水平飞 ——
 *       这正是「不会撞山」的关键：爬升阶段不前进，就不会撞进山体；</li>
 *   <li>水平 &gt; 6 → 水平全速，垂直小幅微调；</li>
 *   <li>水平 ≤ 6 → 减速进场，垂直对准目标高度。</li>
 * </ol>
 */
public final class FlightMotionPolicy {
    /** 水平巡航速度（格/tick）。 */
    public static final double HORIZONTAL_SPEED = 0.72D;
    /** 爬升速度。 */
    public static final double ASCEND_SPEED = 0.45D;
    /** 下降速度。 */
    public static final double DESCEND_SPEED = 0.36D;
    /** 进场水平速度。 */
    private static final double APPROACH_HORIZONTAL_SPEED = 0.32D;
    /** 巡航时垂直微调上限。 */
    private static final double CRUISE_VERTICAL_ADJUSTMENT = 0.18D;
    /** 远/近分界距离。 */
    private static final double LONG_LEG_DISTANCE = 6.0D;

    private FlightMotionPolicy() {
    }

    public static Motion plan(double horizontalDistance, double currentY, double cruiseY, double destinationY) {
        if (horizontalDistance > LONG_LEG_DISTANCE && currentY < cruiseY) {
            // 纯垂直爬升：水平速度为 0，先升到巡航高度再水平飞（与参考实现一致）
            return new Motion(0.0D, Math.min(ASCEND_SPEED, cruiseY - currentY));
        }
        if (horizontalDistance > LONG_LEG_DISTANCE) {
            return new Motion(HORIZONTAL_SPEED,
                    clamp(cruiseY - currentY, -CRUISE_VERTICAL_ADJUSTMENT, CRUISE_VERTICAL_ADJUSTMENT));
        }
        return new Motion(Math.min(APPROACH_HORIZONTAL_SPEED, horizontalDistance),
                clamp(destinationY - currentY, -DESCEND_SPEED, DESCEND_SPEED));
    }

    private static double clamp(double value, double minimum, double maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    public record Motion(double horizontalSpeed, double verticalSpeed) {
    }
}