package com.example.mynpc.core;

import java.util.Map;

/**
* 把世界觀＋NPC 人設＋記憶摘要組成 system prompt，
* 並解析模型回的固定 JSON：{"say":"...","action":"NONE|FOLLOW|STOP"}
* （組長結論：砍 MCP，用固定 JSON + switch-case 執行動作。）
*/
public final class PromptBuilder {
private PromptBuilder() {}

public enum Action { NONE, FOLLOW, STOP, STAY, PATROL, WANDER, HOME}

/** 解析後的模型回覆：say 是要講的話，action 是要做的動作。 */
public record Reply(String say, Action action) {}

/**
* 組 system prompt。任何一段是空的就跳過，不留空標題。
* @param worldPrompt 世界觀（歷史、勢力、魔法/科技規則…），可為空
* @param npc 這隻 NPC 的定義
* @param memorySummary 記憶摘要（400 字內），可為空
*/
public static String buildSystemPrompt(String worldPrompt, NpcData npc, String memorySummary) {
return buildSystemPrompt(worldPrompt, npc, memorySummary, "");
}

/** D1：多一段情緒＋耐心描述句（Depth.promptSentence 加工，≤80 字、數字不出現）。 */
public static String buildSystemPrompt(String worldPrompt, NpcData npc, String memorySummary,
                                       String depthSentence) {
StringBuilder sb = new StringBuilder();
sb.append("在 Minecraft 世界扮演以下角色，完全入戲，不提 AI/語言模型。\n");
if (worldPrompt!= null &&!worldPrompt.isBlank()) {
sb.append("\n== 世界觀 ==\n").append(worldPrompt.strip()).append("\n");
}
sb.append("\n== 你的身分 ==\n");
sb.append("名字：").append(npc.name).append("\n");
if (!npc.profession.isBlank()) sb.append("職業：").append(npc.profession).append("\n");
if (!npc.personaPrompt.isBlank()) sb.append(npc.personaPrompt.strip()).append("\n");
if (memorySummary!= null &&!memorySummary.isBlank()) {
sb.append("\n== 你記得的事 ==\n").append(memorySummary.strip()).append("\n");
}
sb.append("\n== 回覆 ==\n1. 合身分口吻，1-3句。\n2. 只回一行 JSON，不要 code fence（不要 ```）、不要 Markdown、不要前後說明：{\"say\":\"話\",\"action\":\"NONE\"}\n3. action 七選一：NONE不動 FOLLOW跟隨 STOP停下 STAY守崗 PATROL巡邏 WANDER遊走 HOME回去；玩家明說才換動作，否則 NONE。\n4. 被要求做違背底線的事直接拒絕，不用迴避台詞帶過；玩家求助時至少一句給具體做法或步驟。\n");
if (depthSentence != null && !depthSentence.isBlank()) {
sb.append(depthSentence.strip()).append("\n");
}
return sb.toString();
}

/**
* 解析模型回覆。容錯優先：模型沒照格式回，就把全文當 say、action=NONE，
* 絕不因為格式壞掉就讓 NPC 啞巴或遊戲出錯。
*/
public static Reply parseReply(String raw) {
if (raw == null || raw.isBlank()) return new Reply("……", Action.NONE);
String text = raw.strip();
// 模型有時會包 ```json... ```，先剝掉。
if (text.startsWith("```")) {
int firstNl = text.indexOf('\n');
int lastFence = text.lastIndexOf("```");
if (firstNl >= 0 && lastFence > firstNl) text = text.substring(firstNl + 1, lastFence).strip();
}
// 只取第一個 { 到最後一個}，前後雜訊丟掉。
int start = text.indexOf('{');
int end = text.lastIndexOf('}');
if (start >= 0 && end > start) {
Map<String, String> m = JsonUtil.parseFlatObject(text.substring(start, end + 1));
String say = m.get("say");
if (say!= null &&!say.isBlank()) {
return new Reply(say, parseAction(m.get("action")));
}
}
// 回覆被截斷時 JSON 收不了尾：撈出已經講完的那段話，不把一串符號念給玩家聽
var cutOff = java.util.regex.Pattern.compile("\"say\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)").matcher(text);
if (cutOff.find()) return new Reply(cutOff.group(1).replace("\\n", " ").replace("\\\"", "\"").strip(), Action.NONE);
if (start == 0) return new Reply("", Action.NONE);
return new Reply(text, Action.NONE);
}

private static Action parseAction(String s) {
if (s == null) return Action.NONE;
try { return Action.valueOf(s.strip().toUpperCase());}
catch (IllegalArgumentException e) { return Action.NONE;}
}
}
