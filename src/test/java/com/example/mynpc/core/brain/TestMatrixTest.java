package com.example.mynpc.core.brain;

import static org.junit.jupiter.api.Assertions.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** 分層矩陣守門：文件宣稱的每層主責測試必須真的存在，Gate A–E 齊全。 */
class TestMatrixTest {
    @Test void matrixLayersHaveRealTests() throws IOException {
        String doc = Files.readString(Path.of("docs/arch/TEST-MATRIX.md"));
        for (String layer : new String[]{"L0", "NPC-N1", "NPC-N2", "NPC-N3", "介面層", "工具層", "UI 層"})
            assertTrue(doc.contains(layer), "矩陣缺層：" + layer);
        for (String gate : new String[]{"Gate A", "Gate B", "Gate C", "Gate D", "Gate E"})
            assertTrue(doc.contains(gate), "矩陣缺 " + gate);
        for (String test : new String[]{
                "src/test/java/com/example/mynpc/core/ArchRatchetTest.java",
                "src/test/java/com/example/mynpc/core/brain/BrainGateTest.java",
                "src/test/java/com/example/mynpc/core/brain/FakeWorldDayTest.java",
                "src/test/java/com/example/mynpc/core/brain/PoseComposerTest.java",
                "src/test/java/com/example/mynpc/core/GuiAuditTest.java",
                "src/test/java/com/example/mynpc/core/WandModeTest.java"})
            assertTrue(Files.exists(Path.of(test)), "主責測試不存在：" + test);
    }
}
