package com.example.mynpc.core.brain;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

/** N3 展現：姿態合成不穿模、權重歸零、持武器降級。 */
class PoseComposerTest {
    @Test void wavePoseBoundedNoClip() {
        for (double w = 0; w <= 1.0001; w += 0.05) {
            for (double phase = 0; phase < Math.PI * 2; phase += 0.3) {
                var p = PoseComposer.wavePose(w, phase, false);
                assertTrue(p.xRot() >= -2.4 && p.xRot() <= 0, "xRot 超限 " + p);
                assertTrue(Math.abs(p.zRot()) <= 0.45, "zRot 穿胸 " + p);
            }
        }
        var zero = PoseComposer.wavePose(0, 1.0, false);
        assertEquals(0.0, zero.xRot(), 1e-9);
        assertEquals(0.0, zero.zRot(), 1e-9);
    }

    @Test void chestLevelWaveAndEnvelope() {
        // 4A: 胸前招手不舉過頭（真人體感alpha5.2），包絡緩入緩出歸零
        for (double phase = 0; phase < Math.PI * 2; phase += 0.2) {
            var p = PoseComposer.wavePose(1.0, phase, false);
            assertTrue(p.xRot() >= -0.95 && p.xRot() <= -0.4, "胸前幅度 " + p);
            assertTrue(p.zRot() <= 0.05, "右臂外展避身體 " + p);
        }
        assertEquals(0.0, PoseComposer.envelope(0, 40), 1e-9);
        assertEquals(1.0, PoseComposer.envelope(20, 40), 1e-9);
        assertEquals(0.0, PoseComposer.envelope(40, 40), 1e-9);
        assertTrue(PoseComposer.envelope(5, 40) < PoseComposer.envelope(10, 40));
    }

    @Test void holdingWeaponDegradesToNod() {
        var p = PoseComposer.wavePose(1.0, 0.5, true);
        assertEquals(0.0, p.xRot(), 1e-9);
        assertTrue(p.headPitch() > 0);
    }
}
