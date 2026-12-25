package com.example.mynpc.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 每隻 NPC 各自的記憶（差異化功能），但設上限避免變 Token 黑洞（組長結論）：
 * 兩層——最近 10 輪對話滑動視窗 ＋ 一段 400 字以內的摘要。
 * 不碰向量資料庫。滿 10 輪時，呼叫端把 compressible() 那幾輪拿去問 LLM，
 * 用 applySummaryKeeping() 存回來，最近 3 輪原文保留。
 *
 * 存檔（NBT）由 platform 層負責：摘要用 getSummary()、最近對話用
 * exportHistoryJson() 拿出去存進 entity NBT，載入時 load() 還原。
 */
public final class MemoryStore {
    public static final int MAX_ROUNDS = 10;
    public static final int MAX_SUMMARY_CHARS = 400;
    /** 壓摘要時最近這幾輪原文留著，不會剛聊完就只剩摘要、接不上話。 */
    public static final int KEEP_ROUNDS = 3;

    private final Map<String, Deque<Message>> windows = new ConcurrentHashMap<>();
    private final Map<String, String> summaries = new ConcurrentHashMap<>();

    /** 記一輪對話（玩家一句＋NPC 一句）。超過 10 輪自動丟最舊的。 */
    public void addExchange(String npcId, String playerText, String npcSay) {
        addExchange(npcId, playerText, npcSay, "");
    }

    /** 1.4 多人修正：歷史每句帶說話者名字，NPC 分得清誰說過什麼、對不同人守口。 */
    public void addExchange(String npcId, String playerText, String npcSay, String speaker) {
        Deque<Message> window = windows.computeIfAbsent(npcId, k -> new ArrayDeque<>());
        synchronized (window) {
            window.addLast(Message.user(playerText, speaker));
            window.addLast(Message.model(npcSay));
            while (window.size() > MAX_ROUNDS * 2) window.pollFirst();
        }
    }

    /** 最近對話（舊到新），直接餵給 AiProvider.chat()。 */
    public List<Message> getHistory(String npcId) {
        Deque<Message> window = windows.get(npcId);
        if (window == null) return List.of();
        synchronized (window) { return new ArrayList<>(window); }
    }

    public int roundCount(String npcId) {
        Deque<Message> window = windows.get(npcId);
        if (window == null) return 0;
        synchronized (window) { return window.size() / 2; }
    }

    public String getSummary(String npcId) {
        return summaries.getOrDefault(npcId, "");
    }

    /** 視窗滿了就該壓縮成摘要了。 */
    public boolean needsSummary(String npcId) {
        return roundCount(npcId) >= MAX_ROUNDS;
    }

    /**
     * 產生「請 LLM 把舊對話壓成摘要」的 prompt。
     * 實際呼叫由呼叫端做（platform 層非同步呼叫 AiProvider），這裡只組文字。
     */
    public String buildSummaryPrompt(String npcId, NpcData npc) {
        return buildSummaryPrompt(npcId, npc, getHistory(npcId));
    }

    /** 用指定快照組摘要 prompt（壓縮期間新進的對話不在快照裡，不會被吃掉）。 */
    public String buildSummaryPrompt(String npcId, NpcData npc, List<Message> snapshot) {
        StringBuilder sb = new StringBuilder();
        sb.append("你是記憶整理員。以下是 NPC「").append(npc.name)
          .append("」與玩家的對話紀錄。\n");
        String old = getSummary(npcId);
        if (!old.isBlank()) sb.append("既有摘要：").append(old).append("\n");
        sb.append("對話紀錄：\n");
        for (Message m : snapshot) {
            sb.append("user".equals(m.role()) ? (m.speaker().isBlank() ? "玩家：" : "玩家[" + m.speaker() + "]：") : npc.name + "：")
              .append(m.text()).append("\n");
        }
        sb.append("請把既有摘要和這段對話合併成一段").append(MAX_SUMMARY_CHARS)
          .append("字以內的中文摘要，只保留重要事實（玩家的名字、承諾、關係變化、重要事件），")
          .append("丟掉寒暄。只回摘要本身，不要 code fence、不要加任何說明。");
        return sb.toString();
    }

    /** 這次要壓進摘要的訊息：最近 {@link #KEEP_ROUNDS} 輪以外的全部。 */
    public List<Message> compressible(String npcId) {
        List<Message> all = getHistory(npcId);
        return List.copyOf(all.subList(0, Math.max(0, all.size() - KEEP_ROUNDS * 2)));
    }

    /** 存回新摘要（自動截到上限）並清空視窗，重新開始記。 */
    public void applySummary(String npcId, String newSummary) {
        String s = newSummary == null ? "" : newSummary.strip();
        if (s.length() > MAX_SUMMARY_CHARS) s = s.substring(0, MAX_SUMMARY_CHARS);
        summaries.put(npcId, s);
        Deque<Message> window = windows.get(npcId);
        if (window != null) synchronized (window) { window.clear(); }
    }

    /**
     * 1.1：存回摘要，但只移除「被壓縮的那幾輪」（snapshotSize 則訊息），
     * 壓縮期間新進視窗的對話保留，不被清空吃掉（審查第 14 項）。
     */
    public void applySummaryKeeping(String npcId, String newSummary, int snapshotSize) {
        String s = newSummary == null ? "" : newSummary.strip();
        if (s.length() > MAX_SUMMARY_CHARS) s = s.substring(0, MAX_SUMMARY_CHARS);
        summaries.put(npcId, s);
        Deque<Message> window = windows.get(npcId);
        if (window != null) {
            synchronized (window) {
                for (int i = 0; i < snapshotSize && !window.isEmpty(); i++) window.pollFirst();
            }
        }
    }

    /** 從存檔還原（platform 層讀完 NBT/JSON 後呼叫）。 */
    public void load(String npcId, String summary, List<Message> history) {
        if (summary != null && !summary.isBlank()) summaries.put(npcId, summary);
        Deque<Message> window = windows.computeIfAbsent(npcId, k -> new ArrayDeque<>());
        synchronized (window) {
            window.clear();
            if (history != null) {
                int from = Math.max(0, history.size() - MAX_ROUNDS * 2);
                for (int i = from; i < history.size(); i++) window.addLast(history.get(i));
            }
        }
    }


    /** 最近對話匯出成 JSON 字串（platform 存進 NBT 用）：[{"role":"user","text":"..."},...] */
    public String exportHistoryJson(String npcId) {
        StringBuilder sb = new StringBuilder("[");
        List<Message> history = getHistory(npcId);
        for (int i = 0; i < history.size(); i++) {
            if (i > 0) sb.append(',');
            Message m = history.get(i);
            sb.append("{\"role\":\"").append(JsonUtil.escape(m.role()))
              .append("\",\"speaker\":\"").append(JsonUtil.escape(m.speaker()))
              .append("\",\"text\":\"").append(JsonUtil.escape(m.text())).append("\"}");
        }
        return sb.append(']').toString();
    }

    /** 解析 exportHistoryJson() 的格式。壞資料回傳空清單，不丟例外（舊存檔也要能讀）。 */
    public static List<Message> parseHistoryJson(String json) {
        List<Message> out = new ArrayList<>();
        if (json == null || json.isBlank()) return out;
        int i = 0;
        while (i < json.length()) {
            int start = json.indexOf('{', i);
            if (start < 0) break;
            // 找配對的 }（跳過字串裡的括號與跳脫）
            int depth = 0, j = start;
            boolean inStr = false;
            for (; j < json.length(); j++) {
                char c = json.charAt(j);
                if (inStr) {
                    if (c == '\\') j++;
                    else if (c == '"') inStr = false;
                } else if (c == '"') inStr = true;
                else if (c == '{') depth++;
                else if (c == '}' && --depth == 0) break;
            }
            if (j >= json.length()) break;
            java.util.Map<String, String> m = JsonUtil.parseFlatObject(json.substring(start, j + 1));
            String text = m.get("text");
            if (text != null) {
                out.add("model".equals(m.get("role")) ? Message.model(text) : Message.user(text, m.getOrDefault("speaker", "")));
            }
            i = j + 1;
        }
        return out;
    }

    /**
     * Mock 模式的規則式假摘要：不呼叫 AI，把既有摘要＋玩家說過的話拼接，超過上限丟掉最舊的。
     * 只用來驗證「滿 10 輪 → 壓摘要 → 存檔 → 重啟還在」的管線，
     * 真摘要品質要 Gemini 模式才有。
     */
    public String buildFakeSummary(String npcId) {
        StringBuilder sb = new StringBuilder();
        String old = getSummary(npcId);
        if (!old.isBlank()) sb.append(old).append(' ');
        sb.append("玩家說過：");
        boolean first = true;
        for (Message m : compressible(npcId)) {
            if (!"user".equals(m.role())) continue;
            if (!first) sb.append('、');
            sb.append(m.speaker().isBlank() ? m.text() : "[" + m.speaker() + "]" + m.text());
            first = false;
        }
        String s = sb.toString().strip();
        return s.length() > MAX_SUMMARY_CHARS ? s.substring(s.length() - MAX_SUMMARY_CHARS) : s;
    }

    /** 伺服器停止時清掉全部記憶（靜態狀態生命週期，審查第 13 項）。 */
    public void forgetAll() {
        windows.clear();
        summaries.clear();
    }

    /** NPC 被刪除（或 /mynpc forget）時清掉記憶。 */
    public void forget(String npcId) {
        windows.remove(npcId);
        summaries.remove(npcId);
    }
}
