package com.example.mynpc.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/**
 * 用本機的 Claude Code CLI（claude -p）當 NPC 大腦，走使用者自己的 Claude Code 登入，不需要 API 金鑰。
 *
 * 安全：玩家打的字會進到提示裡，所以一律用 --tools "" 關掉所有內建工具、--safe-mode 關掉
 * CLAUDE.md／hooks／外掛／MCP，並在專用的空資料夾裡執行——Claude 只能回文字，不能動電腦。
 *
 * 跟 GeminiProvider 同一套規矩：非同步、不丟例外，chat() 失敗回備援台詞，chatStrict() 失敗回 null。
 */
public final class ClaudeCodeProvider implements AiProvider {
    /** 自訂錯誤碼（給 ChatService.errorHint 用）。 */
    public static final int ERR_NOT_FOUND = -2;
    public static final int ERR_TIMEOUT = -3;
    public static final int ERR_NOT_LOGGED_IN = 401;

    private static final String[] FALLBACK_LINES = {
            "（他好像沒聽清楚，歪著頭看你。）",
            "嗯？你剛說什麼，我走神了。",
            "（一陣風吹過，他的話被吹散了。）"
    };

    private static final boolean WINDOWS =
            System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");

    /** 同時最多跑 2 個 claude 行程，其餘排隊，避免一次開一堆。 */
    private static final ExecutorService RUNNER = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "mynpc-claude");
        t.setDaemon(true);
        return t;
    });

    private final String exe;
    private final String model;
    private final String effort;
    private final int timeoutSeconds;
    private final Path workDir;
    private volatile int lastErrorStatus = 0;

    /**
     * @param exe            claude 執行檔完整路徑
     * @param model          模型（空字串＝用 Claude Code 預設），例如 haiku、sonnet、opus
     * @param effort         思考力度（空字串＝預設），low/medium/high/xhigh/max
     * @param timeoutSeconds 單次回覆逾時秒數
     * @param workDir        執行用的空資料夾（避免讀到任何專案設定）
     */
    public ClaudeCodeProvider(String exe, String model, String effort, int timeoutSeconds, Path workDir) {
        if (exe == null || exe.isBlank()) throw new IllegalArgumentException("找不到 claude 執行檔");
        if (model != null && !model.isBlank() && !model.matches("[A-Za-z0-9][A-Za-z0-9._\\-\\[\\]]*")) {
            throw new IllegalArgumentException("claudeModel 名稱不合法：" + model);
        }
        if (effort != null && !effort.isBlank() && !effort.matches("low|medium|high|xhigh|max")) {
            throw new IllegalArgumentException("claudeEffort 不合法：" + effort);
        }
        this.exe = exe;
        this.model = model == null ? "" : model.strip();
        this.effort = effort == null ? "" : effort.strip();
        this.timeoutSeconds = Math.min(300, Math.max(10, timeoutSeconds));
        this.workDir = workDir;
    }

    @Override public int lastErrorStatus() { return lastErrorStatus; }

    public String exe() { return exe; }
    public String model() { return model.isEmpty() ? "(Claude Code 預設)" : model; }

    @Override
    public CompletableFuture<String> chat(List<Message> history, String systemPrompt) {
        return chatStrict(history, systemPrompt)
                .thenApply(text -> text == null || text.isBlank() ? fallback() : text);
    }

    @Override
    public CompletableFuture<String> chatStrict(List<Message> history, String systemPrompt) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return runOnce(history, systemPrompt);
            } catch (RuntimeException e) {
                lastErrorStatus = -1;
                return null;
            }
        }, RUNNER);
    }

    private String runOnce(List<Message> history, String systemPrompt) {
        Path promptFile = null;
        Process proc = null;
        try {
            Files.createDirectories(workDir);
            promptFile = Files.createTempFile(workDir, "system-", ".txt");
            Files.writeString(promptFile, systemPrompt == null ? "" : systemPrompt, StandardCharsets.UTF_8);

            List<String> cmd = new ArrayList<>(List.of(
                    exe, "-p",
                    "--output-format", "json",
                    // Windows 要傳字面上的 "" 才會被當成空字串；其他系統直接傳空字串。
                    "--tools", WINDOWS ? "\"\"" : "",
                    "--safe-mode",
                    "--strict-mcp-config",
                    "--disable-slash-commands",
                    "--no-session-persistence",
                    "--system-prompt-file", promptFile.toString()));
            if (!model.isEmpty()) { cmd.add("--model"); cmd.add(model); }
            if (!effort.isEmpty()) { cmd.add("--effort"); cmd.add(effort); }

            ProcessBuilder pb = new ProcessBuilder(cmd).directory(workDir.toFile());
            pb.environment().remove("ANTHROPIC_API_KEY");
            pb.environment().remove("GEMINI_API_KEY");
            pb.environment().put("CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC", "1");
            try {
                proc = pb.start();
            } catch (IOException e) {
                lastErrorStatus = ERR_NOT_FOUND;
                return null;
            }

            // 對話內容走 stdin（UTF-8），避免 Windows 命令列引號／中文編碼問題。
            byte[] input = buildTranscript(history).getBytes(StandardCharsets.UTF_8);
            final Process p = proc;
            CompletableFuture<byte[]> out = CompletableFuture.supplyAsync(() -> readAll(p.getInputStream()));
            CompletableFuture<byte[]> err = CompletableFuture.supplyAsync(() -> readAll(p.getErrorStream()));
            try (OutputStream os = proc.getOutputStream()) {
                os.write(input);
            }

            if (!proc.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                kill(proc);
                lastErrorStatus = ERR_TIMEOUT;
                return null;
            }
            String stdout = new String(out.get(5, TimeUnit.SECONDS), StandardCharsets.UTF_8).strip();
            String stderr = new String(err.get(5, TimeUnit.SECONDS), StandardCharsets.UTF_8);
            return parseResult(stdout, stderr);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (proc != null) kill(proc);
            lastErrorStatus = -1;
            return null;
        } catch (Exception e) {
            if (proc != null) kill(proc);
            lastErrorStatus = -1;
            return null;
        } finally {
            if (promptFile != null) {
                try { Files.deleteIfExists(promptFile); } catch (IOException ignored) { }
            }
        }
    }

    /** 解析 claude -p --output-format json 的單一結果物件。 */
    String parseResult(String stdout, String stderr) {
        int start = stdout.indexOf('{');
        int end = stdout.lastIndexOf('}');
        if (start < 0 || end <= start) {
            lastErrorStatus = looksLikeLogin(stdout + stderr) ? ERR_NOT_LOGGED_IN : 500;
            return null;
        }
        Map<String, String> m = JsonUtil.parseFlatObject(stdout.substring(start, end + 1));
        String result = m.getOrDefault("result", "");
        boolean isError = "true".equals(m.get("is_error"));
        if (isError) {
            String apiError = m.getOrDefault("api_error", "");
            if ("no_credential".equals(apiError) || looksLikeLogin(result)) {
                lastErrorStatus = ERR_NOT_LOGGED_IN;
            } else {
                int status = parseIntOr(m.get("api_error_status"), 0);
                lastErrorStatus = status >= 400 ? status : 500;
            }
            return null;
        }
        String text = result == null ? "" : result.strip();
        lastErrorStatus = text.isEmpty() ? 500 : 0;
        return text.isEmpty() ? null : text;
    }

    /** 把對話（舊到新）整理成一段文字交給 Claude；人設與輸出格式在系統提示裡。 */
    static String buildTranscript(List<Message> history) {
        StringBuilder sb = new StringBuilder();
        sb.append("以下是目前為止的對話紀錄（由舊到新）。「玩家」是在跟你說話的人，「你」是你自己先前說過的話。\n\n");
        for (Message m : history) {
            if ("model".equals(m.role())) {
                sb.append("你：");
            } else {
                String who = m.speaker() == null || m.speaker().isBlank() ? "玩家" : "玩家 " + m.speaker();
                sb.append(who).append("：");
            }
            sb.append(m.text() == null ? "" : m.text().replace("\r", " ")).append("\n");
        }
        sb.append("\n請依照系統提示的人設與輸出格式，回覆最後一句話。只輸出回覆本身，不要加任何說明。");
        return sb.toString();
    }

    private static boolean looksLikeLogin(String s) {
        String l = s == null ? "" : s.toLowerCase(Locale.ROOT);
        return l.contains("not logged in") || l.contains("/login") || l.contains("invalid api key");
    }

    private static int parseIntOr(String s, int fallback) {
        try { return s == null ? fallback : Integer.parseInt(s.strip()); }
        catch (NumberFormatException e) { return fallback; }
    }

    private static byte[] readAll(InputStream in) {
        try (in) { return in.readAllBytes(); }
        catch (IOException e) { return new byte[0]; }
    }

    private static void kill(Process p) {
        p.descendants().forEach(ProcessHandle::destroyForcibly);
        p.destroyForcibly();
    }

    private String fallback() {
        return FALLBACK_LINES[ThreadLocalRandom.current().nextInt(FALLBACK_LINES.length)];
    }

    /**
     * 找 claude 執行檔：設定值 → 環境變數 CLAUDE_CODE_PATH → ~/.local/bin → PATH。找不到回 null。
     */
    public static String locateExecutable(String configured) {
        List<String> candidates = new ArrayList<>();
        if (configured != null && !configured.isBlank()) candidates.add(configured.strip());
        String env = System.getenv("CLAUDE_CODE_PATH");
        if (env != null && !env.isBlank()) candidates.add(env.strip());
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        String exeName = windows ? "claude.exe" : "claude";
        String home = System.getProperty("user.home", "");
        if (!home.isBlank()) candidates.add(Path.of(home, ".local", "bin", exeName).toString());
        String path = System.getenv("PATH");
        if (path != null) {
            for (String dir : path.split(java.io.File.pathSeparator)) {
                if (!dir.isBlank()) candidates.add(Path.of(dir.strip(), exeName).toString());
            }
        }
        for (String c : candidates) {
            try {
                Path p = Path.of(c);
                if (Files.isRegularFile(p)) return p.toAbsolutePath().toString();
            } catch (RuntimeException ignored) {
            }
        }
        return null;
    }
}
