package com.example.mynpc.core;

/** alpha1.5 魔杖 5 模式（借 Taterzens「先選 NPC 再編輯」＋投影模組木棒手感，
* 操作邏輯自創、不抄程式碼）：預設診斷唯讀防誤觸，Ctrl+滾輪切換。
* 統一極性（組長審查）：左鍵 L＝主要/設定、右鍵 R＝次要/移除。
* 注意：與 alpha1.3「右鍵點地面設站位」相反，站位改左鍵設定、右鍵移除。
* 純邏輯：模式循環＋點擊分流，Server 與 Client 共用同一份判定。 */
public enum WandMode {
INSPECT("看狀態", "左鍵選人、右鍵開編輯"),
PLACE("圈房子", "左鍵點第一角、右鍵點對角（Shift+左鍵半徑8）"),
SPOT("設站位", "左鍵點地面設站位、右鍵移除"),
ROUTE("巡邏路線", "左鍵加巡邏點、右鍵移除巡邏點"),
BIND("派人上班", "左鍵點店選店再點人入店、右鍵點人離店");

public final String label;
public final String hint;
WandMode(String label, String hint) { this.label = label; this.hint = hint;}

public static WandMode fromName(String name) {
if (name!= null) for (WandMode m: values()) if (m.name().equals(name)) return m;
return INSPECT;
}
/** Ctrl+滾輪切換：dir>0 下一個、dir<0 上一個，循環。 */
public WandMode cycle(int dir) {
int n = values().length;
return values()[Math.floorMod(ordinal() + (dir >= 0? 1: -1), n)];
}
public enum Target { BLOCK, NPC, AIR}
/** 點擊分流：左=主要/設定、右=次要/移除（回傳動作代號）。 */
public String actionFor(Target target, boolean leftClick, boolean shift) {
if (target == Target.AIR) {
if (shift && leftClick) return "undo";
if (shift) return "panel";
return "state";
}
if (target == Target.NPC) {
// alpha1.12：只有診斷模式選 NPC；建築/點位/路線點到 NPC 不誤選，綁定模式只綁/解綁
if (leftClick) return switch (this) {
case INSPECT -> "select";
case BIND -> "bind";
default -> "none";
};
return switch (this) {
case INSPECT -> "edit";
case BIND -> "unbind";
default -> "none";
};
}
// BLOCK
if (leftClick) return switch (this) {
case PLACE -> shift? "radius": "corner1";
case SPOT -> "set_spot";
case ROUTE -> "route_add";
case BIND -> "pick_place";
case INSPECT -> "none";
};
return switch (this) {
case PLACE -> "corner2";
case SPOT -> "clear_spot";
case ROUTE -> "route_remove";
case BIND -> "clear_place";
case INSPECT -> "none";
};
}
/** HUD 第一行：模式＋選取對象＋L/R 操作提示。 */
public String hudLine(String selectedNpc, String activePlace) {
StringBuilder sb = new StringBuilder("");
// alpha1.14 選取不殘留混淆：看狀態顯示選取、設站位/路線顯示對象、圈房子/派人上班不顯示舊選取
if (selectedNpc!= null &&!selectedNpc.isBlank()) {
if (this == INSPECT) sb.append("選取：").append(selectedNpc).append(" ");
else if (this == SPOT || this == ROUTE) sb.append("對象：").append(selectedNpc).append(" ");
}
if (this == BIND && activePlace!= null &&!activePlace.isBlank())
sb.append("店面：").append(activePlace).append(" ");
sb.append(label).append("：").append(hint).append("（Ctrl+滾輪切模式）");
return sb.toString();
}
/** 切到圈房子/派人上班清舊選取，避免殘留選錯人；設站位/路線保留對象。 */
public boolean keepsSelection() { return this == INSPECT || this == SPOT || this == ROUTE; }
}
