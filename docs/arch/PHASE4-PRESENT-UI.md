# Phase4 表現/UI接回（2026-12-20，alpha6.0）

Gate B/C 簽核紀錄：**WAIVED_IN_CHAT**——組長於 PR #4 本地核簽，未在 Gemini 串貼原文複審；
不得記為串內已審 PASS。證據：daytest 52/52、CI 50602779581 success、0.35格未放寬、測試房未改、金鑰0。
PR #4 squash merge c9f5600，tag arch-p3-done。

- 4A NpcPoseComposer：渲染層招手統一經 PoseComposer（胸前幅度-0.85、右臂外展、持武器降級點頭、
  envelope緩入緩出），刪硬覆寫；袖子/帽子同步保留防穿模。PoseComposerTest 3項。
- 4B UI/診斷接回：brainDecisionSummary 讀取時強制對帳，brain=pending 根治；
  版號 alpha6.0（N選單顯示）。UI三門/人卡/組織樹沿用alpha5.1截圖預檢版面，未大改。
- 4C Build CI＋局部T2：CI全量＋棘輪；daytest真世界重跑（主機測試世界直接調整不備份）。
- 4D Gate D真Client截圖：N三門/人卡/組織樹/招手特寫，截圖落盤逐張核對零重疊切字。
  未截到的明標 unverified，不跨層代簽。Gate E真人體感待使用者5-10分鐘。
