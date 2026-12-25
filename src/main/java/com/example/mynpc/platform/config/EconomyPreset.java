package com.example.mynpc.platform.config;

import java.util.List;

/**
 * 第七步 7b/7c 模板層資料：交易清單、交付任務池、秘密。
 * 來源：NPC 模板 JSON 的 trades / questPool / depth.secret(s)，
 * 或四位商人範例的內建預設。生成時複製進活體 NBT，改模板不影響已生成的 NPC。
 * 錢和物品只由程式管：AI 回傳什麼都改不了這裡的數字。
 */
public record EconomyPreset(List<TradeDef> trades, List<QuestDef> quests,
                            List<SecretDef> secrets, boolean canTrade, boolean canHire,
                            ItemDef bonusItem, int bonusAffinity,
                            HireDef hire, java.util.Map<String, String> hireLines,
                            java.util.Map<String, String> equipment,
                            boolean canRevive, int reviveCostTier, boolean permanentDeath,
                            String factionId) {

    public static final EconomyPreset EMPTY =
            new EconomyPreset(List.of(), List.of(), List.of(), false, false, null, 0, null, java.util.Map.of(), java.util.Map.of(), false, 1, false, "none");

    /** 舊呼叫相容：canTrade 依有無交易表、canHire 預設 false。 */
    public EconomyPreset(List<TradeDef> trades, List<QuestDef> quests, List<SecretDef> secrets) {
        this(trades, quests, secrets, trades != null && !trades.isEmpty(), false, null, 0, null, java.util.Map.of(), java.util.Map.of(), false, 1, false, "none");
    }

    public EconomyPreset(List<TradeDef> trades, List<QuestDef> quests, List<SecretDef> secrets,
                         boolean canTrade, boolean canHire, ItemDef bonusItem, int bonusAffinity) {
        this(trades, quests, secrets, canTrade, canHire, bonusItem, bonusAffinity, null, java.util.Map.of(), java.util.Map.of(), false, 1, false, "none");
    }

    /** 僱傭條件（7d）：價格/時長程式管，AI 只演台詞，改不了數字。 */
    public record HireDef(ItemDef price, int durationMinutes, boolean renewable, int maxRenewals,
                          boolean combat, int followDistance, boolean teleportCatchUp,
                          int minAffinity, int refuseAtPatiencePercent) {
        public HireDef clamped() {
            return new HireDef(price == null ? null : price.clamped(),
                    Math.max(1, Math.min(480, durationMinutes)), renewable,
                    Math.max(0, Math.min(24, maxRenewals)), combat,
                    Math.max(2, Math.min(8, followDistance)), teleportCatchUp,
                    Math.max(-100, Math.min(100, minAffinity)),
                    Math.max(0, Math.min(100, refuseAtPatiencePercent)));
        }
        public boolean valid() { return price != null && !price.item().isBlank(); }
    }

    public String hireLine(String key, String fallback) {
        String v = hireLines == null ? null : hireLines.get(key);
        return v == null || v.isBlank() ? fallback : v;
    }

    public record ItemDef(String item, int count) {
        public ItemDef clamped() {
            return new ItemDef(item == null ? "" : item.strip(),
                    Math.max(1, Math.min(64, count)));
        }
    }

    /** buy=玩家付的、buyB=第二種付款（可 null）、sell=玩家拿到的、maxUses=補貨前次數。 */
    public record TradeDef(ItemDef buy, ItemDef buyB, ItemDef sell, int maxUses,
                           String restock) {
        public TradeDef clamped() {
            return new TradeDef(buy.clamped(), buyB == null ? null : buyB.clamped(),
                    sell.clamped(), Math.max(1, Math.min(64, maxUses)), // 1.13 防呆上限 64
                    "never".equals(restock) ? "never" : "daily");
        }
    }

    /** 交付任務：need 交什麼、reward 給什麼、affinity 好感獎勵（上限 10）、cooldownDays 冷卻天數。 */
    /** 任務鏈：requiresQuestId=前置（完成才解鎖，空=無）；nextQuestId=完成後自動接的下一段（空=鏈尾）。 */
    public record QuestDef(String id, ItemDef need, ItemDef reward, int affinity,
                           int cooldownDays, String title,
                           String requiresQuestId, String nextQuestId,
                           String offerLine, String completeLine) {
        public QuestDef(String id, ItemDef need, ItemDef reward, int affinity, int cooldownDays,
                        String title, String requiresQuestId, String nextQuestId) {
            this(id, need, reward, affinity, cooldownDays, title, requiresQuestId, nextQuestId, "", "");
        }
        public QuestDef(String id, ItemDef need, ItemDef reward, int affinity,
                        int cooldownDays, String title) {
            this(id, need, reward, affinity, cooldownDays, title, "", "");
        }
        public QuestDef clamped() {
            return new QuestDef(id == null ? "" : id.strip(), need.clamped(),
                    reward.clamped(), Math.max(0, Math.min(10, affinity)),
                    Math.max(1, Math.min(30, cooldownDays)),
                    title == null ? "" : title.strip(),
                    requiresQuestId == null ? "" : requiresQuestId.strip(),
                    nextQuestId == null ? "" : nextQuestId.strip(), line(offerLine), line(completeLine));
        }
        private static String line(String s) {
            String t = s == null ? "" : s.strip();
            return t.length() > 120 ? t.substring(0, 120) : t;
        }
        public boolean hasNext() { return nextQuestId != null && !nextQuestId.isBlank(); }
        public boolean hasRequires() { return requiresQuestId != null && !requiresQuestId.isBlank(); }
    }

    /**
     * 秘密：topic 話題名、truth 真相、revealAffinity 好感門檻、evade 迴避台詞。
     * 未達門檻 prompt 只給 topic＋evade，真相字串根本不送出（真金鑰測試結論）。
     */
    public record SecretDef(String topic, String truth, int revealAffinity, String evade) {
        public SecretDef(String topic, String truth, int revealAffinity) {
            this(topic, truth, revealAffinity, "");
        }

        public SecretDef clamped() {
            return new SecretDef(topic == null ? "" : topic.strip(),
                    truth == null ? "" : truth.strip(),
                    Math.max(-100, Math.min(100, revealAffinity)),
                    evade == null ? "" : evade.strip());
        }
    }

    public EconomyPreset clamped() {
        return new EconomyPreset(
                trades == null ? List.of() : trades.stream().limit(24).map(TradeDef::clamped).toList(),
                quests == null ? List.of() : quests.stream().limit(8).map(QuestDef::clamped).toList(),
                secrets == null ? List.of() : secrets.stream().limit(4).map(SecretDef::clamped).toList(),
                canTrade, canHire, bonusItem == null ? null : bonusItem.clamped(),
                Math.max(-100, Math.min(100, bonusAffinity)),
                hire == null ? null : hire.clamped(),
                hireLines == null ? java.util.Map.of() : java.util.Map.copyOf(hireLines),
                equipment == null ? java.util.Map.of() : java.util.Map.copyOf(equipment),
                canRevive, Math.max(1, Math.min(3, reviveCostTier)), permanentDeath,
                com.example.mynpc.core.Factions.sanitize(factionId));
    }

    private static ItemDef em(int n) { return new ItemDef("minecraft:emerald", n); }
    private static ItemDef it(String id, int n) { return new ItemDef("minecraft:" + id, n); }
    private static TradeDef tr(int emeralds, String sell, int count, int maxUses) {
        return new TradeDef(em(emeralds), null, it(sell, count), maxUses, "daily");
    }

    /** 四位商人範例的內建交易表＋任務池（模板沒寫 trades/questPool 時用；寫了就以模板為準，寫空陣列=不賣/不給任務）。 */
    public static EconomyPreset builtin(String templateId) {
        return switch (templateId == null ? "" : templateId) {
            case "merchant_ama" -> new EconomyPreset(
                    List.of(tr(1, "apple", 4, 12), tr(1, "bread", 2, 12),
                            tr(1, "torch", 8, 12), tr(1, "sugar", 6, 12),
                            // 1.16.2 真機回報：交易就單一綠寶石，不再小麥+綠寶石換蛋糕；牛奶桶直接上架看得到
                            tr(3, "cake", 1, 4), tr(2, "milk_bucket", 1, 4)),
                    List.of(new QuestDef("ama_coal", it("coal", 8), em(2), 5, 3, "攤子缺煤炭（1/2）", "", "ama_wheat"),
                            new QuestDef("ama_wheat", it("wheat", 16), it("bread", 4), 3, 2, "幫阿嬤收小麥（2/2）", "ama_coal", "")),
                    List.of(), true, false, it("sugar", 1), 30);
            case "villager_mimi" -> new EconomyPreset(
                    List.of(tr(1, "bread", 3, 16), tr(2, "cake", 1, 4),
                            tr(1, "pumpkin_pie", 2, 8), tr(1, "cookie", 8, 12)),
                    List.of(new QuestDef("mimi_wheat", it("wheat", 12), it("bread", 6), 4, 2, "麵粉不夠了"),
                            new QuestDef("mimi_egg", it("egg", 6), it("cake", 1), 5, 3, "蛋糕缺雞蛋")),
                    List.of());
            case "blacksmith_hammer" -> new EconomyPreset(
                    List.of(tr(3, "iron_ingot", 2, 8), tr(2, "iron_pickaxe", 1, 4),
                            tr(1, "coal", 8, 12), tr(4, "iron_sword", 1, 4)),
                    List.of(new QuestDef("hammer_coal", it("coal", 16), em(3), 5, 3, "爐子要煤炭"),
                            new QuestDef("hammer_iron", it("raw_iron", 8), it("iron_ingot", 4), 4, 3, "幫忙收粗鐵")),
                    List.of());
            case "veteran_cook_guoye" -> new EconomyPreset(
                    List.of(tr(1, "baked_potato", 4, 16), tr(1, "cooked_beef", 2, 8),
                            tr(1, "mushroom_stew", 1, 8), tr(2, "cooked_porkchop", 3, 8)),
                    List.of(new QuestDef("guoye_potato", it("potato", 12), it("baked_potato", 6), 4, 2, "攤子缺馬鈴薯"),
                            new QuestDef("guoye_carrot", it("carrot", 12), em(2), 3, 2, "幫鍋爺收紅蘿蔔")),
                    List.of());
            case "mercenary_kai" -> new EconomyPreset(List.of(), List.of(), List.of(),
                    false, true, null, 0);
            case "jingjing" -> new EconomyPreset(List.of(), List.of(), List.of(),
                    false, false, null, 0);
            default -> EMPTY;
        };
    }
}
