package com.example.mynpc.core.brain;

import org.junit.jupiter.api.Test;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;

/** T2 Step0 紅燈先行：真世界 daytest 必須含多人階梯 M0-M3，停損不跳層。 */
class T2MultiplayerRedTest {
    @Test void physicalDayTestHasM0ToM3() throws Exception {
        String s = Files.readString(Path.of(
            "src/main/java/com/example/mynpc/platform/test/PhysicalDayTest.java"));
        for (String m : new String[]{"M0_","M1_","M2_","M3_"})
            assertTrue(s.contains(m), "missing T2 stage " + m);
        assertTrue(s.contains("t2StopLoss"), "missing stop-loss gate");
    }
}
