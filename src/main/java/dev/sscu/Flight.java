package dev.sscu;

/** Authored knockout flight path in game ticks, independent of vanilla knockback. */
public final class Flight {
    /** 1.0 second hitstop before the mob launches away. */
    public static final int HOLD_TICKS = 20;
    public static final int FLIGHT_TICKS = 14;

    private Flight() {}

    public record Offset(double horizontal, double rise) {}

    public static Offset offset(int flightTick) {
        double t = Math.clamp(flightTick / (double) FLIGHT_TICKS, 0.0, 1.0);
        return new Offset(
            76.0 * (1.0 - Math.pow(1.0 - t, 1.32)),
            18.0 * t + 28.0 * t * (1.0 - t)
        );
    }

    /**
     * Maps uniform u in [0, 1) to [0, 1] biased toward 1 near the circle center (rNorm -> 0)
     * and toward 0 near the outer edge (rNorm -> 1).
     */
    public static double sampleCenterBiased(double u, double rNorm) {
        double clampedU = Math.clamp(u, 0.0, 1.0);
        double clampedR = Math.clamp(rNorm, 0.0, 1.0);
        if (clampedR < 0.5) {
            double power = 1.0 + (1.0 - 2.0 * clampedR) * 2.5;
            return 1.0 - Math.pow(clampedU, power);
        } else {
            double power = 1.0 + (2.0 * clampedR - 1.0) * 2.5;
            return Math.pow(clampedU, power);
        }
    }
}
