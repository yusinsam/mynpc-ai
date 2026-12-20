# Phase 0.5 違規分類＋CI 棘輪 2026-12-20

Phase 0 掃描數字不是全部同罪。先分類，才知道修什麼、放什麼、
什麼要等仲裁層。棘輪 baseline 見 `docs/arch/baseline.json`，
CI 經 JUnit `ArchRatchetTest`（掛既有 gradle build，不改 workflow）與本機 `python3 tools/arch_scan.py --check` 雙跑同規則：
違規只准降、權威指標只准升，升了就紅燈，不靠自律。

## A 真違規（要修，數字只准降）
| 規則 | 數 | 說明 |
|---|---|---|
| R1 empty-catch | 42 | 靜默失敗本體。逐處改 ActionResult/原因碼或寫明忽略理由 |
| R3 %24000 無 floorMod | 7 | 負值卡死風險（ownerInBedDay2 疑兇之一），全改 floorMod |
| R6 Depth.Phase refs | 53 | 第二權威。降為輸入訊號，行為只聽 PrimaryState |
| R7 start/stopSleeping 直呼 | 15 | 睡眠繞過 claim/release 配對；Phase 1 租約接線後收斂 |
| R2 static non-final | 35 | 共享可變狀態；registry 類逐項白名單，其餘清 |

## B 邊界合理（白名單化，不追零）
| 規則 | 數 | 白名單理由 |
|---|---|---|
| R1 broad catch Exception | 93 | 邊界層（AI provider、檔案 IO、封包）攔截合理；行為路徑內的才算 A。逐檔標記後只准降 |
| R4 teleportTo | 19 | 生成、玩家指令、飛行防摔合法；行為路徑傳送（回家/跟隨）算 A，仲裁層接線時分 |
| R3 getDayTime | 20 | 算時段合法（必 floorMod）；拿來算冷卻/節流算 A，改單調時鐘 |
| R8 return null | 153 | 查詢型（找不到回 null）合理；行為路徑回 null 算 A 改 ActionResult。最大宗，最後分批 |

## C 指標非違規（只准升）
| 規則 | 數 | 說明 |
|---|---|---|
| R6 PrimaryState refs | 69 | 單一權威接線程度，升=好 |
| R6 canDoNow call sites | 5 | 閘門使用率，5 處遠不夠，升=好 |

## D 等仲裁層（Phase 1 後才動得了）
| 規則 | 數 | 前置 |
|---|---|---|
| R4 navigation.moveTo 直呼 | 26 | MovementArbiter 建好後逐處改道 |
| R5 vanilla goals | 7 | canDo 閘門全接線後移除/白名單 Float、戰鬥 |
| R10 CustomNpc LOC | 4732 | 按狀態/移動/睡眠/社交拆服務；棘輪先凍結不准再長 |

## 棘輪規則
- baseline 只能往好方向改（違規降、指標升），改 baseline 須在 commit 說明對應修復。
- 新增掃描規則先分類（A/B/C/D）再入 baseline，`--check` 對未分類新指標直接 FAIL。
- 本文件數字與 baseline 同步於 2026-12-20 Phase 0.5。
