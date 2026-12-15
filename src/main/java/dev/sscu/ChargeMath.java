package dev.sscu;

/** Shared timing and linear charge scaling math for sword charge attacks. */
public final class ChargeMath {
    public static final double GRACE_SECONDS = 0.1;
    public static final double MAX_CHARGE_SECONDS = 1.0;
    public static final double MAX_HOLD_SECONDS = 2.0;
    public static final double MAX_MULTIPLIER = 1.4;
    public static final double SWING_DURATION_SECONDS = 0.25;
    public static final double CAMERA_ENTER_SECONDS = 0.12;
    public static final double CAMERA_RETURN_SECONDS = 0.20;

    private ChargeMath() {}

    public static double chargeRatio(double chargeSeconds) {
        if (!Double.isFinite(chargeSeconds) || chargeSeconds <= 0.0) return 0.0;
        return Math.clamp(chargeSeconds / MAX_CHARGE_SECONDS, 0.0, 1.0);
    }

    public static double damageMultiplierFromRatio(double ratio) {
        double clamped = Double.isFinite(ratio) ? Math.clamp(ratio, 0.0, 1.0) : 0.0;
        return 1.0 + (MAX_MULTIPLIER - 1.0) * clamped;
    }

    public static double damageMultiplier(double chargeSeconds) {
        return damageMultiplierFromRatio(chargeRatio(chargeSeconds));
    }
}
