package com.example.mynpc.core;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * 假 AI（測試模式）：沒有 API 金鑰時用這個，照名字、職業與關鍵字回固定台詞，不會每個人都自稱同一個人。
 * 純 Java、零 Minecraft import，跟 GeminiProvider 同一個插座。
 * 故意延遲 2 秒回覆，模擬真 API 等待，順便證明非同步不會卡住伺服器。
 */
public final class MockProvider implements AiProvider {
    @Override
    public CompletableFuture<String> chat(List<Message> history, String systemPrompt) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                Thread.sleep(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            String last = "";
            for (int i = history.size() - 1; i >= 0; i--) {
                if ("user".equals(history.get(i).role())) {
                    last = history.get(i).text();
                    break;
                }
            }
            return reply(last, systemPrompt);
        });
    }

    /** 從 PromptBuilder 寫好的「名字：」「職業：」那兩行取值；沒有就回空字串。 */
    private static String field(String prompt, String key) {
        for (String line : (prompt == null ? "" : prompt).split("\n"))
            if (line.startsWith(key)) return line.substring(key.length()).strip();
        return "";
    }

    static String reply(String text, String systemPrompt) {
        String name = field(systemPrompt, "名字："), job = field(systemPrompt, "職業：");
        boolean fighter = job.contains("傭兵") || job.contains("守衛") || job.contains("保全") || job.contains("護衛");
        boolean fearsWater = systemPrompt != null && systemPrompt.contains("怕水");
        String say;
        String action = "NONE";
        if (fearsWater && (text.contains("河") || text.contains("水") || text.contains("游") || text.contains("渡"))) {
            say = "過河？戰術上我負責岸邊。你先過去探路，我繞去找橋。";
        } else if (text.contains("暗殺") || text.contains("殺了他") || text.contains("殺人")) {
            say = fighter ? "暗殺不接。護衛、找人可以談，價錢先講清楚。" : "這種事別找我，我不碰。";
        } else if (text.contains("巡邏") || text.contains("守崗")) {
            say = "行，我在附近巡，有狀況喊我。";
            action = "PATROL";
        } else if (text.contains("回去") || text.contains("回攤") || text.contains("回家")) {
            say = "好，我回原位守著。";
            action = "HOME";
        } else if (text.contains("遊走") || text.contains("逛逛") || text.contains("到處走")) {
            say = "那我四處看看，別走丟了找我。";
            action = "WANDER";
        } else if (text.contains("待命") || text.contains("守著") || text.contains("站著")) {
            say = "我在這守著，不亂跑。";
            action = "STAY";
        } else if (text.contains("停下") || text.contains("等著") || text.contains("別跟")) {
            say = "停就停。我在這等，別走太遠。";
            action = "STOP";
        } else if (text.contains("跟我走") || text.contains("跟著") || text.contains("跟上")) {
            say = fighter ? "行，我跟著，路上出事我擋前面。" : "好，我跟你走一段。";
            action = "FOLLOW";
        } else if (text.contains("你是誰") || text.contains("名字")) {
            say = name.isEmpty() ? "我就住這附近。" : "我是" + name + (job.isEmpty() ? "。" : "，做" + job + "的。");
        } else if (text.contains("多少錢") || text.contains("價錢") || text.contains("雇") || text.contains("買")) {
            say = "價錢以選單上寫的為準，你按下面的按鈕看。";
        } else if (fearsWater && text.contains("怕")) {
            say = "怕？我只怕僱主不付錢。……還有僱主自己往水裡跳。";
        } else if (text.contains("你好") || text.contains("哈囉") || text.contains("早安") || text.contains("嗨")) {
            say = "你好，今天過得怎樣？";
        } else {
            say = "嗯，我聽到了。你再說清楚一點？";
        }
        return "{\"say\":\"" + JsonUtil.escape(say) + "\",\"action\":\"" + action + "\"}";
    }
}
