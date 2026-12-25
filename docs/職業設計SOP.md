# 職業設計 SOP（玩家／AI 共用標準）

> 目的：任何人（或任何 AI）照這份做完一個職業設計，產出的 JSON 直接放進
> `config/mynpc/professions/`、打 `/mynpc reload` 就併入職業選單，不用改程式、不用等作者。
> 標準模板：`docs/職業模板-標準.json`；完整範例：`docs/範例-魔法師.json`；
> 離線驗證：`python3 tools/validate_profession.py <你的職業.json>`。

## 0. 先想清楚三件事（設計階段，不寫 JSON）

1. **他在世界裡做什麼**：賣東西？打架？守點？到處走？→ 決定 `defaultBehavior` 與開關。
2. **他什麼時候工作**：早起店家、夜貓子、守夜？→ 決定 `schedule`。
3. **他有什麼辨識度**：台詞、裝備、粒子特效。粒子只是特效，不造成傷害（見第 6 節）。

做不到的事不要寫進設計：目前職業層**不能**自訂新 Goal、新攻擊方式、法術傷害、
召喚、傳送。想要「會放火球的魔法師」，現況只能做到：拿火焰棒＋戰鬥粒子＋遠程弓弩
（裝備給弓）。寫設計時先對照第 8 節「目前做不到」。

## 1. 複製標準模板

複製 `docs/職業模板-標準.json`，改檔名為 `<id>.json`（例 `mage.json`）。
檔名建議跟 `id` 一致，方便找。

## 2. 填必填欄位

| 欄位 | 規則 | 範例 |
|---|---|---|
| `formatVersion` | 新職業固定 `3`（1~3 都讀，3 才有粒子技能） | `3` |
| `id` | 小寫英文/數字/底線，全域唯一；撞名後載入的會被跳過 | `"mage"` |
| `name` | GUI 選單顯示名 | `"魔法師"` |
| `defaultBehavior` | 只能 `STAY`（待著）/`PATROL`（巡邏）/`WANDER`（遊走）/`HOME`（守家附近）/`SCHEDULE`（照作息） | `"HOME"` |
| `activityRadius` | 活動半徑 8~256。**目前只會存起來，還不影響行為** | `16` |

`id` 或 `defaultBehavior` 寫錯，**整份檔案會被跳過**（log 會寫
`職業檔整份跳過`），這是最常見的匯入失敗原因。

## 3. 填個性與作息

- `depth.patienceMax`：耐心上限 20~100。低＝容易被惹毛。
- `depth.temperament`：脾氣 0~4。**3 以上是壞脾氣**：耐心被惹到歸零會兩段警告後
  攻擊惹他的人（預設不致命）。好脾氣職業填 0~2。
- `schedule`：tick 制，`0`=早上 6 點、`1000`=7 點、`6000`=中午、`12000`=傍晚 6 點、
  `13000`=入夜、`18000`=半夜。工作/休息/睡覺三段各至少 1 小時（1000 tick），
  商人打烊判定看工作時段。跨午夜可以寫（例睡覺 `22000`→`6000`）。
- 舊檔的 `depth.skills`、`growthRate`、`grudgeSensitivity` 從來沒有作用，2.0.0-alpha7
  起已從內建職業移除；舊檔留著不會出錯，新職業不要再寫。

## 4. 填台詞、裝備

- `idleLines`：閒置台詞最多留 8 句，短句、口語。
- `equipment`：`mainhand`/`offhand`/`head`/`chest`/`legs`/`feet` → 原版物品 id
  （`minecraft:blaze_rod`）。生成時穿好、死亡不掉。給弓/弩會走遠程射擊。

## 5. 填交易／任務／僱傭與開關

- `canTrade`/`canHire`/`canRevive`：寫了就尊重，沒寫用推導
- `canFight`：戰鬥標籤。`true`（或 `"tags": ["combat"]`）=能打，可派夜哨；雇傭兵/守衛/士兵/魔法師等內建分類沒寫也算，寫 `false` 則不算
  （有交易表＝可交易、有僱傭＝可僱傭、`priest`＝可復活且不交易）。
  想要「能復活又能賣東西的新職業」就明寫三個開關，不要只改 id。
- `trades`：最多 24 筆。`buy`/`sell` 物品 id 要存在；綠寶石換綠寶石會被丟棄
  （防套利）；同物品只留最便宜一筆；`maxUses` 每日上限、隔天補貨。
- `questPool`：可加 `offerLine`（託付時說的話）、`completeLine`（完成時說的話），各 120 字內。交付任務最多 8 個，`need` 交什麼、`reward` 給什麼、
  `affinity` 好感、`cooldownDays` 冷卻天數；任務鏈用 `requires`/`next` 串。
- `hire`：`price`＋`durationMinutes`（1~480）必填，寫錯整份僱傭無效變不可僱傭。
  `hireLines` 的 `{price}`、`{minutes}` 會自動代入。

## 6. 粒子技能（`particleSkills`，formatVersion 3）

最多 4 條，每條：

```json
{"particle": "enchant", "trigger": "work", "intervalTicks": 40,
 "count": 6, "radius": 0.6, "yOffset": 1.4, "speed": 0.02}
```

- `particle` 白名單（只能挑這些，寫別的整條丟棄）：
  `enchant` 附魔、`portal` 傳送門、`flame` 火、`soul_fire_flame` 靈魂火、
  `smoke`/`large_smoke` 煙、`cloud` 雲、`heart` 愛心、`happy_villager` 開心村民、
  `angry_villager` 生氣村民、`crit` 爆擊、`enchanted_hit` 附魔打擊、`witch` 女巫、
  `note` 音符、`end_rod` 終界燭、`glow` 發光、`snowflake` 雪花、
  `cherry_leaves` 櫻花、`spore_blossom_air` 孢子、`sculk_soul` 幽匿靈魂、
  `totem_of_undying` 不死圖騰。
- `trigger` 白名單：`ambient` 平時、`work` 工作時段、`night` 夜晚、
  `combat` 有戰鬥目標、`hurt` 剛受傷、`low_health` 血量低於三成。
  睡覺時不發（`hurt` 除外）；附近 32 格沒玩家不發，省效能。
- 數值夾限：`intervalTicks` 10~1200（20=1 秒）、`count` 1~32、
  `radius` 0~2、`yOffset` 0~2.5、`speed` 0~1。超界自動夾，不會崩。
- 粒子**只是特效**：不造成傷害、不給狀態、不當武器。設計文案不要寫「粒子會燒人」。

## 7. 驗證（匯入前必做）

```bash
python3 tools/validate_profession.py config/mynpc/professions/mage.json
```

- `ERROR`＝遊戲會跳過整份或丟棄該筆，先修掉。
- `WARN`＝遊戲會夾限/忽略，確認是不是你要的。
- 沒有 Python 也行：直接匯入看 log，`professions loaded count=` 有沒有多一種、
  有沒有 `職業檔整份跳過`／`particleSkills 不在白名單` 警告。

## 8. 匯入（併入職業）

1. 檔案放進 `.minecraft/config/mynpc/professions/`（伺服器放伺服器的 config）。
2. 遊戲內打 `/mynpc reload`（需 OP），不用重啟。
3. 打 `/mynpc professions` 確認清單裡有你的職業。
4. 套用：創建/編輯 GUI 職業選單直接選；或對既有 NPC 打
   `/mynpc setprofession "<名字>" <id>`（套餐整包換：交易/任務/僱傭/作息/粒子）。
5. 已生成的舊 NPC 不會自動變新職業，要用 setprofession 或重創；
   改 JSON 後 reload 只影響之後套用的。

## 9. 給 AI 的產出規格（貼給任何 AI 用）

> 你是 MyNPC AI 的職業設計師。照 `docs/職業設計SOP.md` 產出一份職業 JSON：
> formatVersion=3，id 小寫英文加底線，defaultBehavior 只能
> STAY/PATROL/WANDER/HOME/SCHEDULE，particleSkills 最多 4 條且 particle/trigger
> 只能用 SOP 第 6 節白名單，trades 最多 24 筆且不寫綠寶石換綠寶石，
> schedule 用 tick（0=早上6點、12000=傍晚6點）三段各至少 1000。
> 只輸出 JSON 本體，不要 code fence、不要說明文字。
> 不要宣稱粒子有傷害、不要寫 skills 數值效果、不要發明欄位。

AI 產出後跑第 7 步驗證，ERROR 修完再匯入。

## 10. 目前做不到（設計時避開）

- 自訂新行為 Goal、法術傷害/召喚/傳送、粒子造成傷害或狀態。
- 職業層自訂秘密/弱點（那是個人欄位，在創建 GUI 進階頁填）。
- 外部圖片換皮（1.13b 之後）、任意 URL 粒子/貼圖。

## 9. 身分與互動（GUI 先行，1.15 beta）

職業只是身分的一欄。玩家自己創 NPC 身分與互動不用寫 JSON：
創建/編輯畫面基本頁按「互動（可多選）」進互動頁——

- **交易／僱傭／任務／復活四個開關可同時開**，不綁職業：
  例如藥師可以交易＋僱傭＋任務，魔法師可以交易＋復活。
  沒碰過選單時依職業預設（牧師預設只復活不交易）；
  明確勾了交易，牧師也會賣（賣什麼去交易頁改，沒交易表先給食物攤）。
- 開了但沒資料 Server 會補預設，不會勾了沒反應：
  交易補食物攤、僱傭補 5 綠寶石/30 分鐘、任務補一個通用委託。
  關掉只關開關，資料保留，再開還在。
- **血量上限**同頁調整：預設鈕 10/20/40/80 或滑桿 1~200
  （Server 再夾限，成長加成另外疊）。改上限不回滿：
  缺多少血改完還是缺多少，不能改血量刷治療。
- 管理員指令：`/mynpc interactions "<名>" [trade,hire,quest,revive|none]`、
  `/mynpc setmaxhealth "<名>" <1~200>`（OP 2）。
- 舊 NPC 不受影響：沒新欄位＝互動依原職業/模板、血量 20。

## 10. 路線與商店攤位指定（1.16 beta，OP 指令）

玩家指定 NPC 在哪巡邏、在哪開店，不用改程式（GUI 魔杖版之後再做，現為 OP 指令）：

- 路線：站在定點打 `/mynpc route "<名>" add` 加一個巡邏點（或 `add x y z`），
  最多 12 點、相鄰不超過 64 格、整條跨度不超過 128 格、重複座標會被擋。
  `mode loop` 循環／`mode pingpong` 折返，`remove` 刪最後一點，`clear` 清空，`list` 看路線。
  有路線（≥2 點）＋巡邏行為（或巡邏模塊）＋工作時間就照路線走，到點停 4 秒；
  卡住走不到的點會自動跳過，連續 3 點走不到暫停 30 秒。
- 攤位：站在攤位裡打 `/mynpc stall "<名>" set [攤名]`（或 `setat x y z [攤名]`），
  工作時間 NPC 自己走回攤位站好，休息/睡覺時間交還作息；`clear` 取消，`info` 查看。
  攤位只管站位，賣什麼仍由交易表/互動開關決定；打烊時間不交易照舊。
- 路線與攤位都存 NPC 的 NBT，重開存檔還在；舊存檔沒有這兩個欄位＝無路線無攤位，不影響。
- 複雜地形：NPC 會開木門與柵欄門（鐵門不開），卡住 6 秒沒移動會先開門重走，
  再卡住路線跳點、非路線且沒玩家看著才貼回目標。逃跑拉開威脅 20 格就停，
  逃跑路線避開岩漿/火，怕水者避開水。

## 11. 人設文字不推導弱點／脾氣（1.16.1 明寫，設計選擇）

- 人設（persona）文字只進 prompt 影響說話。寫「怕打雷／怕火／壞脾氣」
  **不會**自動設定弱點等級或脾氣值，程式不做關鍵字推導（避免誤判：
  「不怕打雷」也會被關鍵字誤觸）。這是刻意的設計選擇，不要當 bug 回報。
- 弱點要在 GUI 手選：創建／編輯基本頁弱點多選（怕水／怕火／怕打雷／怕黑），
  或模板／職業 JSON 的 depth 弱點欄位。勾了才有躲避行為。
- 脾氣由職業 `depth.temperament`（3 以上＝壞脾氣，鐵匠／雇傭兵預設 3）、
  特質「記仇／冷酷」、行為模塊「惹毛就打」決定，皆為 GUI 手選；
  GUI 目前沒有脾氣值滑桿，想改脾氣值改職業 JSON 或換職業。
- 指令照抄範例（名字加引號）：`/mynpc hire info "星野"`、`/mynpc inspect`（不加名字，
  列全部）、`/mynpc info "阿珍"`（看單隻）。`hire "名"`、`inspect "名"` 都是錯格式。
