# Phase 0 架構契約（arch/core-v2）2026-12-20

停逐蟲修。先契約、後實作；違規清零或白名單化前不進新功能、不切 alpha6。

## 為什麼測到什麼修什麼
行為沒有單一權威：狀態標籤（NpcStateMachine）、作息 Phase（Depth.Phase）、
原版 Goal、導航直呼、傳送、靜默 catch 各自搶權。daytest 只驗標籤，
物理結果沒人負責，所以真人一玩就爆、修一處漏一處。

## 契約（違規 = 靜態掃描可數）
- R1 反靜默：禁空 catch；失敗必回 ActionResult/blockedReasonCode。寬 catch Exception 須白名單理由。
- R2 無共享可變狀態：禁 static non-final 欄位（registry/常數除外須白名單）；NPC 私有狀態只住實例。
- R3 單調時鐘：冷卻/節流只用 getGameTime/tickCount；getDayTime 只算時段且必 floorMod。
- R4 移動單一仲裁：導航/傳送只經 MovementArbiter（待建）；禁各模塊直呼 navigation.moveTo/teleportTo。
  傳送僅限：生成、玩家指令、飛行防摔等白名單，測試禁傳送作弊。
- R5 Goal 不搶權：原版 Goal 只留 Float/戰鬥等白名單；LookAt/RandomLookAround 須過 canDo 閘門或移除。
- R6 單一權威狀態：PrimaryState 唯一主狀態；Depth.Phase 降為輸入訊號不得直接驅動行為；
  發話/交易/睡覺/招手/移動/攻擊全過 canDo。
- R7 資源 claim/release 配對：床/站位/門必有 claim、release、對帳兜底，失敗帶原因碼。
- R8 失敗可見：return null 的行為路徑須改 ActionResult；診斷 log 環形緩衝可倒追 Patient Zero。
- R9 core 純淨：core 禁 import minecraft/platform（現況 0，維持）；platform 依賴 core 單向。
- R10 上帝類拆分：CustomNpc 4732 行是搶權溫床，按狀態/移動/睡眠/社交拆服務，實體只留接線。

## Phase 順序（組長既定方向）
0 契約+掃描違規清單（本文件）→ 1 仲裁層（Movement/Resource/canDo 全接線）
→ 2 物理 daytest 紅燈先行 → 3 Layer1 單測（2 NPC+關門屋）→ 4 多人階梯 M0-M4
每 Phase 掃描數字只准降不准升；CI 加 arch_scan 門檻。

掃描：python3 tools/arch_scan.py（輸出 docs/arch/PHASE0-VIOLATIONS.txt）
