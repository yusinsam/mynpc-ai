# T2 多人真世界階梯 2026-12-20（組長順序，停損不跳層）

- Step0 紅燈：T2MultiplayerRedTest 先推，CI run 50596739189 紅（預期）。
- Step1 M0 3人基線：老王/阿強站位＋夜哨不招手同時成立。
- Step2 M1 4人搶床：兩睡者同時找床，目標床不同。
- Step3 M2 6人溢位：5睡者爭2床，床目標不重複、無人假睡。
- Step4 M3 8人干擾：3夜哨全不招手、推離睡者重導向回床、關門不被開。
- 停損：任一層失敗 t2StopLoss=該層，後續層不跑。
- Gate D（介面/工具截圖）延 Phase 4，本輪不做、不宣稱。
- 限制：同步 runBehaviorOnce 真世界斷言，非長時間 tick 自然行走；真人體感 beta。

## 真世界結果 alpha5.7（2026-12-20 主機）
- CI run 50596981441 success，release v2.0.0-alpha5.7，主機模組清單確認載入。
- daytest ok=false physicalPassed=16 physicalFailed=13，t2StopLoss=M1。
- M0 三項全過；M1_ownerHasBed=false、M1_distinctBeds=false；M2/M3 未評估（停損）。
- 更早 nav 項亦敗（workNavToStand/sleepNavToBed/wakeAndCommute/clerk*Day1-2/owner*Day2），
  ownerBedDiag=found 床但導航目標未到床，疑 Phase3 接線後導航/路徑問題，待組長判定修法。
- 截圖 workspace/mynpc/shots-t2-alpha57/daytest-result.jpg

## alpha5.8 重跑（M1_NAV_DIAG 鎖真兇）
- physicalPassed=28 physicalFailed=6，M1 distinct/反序/M0rerun 全 true，
  但 M1_navApproachCells=false、t2StopLoss=M1。
- M1_NAV_DIAG：bedTarget/approach 正確且不同床，moved=false、navTarget=null、
  canMove/canSleep=true。真兇：傳送/生成後 onGround=false，原版 canUpdatePath
  拒絕尋路。alpha5.9 BedNav.move 腳下安全格先落地對帳再導航，diag 加 onGround/brainCanMove。

## alpha5.9 重跑全綠（2026-12-20 主機）
- CI run 50598989565 success，release v2.0.0-alpha5.9，主機 daytest
  ok=true physicalPassed=41 physicalFailed=0（截圖 shots-alpha59-daytest）。
- Step2 雙日、M1 正序+反序 distinct、M0rerun、M2、M3 全 true，t2StopLoss=none。
- M1_NAV_DIAG moved=true、navTarget=approach、onGround=true、brainCanMove=true。
- 仍 beta：同步 runBehaviorOnce 斷言，非長時間自然行走/真人體感。
