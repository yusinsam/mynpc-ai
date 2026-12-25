package com.example.mynpc.core;

/** alpha1.5 魔杖 5 模式（借 Taterzens「先選 NPC 再編輯」＋投影模組木棒手感，
* 操作邏輯自創、不抄程式碼）：預設診斷唯讀防誤觸，Ctrl+滾輪切換。
* 統一極性（組長審查）：左鍵 L＝主要/設定、右鍵 R＝次要/移除。
* 注意：與 alpha1.3「右鍵點地面設站位」相反，站位改左鍵設定、右鍵移除。
* 純邏輯：模式循環＋點擊分流，Server 與 Client 共用同一份判定。 */
public enum WandMode {
INSPECT("看狀態", "左鍵點人選他、右鍵點人編輯、右鍵點店開管理頁"),
PLACE("圈房子", "右鍵房子自動圈好、再按右鍵認領；也能左鍵右鍵點兩個角"),
SPOT("設站位", "左鍵點人再點地板、Shift+左鍵加巡邏點、右鍵移除"),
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
// alpha1.16 魔杖瘦身：只循環 看狀態/圈房子/設站位；路線併入設站位 Shift+左鍵，
// 派人上班併入場所成員表。ROUTE/BIND 保留 enum 相容舊存檔，不再進循環。
WandMode[] slim = {INSPECT, PLACE, SPOT};
int i = this == ROUTE || this == BIND ? 2 : ordinal();
return slim[Math.floorMod(i + (dir >= 0 ? 1 : -1), slim.length)];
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
// alpha1.15：看狀態/設站位/巡邏路線左鍵點 NPC 直接選為對象（路線不再死路）；
// 圈房子不誤選，派人上班只綁/解綁
if (leftClick) return switch (this) {
case INSPECT, SPOT, ROUTE -> "select";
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
case SPOT -> shift ? "route_add" : "set_spot";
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
/** alpha1.15 選取跨模式保留：看狀態選人後 Ctrl+滾輪必經圈房子才到巡邏路線，
 *  以前經過圈房子就清選取，巡邏永遠沒對象。殘留混淆由 hudLine 不顯示解決，
 *  內部對象保留到路線/站位直接可用。 */
public boolean keepsSelection() { return true; }
}
