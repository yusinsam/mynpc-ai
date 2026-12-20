package com.example.mynpc.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Phase 0.5 CI 棘輪（JUnit 版）：與 tools/arch_scan.py --check 同規則，
 * 掛在既有 ./gradlew build 上，CI 不需改 workflow。
 * 違規只准降、權威指標（PrimaryState/canDoNow）只准升。
 */
class ArchRatchetTest {

    private static final Set<String> AUTHORITY = Set.of(
            "R6 PrimaryState refs (authority)",
            "R6 canDoNow call sites (gate usage)");

    private static final Map<String, Pattern> RULES = new LinkedHashMap<>();
    static {
        RULES.put("R1 empty-catch (silent failure)",
                Pattern.compile("catch\\s*\\([^)]*\\)\\s*\\{\\s*\\}"));
        RULES.put("R1 broad catch Exception", Pattern.compile("catch \\(Exception"));
        RULES.put("R2 static non-final field (shared mutable)",
                Pattern.compile("^\\s*(public|private|protected)\\s+static\\s+(?!final\\b)[\\w<>, ?\\[\\].]+\\s+\\w+\\s*[=;]"));
        RULES.put("R3 getDayTime (non-monotonic clock)", Pattern.compile("getDayTime"));
        RULES.put("R3 %24000 without floorMod", Pattern.compile("% ?24000"));
        RULES.put("R4 teleportTo (bypass navigation)", Pattern.compile("teleportTo\\("));
        RULES.put("R4 navigation.moveTo direct (bypass arbiter)",
                Pattern.compile("getNavigation\\(\\)\\s*\\.\\s*moveTo"));
        RULES.put("R5 competing vanilla goals",
                Pattern.compile("goalSelector\\.addGoal|targetSelector\\.addGoal"));
        RULES.put("R6 Depth.Phase refs (2nd authority)", Pattern.compile("Depth\\.Phase"));
        RULES.put("R6 PrimaryState refs (authority)", Pattern.compile("PrimaryState"));
        RULES.put("R6 canDoNow call sites (gate usage)", Pattern.compile("canDoNow"));
        RULES.put("R7 start/stopSleeping direct",
                Pattern.compile("startSleeping|stopSleeping"));
        RULES.put("R8 return null (silent failure surface)", Pattern.compile("return null"));
    }

    @Test void violationCountsNeverIncrease() throws IOException {
        Path root = Path.of("src/main/java");
        assertTrue(Files.isDirectory(root), "找不到 src/main/java，工作目錄=" + Path.of("").toAbsolutePath());
        Map<String, Integer> counts = new LinkedHashMap<>();
        RULES.keySet().forEach(name -> counts.put(name, 0));
        int godLoc = 0;
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path file : walk.filter(p -> p.toString().endsWith(".java") && !p.toString().contains("platform/test")).toList()) {
                var lines = Files.readAllLines(file);
                godLoc = Math.max(godLoc, lines.size());
                for (String line : lines) {
                    RULES.forEach((name, pattern) -> {
                        if (!name.contains("navigation.moveTo") && pattern.matcher(line).find())
                            counts.merge(name, 1, Integer::sum);
                    });
                }
                // moveTo 全文掃描，換行躲不掉（馬匹那處曾被換行藏住）
                int mv = (int) RULES.get("R4 navigation.moveTo direct (bypass arbiter)")
                        .matcher(String.join("\n", lines)).results().count();
                counts.merge("R4 navigation.moveTo direct (bypass arbiter)", mv, Integer::sum);
            }
        }
        counts.put("R10 god-class max LOC", godLoc);

        Map<String, Integer> baseline = readBaseline();
        StringBuilder failures = new StringBuilder();
        counts.forEach((name, count) -> {
            Integer limit = baseline.get(name);
            if (limit == null) {
                failures.append("\nNEW METRIC ").append(name).append(": ").append(count)
                        .append("（先分類再入 baseline）");
            } else if (AUTHORITY.contains(name) && count < limit) {
                failures.append("\nRATCHET FAIL ").append(name).append(": ")
                        .append(count).append(" < baseline ").append(limit).append("（權威只准升）");
            } else if (!AUTHORITY.contains(name) && count > limit) {
                failures.append("\nRATCHET FAIL ").append(name).append(": ")
                        .append(count).append(" > baseline ").append(limit).append("（違規只准降）");
            }
        });
        assertTrue(failures.isEmpty(), failures.toString());
    }

    private Map<String, Integer> readBaseline() throws IOException {
        String json = Files.readString(Path.of("docs/arch/baseline.json"));
        Map<String, Integer> baseline = new LinkedHashMap<>();
        var matcher = Pattern.compile("\"([^\"]+)\":\\s*(\\d+)").matcher(json);
        while (matcher.find()) {
            baseline.put(matcher.group(1), Integer.parseInt(matcher.group(2)));
        }
        assertFalse(baseline.isEmpty(), "baseline.json 解析不到任何指標");
        return baseline;
    }
}
