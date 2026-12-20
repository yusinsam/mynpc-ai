# 半夜亂走涵蓋核對（alpha6.6 聯合收口）

移動寫入點全盤點，結論：NPC 本體只剩 BedNav 閘門本體 2 處直呼
`getNavigation().moveTo`，其餘全走 `brainMoveTo`（DoorCoordinator＋brainCanDo
＋躺床拒絕）。R4 baseline 5→3（第 3 處是 MountService 的馬，非 NPC）。

| 來源 | 夜間行為 | 閘門 |
|---|---|---|
| BehaviorGoal 作息/站位/回家睡覺 | SLEEP_ROUTINE 單向子階段 | brainMoveTo |
| 怕怪 flee | 睡覺時段往家跑、真實距離 ≤8 | brainMoveTo＋NightPolicy |
| 巡邏 | 固定錨點半徑 6、越界回拉 | brainMoveTo |
| 社交迴避（RelationService） | 睡覺時段整段跳過；alpha6.6 改 brainMoveTo、不吵睡著的人 | isSleepPhase＋canDoNow＋brainMoveTo |
| 隨機事件離場/受害者回錨（EncounterDirector） | 臨時 NPC；alpha6.6 改 brainMoveTo | brainMoveTo（FREE archetype） |
| 原版 Goal | 無 RandomStroll；Melee/Ranged/Look 睡著停用；OpenDoor 只開門 | canUse 睡眠閘門 |
| 騎馬跟隨（MountService） | 馬的導航，非 NPC 本體 | 計入 R4 不藏 |
| 招手/閒聊 | 夜哨永不招手、睡覺時段不講話 | canDoNow |

掃描衛生：arch_scan.py 與 ArchRatchetTest 的 R4 改全文掃描，
`getNavigation()\n.moveTo` 換行藏不住（馬匹那處曾這樣躲過）。

未驗：真人體感 beta；隨機事件夜間離場未實機跑。
