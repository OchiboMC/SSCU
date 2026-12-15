package dev.sscu;

import java.io.InputStream;

public final class SSCUTest {
    public static void main(String[] args) throws Exception {
        // Verify ChargeMath linear scaling
        assertClose(1.0, ChargeMath.damageMultiplier(0.0), 1e-6, "0s multiplier");
        assertClose(1.2, ChargeMath.damageMultiplier(0.5), 1e-6, "0.5s multiplier");
        assertClose(1.4, ChargeMath.damageMultiplier(1.0), 1e-6, "1.0s multiplier");
        assertClose(1.4, ChargeMath.damageMultiplier(2.0), 1e-6, "2.0s clamped multiplier");
        assertClose(0.1, ChargeMath.GRACE_SECONDS, 1e-6, "grace seconds");

        // Verify Flight curve & center-biased sampling
        Flight.Offset start = Flight.offset(0);
        Flight.Offset end = Flight.offset(Flight.FLIGHT_TICKS);
        assertClose(0.0, start.horizontal(), 1e-6, "flight start horizontal");
        assertClose(76.0, end.horizontal(), 1e-6, "flight end horizontal");
        if (Flight.sampleCenterBiased(0.5, 0.05) <= Flight.sampleCenterBiased(0.5, 0.95)) {
            throw new AssertionError("Center-biased sample should be larger near center than outer edge");
        }

        // Verify core assets exist on classpath
        requireResource("/assets/super_smash_crafters_ultimate/shaders/core/impact.fsh");
        requireResource("/assets/super_smash_crafters_ultimate/shaders/core/player_dither.fsh");

        System.out.println("SSCUTest passed");
    }

    private static void requireResource(String path) throws Exception {
        try (InputStream in = SSCUTest.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new AssertionError("Missing resource: " + path);
            }
        }
    }

    private static void assertClose(double expected, double actual, double eps, String label) {
        if (Math.abs(expected - actual) > eps) {
            throw new AssertionError(label + ": expected " + expected + ", got " + actual);
        }
    }
}
