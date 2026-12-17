#!/usr/bin/env python3
"""職業 JSON 離線驗證（職業設計 SOP 第 7 步）。只用標準函式庫，不用開遊戲。

用法：python3 tools/validate_profession.py <職業.json> [更多.json ...]
規則與遊戲內 PresetStore.parseProfession / core.ParticleSkills 一致：
錯誤（會被遊戲整份跳過或丟棄）印 ERROR 並以 1 結束；警告印 WARN。
"""
import json
import re
import sys

BEHAVIORS = {"STAY", "PATROL", "WANDER", "HOME", "SCHEDULE"}
PARTICLES = {
    "enchant", "portal", "flame", "soul_fire_flame", "smoke", "large_smoke",
    "cloud", "heart", "happy_villager", "angry_villager", "crit",
    "enchanted_hit", "witch", "note", "end_rod", "glow", "snowflake",
    "cherry_leaves", "spore_blossom_air", "sculk_soul", "totem_of_undying",
}
TRIGGERS = {"ambient", "work", "night", "combat", "hurt", "low_health"}
SLOTS = {"mainhand", "offhand", "head", "chest", "legs", "feet"}
ITEM_RE = re.compile(r"^[a-z0-9_]+:[a-z0-9_/]+$")


def check(path):
    errors, warns = [], []
    try:
        root = json.load(open(path, encoding="utf-8"))
    except Exception as e:
        return [f"JSON 解析失敗：{e}"], warns
    if not isinstance(root, dict):
        return ["最外層必須是物件 {}"], warns
    fv = root.get("formatVersion")
    if fv not in (1, 2, 3):
        errors.append(f"formatVersion 必須是 1~3（新職業用 3），目前 {fv!r}；遊戲會整份跳過")
    pid = str(root.get("id", "")).strip()
    if not re.fullmatch(r"[a-z0-9_]+", pid):
        errors.append(f"id 只能小寫英文/數字/底線，目前 {pid!r}；遊戲會整份跳過")
    if not str(root.get("name", "")).strip():
        warns.append("name 是空的，GUI 選單會顯示空白")
    if root.get("defaultBehavior") not in BEHAVIORS:
        errors.append(f"defaultBehavior 必須是 {sorted(BEHAVIORS)} 之一，"
                      f"目前 {root.get('defaultBehavior')!r}；遊戲會整份跳過")
    ar = root.get("activityRadius", 32)
    if not isinstance(ar, (int, float)) or not 8 <= ar <= 256:
        warns.append(f"activityRadius {ar!r} 超出 8~256，遊戲會夾限")
    depth = root.get("depth") or {}
    if "patienceMax" in depth and not 20 <= depth["patienceMax"] <= 100:
        warns.append("depth.patienceMax 超出 20~100，遊戲會夾限")
    if "temperament" in depth and not 0 <= depth["temperament"] <= 4:
        warns.append("depth.temperament 超出 0~4（3 以上=壞脾氣，耐心歸零可能攻擊），遊戲會夾限")
    sc = root.get("schedule")
    if sc:
        for k in ("workStart", "workEnd", "restStart", "restEnd", "sleepStart", "sleepEnd"):
            v = sc.get(k)
            if v is not None and not 0 <= v < 24000:
                warns.append(f"schedule.{k}={v} 超出 0~23999（tick，1000=早上7點）")
    idle = root.get("idleLines") or []
    if len(idle) > 8:
        warns.append(f"idleLines {len(idle)} 句，遊戲只留前 8 句")
    trades = root.get("trades") or []
    if len(trades) > 16:
        warns.append(f"trades {len(trades)} 筆，遊戲只留前 16 筆")
    sell_prices = {}
    for i, t in enumerate(trades):
        for side in ("buy", "buyB", "sell"):
            item = (t.get(side) or {}).get("item")
            if item and not ITEM_RE.match(str(item)):
                errors.append(f"trades[{i}].{side}.item {item!r} 格式錯誤（要 minecraft:xxx），該筆會被丟棄")
        buy, sell = (t.get("buy") or {}), (t.get("sell") or {})
        if buy.get("item") == "minecraft:emerald" and sell.get("item") == "minecraft:emerald":
            warns.append(f"trades[{i}] 綠寶石換綠寶石（套利），遊戲會丟棄")
        if sell.get("item") in sell_prices:
            warns.append(f"trades[{i}] 賣 {sell.get('item')} 重複，遊戲只留最便宜一筆")
        sell_prices[sell.get("item")] = buy.get("count")
    if root.get("canTrade") is False and trades:
        warns.append("canTrade=false 但有 trades，遊戲會清掉交易表")
    hire = root.get("hire")
    if hire:
        dur = hire.get("durationMinutes", 0)
        if not 1 <= dur <= 480:
            errors.append(f"hire.durationMinutes {dur} 超出 1~480，整份僱傭無效（變不可僱傭）")
    if root.get("canHire") is False and hire:
        warns.append("canHire=false 但有 hire，遊戲會清掉僱傭")
    for slot in (root.get("equipment") or {}):
        if slot not in SLOTS:
            warns.append(f"equipment.{slot} 不是合法欄位 {sorted(SLOTS)}，會被忽略")
    skills = root.get("particleSkills") or []
    if len(skills) > 4:
        warns.append(f"particleSkills {len(skills)} 條，遊戲只留前 4 條")
    for i, sk in enumerate(skills):
        p = str(sk.get("particle", "")).replace("minecraft:", "")
        if p not in PARTICLES:
            errors.append(f"particleSkills[{i}].particle {p!r} 不在白名單，該條會被丟棄（白名單見 SOP 第 6 節）")
        if sk.get("trigger") not in TRIGGERS:
            errors.append(f"particleSkills[{i}].trigger {sk.get('trigger')!r} 不在白名單 {sorted(TRIGGERS)}，該條會被丟棄")
        if not 10 <= sk.get("intervalTicks", 40) <= 1200:
            warns.append(f"particleSkills[{i}].intervalTicks 超出 10~1200，遊戲會夾限")
        if not 1 <= sk.get("count", 6) <= 32:
            warns.append(f"particleSkills[{i}].count 超出 1~32，遊戲會夾限")
    return errors, warns


def main(argv):
    if len(argv) < 2:
        print(__doc__)
        return 2
    bad = 0
    for path in argv[1:]:
        errors, warns = check(path)
        for w in warns:
            print(f"WARN  {path}: {w}")
        for e in errors:
            print(f"ERROR {path}: {e}")
        if errors:
            bad += 1
        else:
            print(f"OK    {path}（{len(warns)} 個警告）")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
