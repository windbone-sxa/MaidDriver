package winefox.maiddriver.drive;

/**
 * 落点搜索窗口推进策略。
 *
 * <p><b>逐字移植</b>自 maid_storage_manager_extension 的 {@code CourierLandingSearchPolicy}
 * （MIT，作者 hzbj）：内半径 4、每次扩大 16 格、连续失败 3 次重选落点。
 */
public final class LandingSearchPolicy {
    /** 落点搜索内半径。 */
    public static final int INNER_RADIUS = 4;
    /** 每次扩大的格数。 */
    public static final int CHUNK_STEP = 16;
    /** 连续失败多少次后重选落点。 */
    public static final int FAILURES_BEFORE_RESELECT = 3;

    private LandingSearchPolicy() {
    }

    public static Window first(int configuredMaximum) {
        int maximum = Math.max(4, configuredMaximum);
        return new Window(4, Math.min(16, maximum), false);
    }

    public static Window next(Window current, int configuredMaximum) {
        int maximum = Math.max(4, configuredMaximum);
        if (current == null) {
            return first(maximum);
        }
        if (!current.exhausted() && current.maxRadius() < maximum) {
            int nextMaximum = Math.min(maximum, current.maxRadius() + CHUNK_STEP);
            return new Window(current.maxRadius() + 1, nextMaximum, false);
        }
        return new Window(current.minRadius(), current.maxRadius(), true);
    }

    public static Failure fail(int previousFailures) {
        int failures = Math.max(0, previousFailures) + 1;
        return failures >= FAILURES_BEFORE_RESELECT ? new Failure(0, true) : new Failure(failures, false);
    }

    public record Window(int minRadius, int maxRadius, boolean exhausted) {
    }

    public record Failure(int failures, boolean reselect) {
    }
}