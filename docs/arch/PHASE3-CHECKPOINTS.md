# Phase 3 Checkpoint 接線 2026-12-20（branch arch/phase3-wiring，PR #4）

組長更正：Gate B/C 維持 pending——純 Java／FakeWorld 全綠不算真接線通過，
真世界 daytest＋真 Client＋真人體感全過才勾。本文件不宣稱 Gate B/C 通過。

紅燈先行：Phase3WiringRedTest 先推，CI run 50596178323 紅（預期），再分段接線。

- [x] 3A 適配：BrainWiring（身分/小時/Profile/Snapshot/階段）＋BrainAdapter
      每秒餵物理真值（atSpot/inBed）給 NpcBrain 對帳，決策存診斷。
- [x] 3B 移動單一入口：CustomNpc 23 處 moveTo 收斂 brainMoveTo 過 MOVE 閘門
      （睡/互動/死不移動）；直接 moveTo 26→5（剩 helper 2＋他檔 3，下一段收）。
- [x] 3C 動作閘門：招手/閒聊過 brainCanDo（夜哨永不招手、沒站到點位不招手）；
      身分變更（夜哨/僱傭）重建 Brain profile 不吃舊值。
- [x] 3D 診斷：brainDecisionSummary 暴露狀態/階段/意圖/受阻原因碼；
      稽核 log 附 Brain 摘要；棘輪基準鎖定改善（moveTo 5、getDayTime 11、
      上帝類 4728<4732，Brain 邏輯抽 BrainAdapter 不長上帝類）。

未驗（Gate B/C pending 原因）：真世界物理 daytest、多人階梯 M0–M4、
真 Client 截圖、真人體感。CI 綠只證明編譯＋單元＋棘輪，不證明行為像人。

CI：紅燈 run 50596178323 → 接線後 run 50596345337 success。
