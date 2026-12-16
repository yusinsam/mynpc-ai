package com.example.mynpc.core;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 用 Google Gemini API 當 NPC 大腦。
 * API 金鑰從建構子傳入，絕不寫死在程式碼裡（之後由 platform 層從設定檔讀）。
 * 任何失敗（逾時、HTTP 錯誤、回覆空的）都回備援台詞，不丟例外、不卡遊戲。
 */
public final class GeminiProvider implements AiProvider {
    // 1.1：金鑰改走 x-goog-api-key header，不放 URL query（URL 容易進 log/代理紀錄）。
    private static final String ENDPOINT =
            "https://generativelanguage.googleapis.com/v1beta/models/%s:generateContent";
    private static final String[] FALLBACK_LINES = {
            "（他好像沒聽清楚，歪著頭看你。）",
            "嗯？你剛說什麼，我走神了。",
            "（一陣風吹過，他的話被吹散了。）"
    };

    /** 真金鑰實測（2026-12-16）：2.0-flash 已 404 下線、2.5-flash 對新使用者關閉。 */
    public static final String DEFAULT_MODEL = "gemini-3.5-flash-lite";

    private final String apiKey;
    private final String model;
    private final HttpClient client;
    private volatile int lastErrorStatus = 0;
    @Override public int lastErrorStatus() { return lastErrorStatus; }

    public GeminiProvider(String apiKey) {
        this(apiKey, DEFAULT_MODEL);
    }

    public GeminiProvider(String apiKey, String model) {
        if (apiKey == null || apiKey.isBlank()) throw new IllegalArgumentException("API 金鑰不能是空的");
        if (model == null || !model.matches("[A-Za-z0-9._-]+")) {
            throw new IllegalArgumentException("model 名稱不合法：" + model);
        }
        this.apiKey = apiKey;
        this.model = model;
        this.client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }

    @Override
    public CompletableFuture<String> chat(List<Message> history, String systemPrompt) {
        return chatStrict(history, systemPrompt)
                .thenApply(text -> text == null || text.isBlank() ? fallback() : text);
    }

    /** 嚴格版：任何失敗回 null，讓呼叫端知道這不是真回覆（摘要壓縮用）。 */
    @Override
    public CompletableFuture<String> chatStrict(List<Message> history, String systemPrompt) {
        try {
            String body = buildRequestBody(history, systemPrompt);
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(String.format(ENDPOINT, model)))
                    .header("Content-Type", "application/json")
                    .header("x-goog-api-key", apiKey)
                    .timeout(Duration.ofSeconds(30))
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            // sendAsync 本身就在背景執行緒跑，不會卡 Minecraft 主執行緒。
            // 429（免費層每分鐘 15 次）/503（高需求）退避重試一次，再失敗才降級。
            return sendOnce(request).thenCompose(first -> {
                if (first.text() != null) { lastErrorStatus = 0; return CompletableFuture.completedFuture(first.text()); }
                lastErrorStatus = first.status();
                if (first.status() != 429 && first.status() != 503) {
                    return CompletableFuture.completedFuture(null);
                }
                long backoffMs = first.status() == 429 ? 4000L : 2000L;
                return CompletableFuture.supplyAsync(() -> null,
                                CompletableFuture.delayedExecutor(backoffMs,
                                        java.util.concurrent.TimeUnit.MILLISECONDS))
                        .thenCompose(ignored -> sendOnce(request))
                        .thenApply(second -> { lastErrorStatus = second.text() != null ? 0 : second.status(); return second.text(); });
            });
        } catch (RuntimeException e) {
            return CompletableFuture.completedFuture(null);
        }
    }

    private record Attempt(int status, String text) {}

    private CompletableFuture<Attempt> sendOnce(HttpRequest request) {
        return client.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenApply(resp -> {
                    if (resp.statusCode() != 200) return new Attempt(resp.statusCode(), null);
                    String text = JsonUtil.extractAllText(resp.body()).trim();
                    return new Attempt(200, text.isEmpty() ? null : text);
                })
                .exceptionally(err -> new Attempt(-1, null));
    }

    public String model() { return model; }

    private String fallback() {
        return FALLBACK_LINES[ThreadLocalRandom.current().nextInt(FALLBACK_LINES.length)];
    }

    /** 組 Gemini generateContent 的請求 JSON。 */
    static String buildRequestBody(List<Message> history, String systemPrompt) {
        StringBuilder sb = new StringBuilder();
        sb.append("{");
        if (systemPrompt != null && !systemPrompt.isBlank()) {
            sb.append("\"systemInstruction\":{\"parts\":[{\"text\":\"")
              .append(JsonUtil.escape(systemPrompt)).append("\"}]},");
        }
        sb.append("\"contents\":[");
        for (int i = 0; i < history.size(); i++) {
            Message m = history.get(i);
            if (i > 0) sb.append(",");
            sb.append("{\"role\":\"").append("model".equals(m.role()) ? "model" : "user")
              .append("\",\"parts\":[{\"text\":\"").append(JsonUtil.escape(m.text())).append("\"}]}");
        }
        sb.append("],");
        // 溫度 0.8 讓角色講話有變化；上限 512 tokens 避免回覆太長燒錢。
        sb.append("\"generationConfig\":{\"temperature\":0.8,\"maxOutputTokens\":512}");
        sb.append("}");
        return sb.toString();
    }
}
