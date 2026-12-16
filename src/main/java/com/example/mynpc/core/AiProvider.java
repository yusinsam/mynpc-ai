package com.example.mynpc.core;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * AI 供應商介面。先只實作 GeminiProvider，之後要換 OpenAI 相容格式或本地 Ollama，
 * 新寫一個實作就好，其他程式不用改。
 *
 * 鐵律（組長結論）：chat() 必須是非同步的，絕不在 Minecraft 主執行緒等 API。
 * 呼叫端拿到結果後，用 server.execute(...) 切回主執行緒再操作 NPC。
 * 失敗時不丟例外，回傳備援台詞，遊戲不能因為 API 掛掉而崩。
 */
public interface AiProvider {
    default int lastErrorStatus() { return 0; }
    /**
     * @param history      最近對話（舊到新），最後一句通常是玩家剛說的話
     * @param systemPrompt 世界觀＋人設＋記憶組成的系統提示（PromptBuilder 產生）
     * @return 模型回覆原文（預期是 {"say":...,"action":...} JSON，解析交給 PromptBuilder）
     */
    CompletableFuture<String> chat(List<Message> history, String systemPrompt);

    /**
     * 嚴格版：失敗（逾時、HTTP 錯誤、空回覆、安全過濾）回傳 null，
     * 不回備援台詞。記憶摘要壓縮必須用這個——把備援台詞當摘要存入
     * 會把 NPC 記憶洗掉（1.1 修復，審查第 14 項）。
     * 預設實作直接用 chat()（Mock 不會失敗，適用）。
     */
    default CompletableFuture<String> chatStrict(List<Message> history, String systemPrompt) {
        return chat(history, systemPrompt);
    }
}
