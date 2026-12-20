# Phase 2 Gate 2026-12-20（branch arch/phase2-brain，PR #3）

前置：PR #2（Phase 0–1）已合併進 main（merge d5aa370）。

- [x] Gate A L0：CI 綠（run 50595799612）＋棘輪未升（新碼零空 catch／零 static 可變／零非單調時鐘）
- [ ] Gate B（pending：純Java通過，真行為接線未驗） N1 底層：NpcBrain 雙軸（PrimaryState×ActionPhase）、單點閘門 canDoNow
      （夜哨永不招手/睡、沒 AT_SPOT 不招手、招手冷卻 480 tick、移動中不交易）、
      人工意圖 epoch、sleepCycleId 新一晚遞增、受阻必有原因碼（BrainGateTest 6 項）
- [ ] Gate C N2（pending：FakeWorld通過，真世界未驗） 行為：FakeWorld 兩天物理模擬（真走路禁傳送、搶床輸家不宣稱睡、
      站位優先搶佔 SLOT_EVICT、夜哨不躺不招手、宣稱睡必真躺）FakeWorldDayTest 3 項
- [ ] Gate C N3（pending：數學通過，真Client未驗） 展現：PoseComposer 旋轉硬上限防穿模、權重歸零、持武器降級微點頭
- [x] 測試分層矩陣 TEST-MATRIX.md：L0＋UI／工具／介面／NPC(N1 底層 N2 行為 N3 展現)，
      Gate A–E，TestMatrixTest 守門（宣稱的測試必須存在）
- [x] EventTrace 因果環形日誌（多人連鎖倒追 Patient Zero）
- [x] 不動舊行為：diff 只有新 core/brain＋測試＋docs，未切版、未裝主機

未做（Phase 3，組長拍板分3A-3D checkpoint、紅燈先行）：
- Brain 接線真行為（CustomNpc 改走 Snapshot→Decision→執行層，moveTo 收斂單一入口）
- 真世界物理 daytest＋多人階梯 M0–M4、真 Client 截圖（Gate D/E）
- PR #3 合併回 main
