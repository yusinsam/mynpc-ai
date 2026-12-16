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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 用本機的 Google Gemini CLI（gemini -p）當 NPC 大腦，走使用者自己的 Google 登入，不需要 API 金鑰。
 *
 * 安全：玩家打的字會進到提示裡，所以
 *  - --policy 載入一份「所有工具一律拒絕」的規則（優先度最高）
 *  - --approval-mode plan（唯讀模式，雙重保險）
 *  - -e none 不載入任何擴充
 *  - GEMINI_SYSTEM_MD 換掉 Gemini CLI 內建的「寫程式助理」系統提示，只留 NPC 人設
 *  - 在專用的空資料夾裡執行
 *
 * 跟其他 Provider 同一套規矩：非同步、不丟例外，chat() 失敗回備援台詞，chatStrict() 失敗回 null。
 */
public final class GeminiCliProvider implements AiProvider {
    public static final int ERR_NOT_FOUND = -2;
    public static final int ERR_TIMEOUT = -3;
    public static final int ERR_NOT_LOGGED_IN = 401;

    private static final String[] FALLBACK_LINES = {
            "（他好像沒聽清楚，歪著頭看你。）",
            "嗯？你剛說什麼，我走神了。",
            "（一陣風吹過，他的話被吹散了。）"
    };

    private static final String DENY_ALL_POLICY = """
            # MyNPC：NPC 對話不需要任何工具，全部拒絕。
            [[rule]]
            toolName = "*"
            decision = "deny"
            priority = 999
            denyMessage = "NPC mode: tools are disabled."
            """;

    /** 接在對話紀錄後面的指令（純 ASCII，避免命令列編碼問題；對話本身走 stdin）。 */
    private static final String PROMPT_ARG =
            "Reply to the last line of the conversation above, following the system instructions exactly.";

    private static final ExecutorService RUNNER = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "mynpc-geminicli");
        t.setDaemon(true);
        return t;
    });

    private static final Pattern CODE = Pattern.compile("\"code\"\\s*:\\s*\"?(-?\\d+)");
    private static final Pattern MESSAGE = Pattern.compile("\"message\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"");

    private final List<String> launcher;   // 例如 [node.exe, gemini.js] 或 [gemini]
    private final String model;
    private final int timeoutSeconds;
    private final Path workDir;
    private volatile int lastErrorStatus = 0;

    /**
     * @param launcher       啟動 Gemini CLI 的命令（不含參數）
     * @param model          模型（空字串＝Gemini CLI 預設），例如 gemini-3.5-flash
     * @param timeoutSeconds 單次回覆逾時秒數
     * @param workDir        執行用的空資料夾
     */
    public GeminiCliProvider(List<String> launcher, String model, int timeoutSeconds, Path workDir) {
        if (launcher == null || launcher.isEmpty()) throw new IllegalArgumentException("找不到 Gemini CLI");
        if (model != null && !model.isBlank() && !model.matches("[A-Za-z0-9][A-Za-z0-9._\\-]*")) {
            throw new IllegalArgumentException("geminiCliModel 名稱不合法：" + model);
        }
        this.launcher = List.copyOf(launcher);
        this.model = model == null ? "" : model.strip();
        this.timeoutSeconds = Math.min(300, Math.max(10, timeoutSeconds));
        this.workDir = workDir;
    }

    @Override public int lastErrorStatus() { return lastErrorStatus; }

    public String launcherDescription() { return String.join(" ", launcher); }
    public String model() { return model.isEmpty() ? "(Gemini CLI 預設)" : model; }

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
        Path systemFile = null;
        Path policyFile = null;
        Process proc = null;
        try {
            Files.createDirectories(workDir);
            // 1.10：每次呼叫用唯一 policy 檔，避免併發截斷競態讓 deny-all 失效
            policyFile = Files.createTempFile(workDir, "deny-all-", ".toml");
            Files.writeString(policyFile, DENY_ALL_POLICY, StandardCharsets.UTF_8);
            systemFile = Files.createTempFile(workDir, "system-", ".md");
            Files.writeString(systemFile, systemPrompt == null ? "" : systemPrompt, StandardCharsets.UTF_8);

            List<String> cmd = new ArrayList<>(launcher);
            cmd.addAll(List.of(
                    "-p", PROMPT_ARG,
                    "-o", "json",
                    "--approval-mode", "plan",
                    "--policy", policyFile.toString(),
                    "--skip-trust",
                    "-e", "none"));
            if (!model.isEmpty()) { cmd.add("-m"); cmd.add(model); }

            ProcessBuilder pb = new ProcessBuilder(cmd).directory(workDir.toFile());
            pb.environment().remove("GEMINI_API_KEY");
            pb.environment().remove("ANTHROPIC_API_KEY");
            pb.environment().put("GEMINI_SYSTEM_MD", systemFile.toString());
            pb.environment().put("NO_COLOR", "1");
            try {
                proc = pb.start();
            } catch (IOException e) {
                lastErrorStatus = ERR_NOT_FOUND;
                return null;
            }

            byte[] input = ClaudeCodeProvider.buildTranscript(history).getBytes(StandardCharsets.UTF_8);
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
            return parseResult(stdout, stderr, proc.exitValue());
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
            if (systemFile != null) {
                try { Files.deleteIfExists(systemFile); } catch (IOException ignored) { }
            }
            if (policyFile != null) {
                try { Files.deleteIfExists(policyFile); } catch (IOException ignored) { }
            }
        }
    }

    /** 解析 gemini -o json 的輸出：{"session_id":..,"response":"..","stats":{..},"error":{..}}。 */
    String parseResult(String stdout, String stderr, int exitCode) {
        // 成功時 JSON 在 stdout；有些錯誤（例如沒登入）JSON 會印到 stderr。
        if (stdout.indexOf('{') < 0 && stderr != null && stderr.contains("\"session_id\"")) {
            stdout = stderr.substring(stderr.indexOf('{')).strip();
        }
        int start = stdout.indexOf('{');
        int end = stdout.lastIndexOf('}');
        if (start < 0 || end <= start) {
            lastErrorStatus = classify(stdout + "\n" + stderr, exitCode);
            return null;
        }
        String json = stdout.substring(start, end + 1);
        Map<String, String> m = JsonUtil.parseFlatObject(json);
        int errIdx = json.indexOf("\"error\"");
        if (errIdx >= 0 && !json.startsWith("null", skipToValue(json, errIdx))) {
            lastErrorStatus = classify(json.substring(errIdx) + "\n" + stderr, exitCode);
            return null;
        }
        String text = m.getOrDefault("response", "").strip();
        if (text.isEmpty()) {
            lastErrorStatus = exitCode != 0 ? classify(stderr, exitCode) : 500;
            return null;
        }
        lastErrorStatus = 0;
        return text;
    }

    private static int skipToValue(String json, int keyIdx) {
        int colon = json.indexOf(':', keyIdx);
        if (colon < 0) return json.length();
        int i = colon + 1;
        while (i < json.length() && Character.isWhitespace(json.charAt(i))) i++;
        return i;
    }

    /** 把錯誤訊息／代碼對應到 ChatService.errorHint 認得的狀態碼。 */
    static int classify(String text, int exitCode) {
        String l = text == null ? "" : text.toLowerCase(Locale.ROOT);
        int code = 0;
        Matcher cm = CODE.matcher(text == null ? "" : text);
        if (cm.find()) {
            try { code = Integer.parseInt(cm.group(1)); } catch (NumberFormatException ignored) { }
        }
        String msg = "";
        Matcher mm = MESSAGE.matcher(text == null ? "" : text);
        if (mm.find()) msg = mm.group(1).toLowerCase(Locale.ROOT);
        if (code == 41 || msg.contains("auth method") || l.contains("auth method") || msg.contains("login")
                || code == 401 || code == 403 || l.contains("unauthenticated")) {
            return ERR_NOT_LOGGED_IN;
        }
        if (code == 429 || l.contains("quota") || l.contains("resource_exhausted") || l.contains("rate limit")) {
            return 429;
        }
        if (code >= 400 && code < 600) return code;
        return exitCode == 0 ? 500 : -1;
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
     * 找 Gemini CLI 的啟動方式。
     * configured 可以是 gemini.js（會用 node 執行）或一個可直接執行的檔案；留空就自動找
     * npm 全域安裝的 @google/gemini-cli/bundle/gemini.js。找不到回 null。
     */
    public static List<String> locateLauncher(String configured, String configuredNode) {
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        List<String> scripts = new ArrayList<>();
        if (configured != null && !configured.isBlank()) scripts.add(configured.strip());
        String appData = System.getenv("APPDATA");
        if (windows && appData != null && !appData.isBlank()) {
            scripts.add(Path.of(appData, "npm", "node_modules", "@google", "gemini-cli", "bundle", "gemini.js").toString());
        }
        String home = System.getProperty("user.home", "");
        for (String prefix : List.of("/usr/local/lib", "/opt/homebrew/lib", home + "/.npm-global/lib")) {
            if (!windows) scripts.add(Path.of(prefix, "node_modules", "@google", "gemini-cli", "bundle", "gemini.js").toString());
        }
        for (String s : scripts) {
            Path p;
            try { p = Path.of(s); } catch (RuntimeException e) { continue; }
            if (!Files.isRegularFile(p)) continue;
            if (s.toLowerCase(Locale.ROOT).endsWith(".js")) {
                String node = locateNode(configuredNode, windows);
                if (node == null) return null;
                return List.of(node, p.toAbsolutePath().toString());
            }
            return List.of(p.toAbsolutePath().toString());
        }
        return null;
    }

    private static String locateNode(String configuredNode, boolean windows) {
        List<String> c = new ArrayList<>();
        if (configuredNode != null && !configuredNode.isBlank()) c.add(configuredNode.strip());
        String exe = windows ? "node.exe" : "node";
        String path = System.getenv("PATH");
        if (path != null) {
            for (String dir : path.split(java.io.File.pathSeparator)) {
                if (!dir.isBlank()) c.add(Path.of(dir.strip(), exe).toString());
            }
        }
        if (windows) {
            String pf = System.getenv("ProgramFiles");
            if (pf != null) c.add(Path.of(pf, "nodejs", "node.exe").toString());
        } else {
            c.add("/usr/local/bin/node");
            c.add("/opt/homebrew/bin/node");
            c.add("/usr/bin/node");
        }
        for (String s : c) {
            try {
                Path p = Path.of(s);
                if (Files.isRegularFile(p)) return p.toAbsolutePath().toString();
            } catch (RuntimeException ignored) {
            }
        }
        return null;
    }
}
