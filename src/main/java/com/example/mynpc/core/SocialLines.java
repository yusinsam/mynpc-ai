package com.example.mynpc.core;

import java.util.ArrayList;
import java.util.List;

/**
 * NPC 之間不呼叫 AI 的台詞（core 純 Java）：打招呼、回話、害怕、談論聽說的事。
 * 依關係、特質、情緒、時間與天氣挑句子；seed 由呼叫端給，同一組輸入結果固定，方便測試。
 */
public final class SocialLines {
    private SocialLines() {
    }

    /** @param dayTime 0–23999；@param family/@param business 關係標籤 */
    public record Scene(List<String> traits, Depth.Emotion emotion, boolean family, boolean business,
                        boolean close, long dayTime, boolean raining, int seed) {}

    public static String greet(Scene s, String other) {
        List<String> pool = new ArrayList<>();
        if (s.emotion() == Depth.Emotion.IRRITATED) add(pool, "{o}，今天別惹我。", "嗯，{o}。沒事的話我先忙。");
        else if (s.emotion() == Depth.Emotion.SAD) add(pool, "{o}……沒什麼，只是有點累。", "{o}，有空陪我坐一下嗎？");
        else if (s.emotion() == Depth.Emotion.SCARED) add(pool, "{o}，你剛剛有沒有聽到什麼？", "{o}，還好你在。");
        else {
            if (s.family()) add(pool, "{o}，吃過了沒？", "{o}，晚點早些回家。", "{o}，衣服多穿一件。");
            if (s.business()) add(pool, "{o}，上次那批貨還行吧？", "{o}，最近生意怎麼樣？");
            if (s.close()) add(pool, "{o}！正想找你呢。", "{o}，改天一起喝一杯。");
            if (s.raining()) add(pool, "{o}，這雨不知道要下到什麼時候。", "{o}，鞋子都濕了吧？");
            if (s.dayTime() < 3000) add(pool, "早啊，{o}。", "{o}，這麼早就起來了？");
            else if (s.dayTime() >= 11000) add(pool, "{o}，忙完啦？", "天快黑了，{o}，路上小心。");
            else add(pool, "{o}，忙著呢？", "{o}，今天還順利嗎？", "喲，{o}。");
        }
        if (Traits.has(s.traits(), "quiet")) return pick(s.seed(), "嗯，{o}。", "{o}。").replace("{o}", other);
        if (Traits.has(s.traits(), "chatty") && s.emotion() != Depth.Emotion.IRRITATED)
            add(pool, "{o}！你一定不相信我今天看到什麼。", "{o}，來來來，聊兩句再走。");
        return pick(s.seed(), pool.toArray(String[]::new)).replace("{o}", other);
    }

    /** @param affinity 回話的人怎麼看對方 */
    public static String reply(Scene s, int affinity) {
        if (affinity <= -20) return pick(s.seed(), "……有事嗎？", "嗯。", "我趕時間。");
        if (Traits.has(s.traits(), "quiet")) return pick(s.seed(), "嗯。", "還行。", "你也是。");
        if (s.emotion() == Depth.Emotion.IRRITATED) return pick(s.seed(), "別提了，煩著呢。", "改天再說吧。");
        if (s.emotion() == Depth.Emotion.SAD) return pick(s.seed(), "還好……謝謝你問。", "提不起勁啊。");
        if (Traits.has(s.traits(), "chatty")) return pick(s.seed(), "哎，說來話長，你先坐！", "可不是嘛，我跟你說——", "你來得正好！");
        if (affinity >= 50) return pick(s.seed(), "看到你就好多了。", "老樣子，有你在就行。");
        return pick(s.seed(), "老樣子。", "還過得去，你呢？", "是啊，慢慢來。", "託你的福。");
    }

    /** 兩人都聽說過的同一件事。desc 是事實表的結構化描述，不是 AI 文字。 */
    public static String topic(int seed, String other, String desc) {
        return pick(seed, "{o}，{d}，你也聽說了吧？", "欸{o}，{d}，大家都在講。", "{o}，你知道{d}嗎？")
                .replace("{o}", other).replace("{d}", desc);
    }

    /** @param toSubject 回話的人怎麼看當事人；@param good 是不是好事 */
    public static String opinion(int seed, int toSubject, boolean good) {
        if (toSubject >= 20) return good ? pick(seed, "聽說了，我替他高興。", "他值得有人幫一把。")
                : pick(seed, "聽說了，想到就氣。", "誰敢動他，我第一個不答應。");
        if (toSubject <= -20) return good ? pick(seed, "哼，運氣好罷了。", "幫他？何必呢。")
                : pick(seed, "說實話，我不意外。", "他自己也該檢討。");
        return good ? pick(seed, "真的？那還不錯。", "這年頭還有這種人。")
                : pick(seed, "有聽說，最近小心點。", "怎麼會這樣。");
    }

    public static String fear(int seed, List<String> traits, String other) {
        if (Traits.has(traits, "timid")) return pick(seed, "（看到{o}，整個人縮了一下）我、我先走了……",
                "（躲到一邊）{o}來了……別看我、別看我。").replace("{o}", other);
        if (Traits.has(traits, "quiet")) return pick(seed, "（低下頭，不敢看{o}）", "（往旁邊讓了一步）……").replace("{o}", other);
        if (Traits.has(traits, "cunning")) return pick(seed, "哎呀，{o}！今天氣色真好，需要什麼儘管說。",
                "（堆起笑臉）{o}，我可什麼都沒說啊。").replace("{o}", other);
        return pick(seed, "（看到{o}，下意識站直）我、我什麼都沒做，我是良民！",
                "{o}……您、您忙，我不打擾。", "（壓低聲音）是{o}，小聲點。").replace("{o}", other);
    }

    public static String meet(int seed, String other) {
        return pick(seed, "老是碰到你，我們認識一下吧，{o}是嗎？", "你就是{o}？常看到你在附近。",
                "{o}對吧？以後多照應。").replace("{o}", other);
    }

    private static void add(List<String> pool, String... lines) {
        pool.addAll(List.of(lines));
    }

    private static String pick(int seed, String... lines) {
        return lines[Math.floorMod(seed, lines.length)];
    }
}
