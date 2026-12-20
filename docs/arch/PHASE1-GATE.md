# Phase 0.5＋1 Gate 2026-12-20（branch arch/core-v2，PR #2）

- [x] Phase 0.5 分類：A 真違規／B 白名單／C 指標／D 等仲裁
      （docs/arch/PHASE05-CLASSIFICATION.md）
- [x] CI 棘輪：baseline.json＋JUnit ArchRatchetTest 掛既有 gradle CI
      （workflow 無 scope 改不了，改掛測試；本機 arch_scan.py --check 同規則）
- [x] 棘輪實測會擋：人工加空 catch 後 --check FAIL，移除後 PASS
- [x] Phase 1 純 Java 資源租約 ResourceLeases：BED 獨佔、DOOR FIFO 排隊遞補、
      SLOT 優先搶佔回 evictedOwner、到期、renew、reconcile 對帳清死者
- [x] 失敗不靜默：claim 回 Outcome＋holder，空白參數直接 throw
- [x] 單元測試 ResourceLeasesTest（10 項）
- [x] Fuzzer ResourceLeasesFuzzTest（5 種子×4000 步，每步驗不變量）
- [x] 不動舊行為：diff 只有新 core 類＋測試＋tools＋docs，
      CustomNpc/行為路徑零修改、未切版、未裝主機
- [x] CI 綠燈（PR #2，run 50594908409 起，含棘輪＋全部 L1）

未做（下一 Phase，待組長拍板）：
- 租約接線到真行為（床/門/站位 claim 改走 ResourceLeases）
- MovementArbiter、canDo 全接線、Depth.Phase 降級
- PR #2 合併回 main
