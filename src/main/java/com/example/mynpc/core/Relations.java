package com.example.mynpc.core;

import java.util.List;

/**
 * 1.5 關係網資料模型（core 純 Java，不碰 Minecraft）。
 * 關係是有向邊：A 眼中的 B，雙向不對稱（磚頭敬佩凱、凱對磚頭有距離感）。
 * 關係變化只走程式規則，AI 只負責把關係講得像人話（設計總原則 1）。
 */
public final class Relations {
    private Relations() {
    }

    public static final int MAX_EDGES = 32;
    public static final int MAX_KNOWN_FACTS = 16;

    /** 意見因子（WorldBox 意見公式借鑑）：分數要有理由清單，不存黑盒單一分數。 */
    public record Factor(String name, int value) {
        public Factor {
            name = name == null || name.isBlank() ? "未命名因子" : name.substring(0, Math.min(24, name.length()));
            value = Math.max(-100, Math.min(100, value));
        }
    }

    /**
     * 一條有向邊。affinity 不直接存：由 factors 動態加總（夾限 -100~100），
     * 顯示時再疊特質等即時因子（Traits.opinionFactors）。
     * toUuid 為空字串 = pending；gone = 對方已離開，邊保留改過去式。
     */
    public record Edge(String toUuid, String toTemplateId, String toName, List<Factor> factors,
                       String type, List<String> tags, String note,
                       List<String> knownFacts, boolean gone) {
        public Edge {
            toUuid = toUuid == null ? "" : toUuid;
            toTemplateId = toTemplateId == null ? "" : toTemplateId;
            toName = toName == null ? "" : toName;
            factors = factors == null || factors.isEmpty() ? List.of(new Factor("初始關係", 0))
                    : List.copyOf(factors.subList(0, Math.min(12, factors.size())));
            type = type == null ? "" : type.substring(0, Math.min(20, type.length()));
            tags = tags == null ? List.of() : List.copyOf(tags.subList(0, Math.min(4, tags.size())));
            note = note == null ? "" : note.substring(0, Math.min(120, note.length()));
            knownFacts = knownFacts == null ? List.of()
                    : List.copyOf(knownFacts.subList(Math.max(0, knownFacts.size() - MAX_KNOWN_FACTS),
                            knownFacts.size()));
        }

        /** 相容建構子：單一初始值轉成「初始關係」因子。 */
        public Edge(String toUuid, String toTemplateId, String toName, int affinity,
                    String type, List<String> tags, String note,
                    List<String> knownFacts, boolean gone) {
            this(toUuid, toTemplateId, toName,
                    List.of(new Factor("初始關係", Math.max(-100, Math.min(100, affinity)))),
                    type, tags, note, knownFacts, gone);
        }

        /** 因子動態加總（不含特質即時因子）。 */
        public int affinity() {
            int sum = 0;
            for (Factor f : factors) sum += f.value();
            return Math.max(-100, Math.min(100, sum));
        }

        public boolean pending() {
            return toUuid.isBlank();
        }

        public Edge bind(String uuid, String name) {
            return new Edge(uuid, toTemplateId, name == null || name.isBlank() ? toName : name,
                    factors, type, tags, note, knownFacts, false);
        }

        /** 上帝設定：整組因子換成單一「上帝設定」因子（拆解仍看得到來源）。 */
        public Edge withAffinity(int value) {
            return new Edge(toUuid, toTemplateId, toName,
                    List.of(new Factor("上帝設定", Math.max(-100, Math.min(100, value)))),
                    type, tags, note, knownFacts, gone);
        }

        /** 事件增減：合併進同名因子，沒有就新增；總和由 affinity() 動態算。 */
        public Edge withFactorDelta(String factorName, int delta) {
            java.util.List<Factor> next = new java.util.ArrayList<>();
            boolean merged = false;
            for (Factor f : factors) {
                if (f.name().equals(factorName)) { next.add(new Factor(factorName, f.value() + delta)); merged = true; }
                else next.add(f);
            }
            if (!merged) next.add(new Factor(factorName, delta));
            return new Edge(toUuid, toTemplateId, toName, next, type, tags, note, knownFacts, gone);
        }

        public Edge withGone(boolean value) {
            return new Edge(toUuid, toTemplateId, toName, factors, type, tags, note, knownFacts, value);
        }

        public Edge withFact(String factId) {
            if (knownFacts.contains(factId)) return this;
            java.util.List<String> next = new java.util.ArrayList<>(knownFacts);
            next.add(factId);
            return new Edge(toUuid, toTemplateId, toName, factors, type, tags, note, next, gone);
        }

        public boolean hasTag(String tag) {
            return tags.contains(tag);
        }

        /** 因子拆解文字（上帝視角/relation 指令用）：每行「因子名 +N」，含即時因子。 */
        public String breakdown(List<Factor> liveFactors) {
            StringBuilder sb = new StringBuilder();
            int sum = 0;
            for (Factor f : factors) { sb.append("\n  ").append(f.name()).append(" ").append(f.value() >= 0 ? "+" : "").append(f.value()); sum += f.value(); }
            if (liveFactors != null) for (Factor f : liveFactors) {
                sb.append("\n  ").append(f.name()).append(" ").append(f.value() >= 0 ? "+" : "").append(f.value()).append("（即時）");
                sum += f.value();
            }
            sb.append("\n  合計 ").append(Math.max(-100, Math.min(100, sum)));
            return sb.toString();
        }
    }

    /** affinity 轉態度詞（數字永遠不進 Prompt，設計 3.1）。 */
    public static String attitudeWord(int affinity) {
        if (affinity >= 50) return "很親近";
        if (affinity >= 20) return "有好感";
        if (affinity > -20) return "";
        if (affinity > -50) return "有點不對付";
        return "很不喜歡";
    }
}
