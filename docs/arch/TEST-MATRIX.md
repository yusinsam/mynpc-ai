# 測試分層矩陣（2026-12-20，使用者建議＋組長架構）

原則：能自動的絕不丟給真人；真人只驗體感（哪刻像人／出戲），不找低級錯誤。
每層有主責 Gate，前一 Gate 不過不進下一 Gate，不切碎片版。

| 層 | 驗什麼 | 自動化 | 主責測試 | Gate |
|---|---|---|---|---|
| L0 架構 | 違規棘輪、core 純淨、靜默失敗 | CI 靜態掃描 | ArchRatchetTest | A |
| NPC-N1 底層邏輯 | 狀態機、單點閘門 canDoNow、租約、epoch、睡眠週期 | 純 Java 秒跑 | BrainGateTest、ResourceLeasesTest/Fuzz、Alpha116CoreTest | B |
| NPC-N2 行為舉止 | 人的一天、站位優先、搶床/站位、夜哨不睡不招手、多人連鎖階梯 | FakeWorld 物理模擬→Phase3 真世界 daytest | FakeWorldDayTest | C |
| NPC-N3 展現 | 招手姿態不穿模、權重歸零、持武器降級 | 純數學斷言＋真 Client 截圖 | PoseComposerTest | C（截圖 D） |
| 介面層 | 封包契約、ActionResult 反靜默、選單版面公式 | 純 Java＋版面稽核 | GuiAuditTest、MenuLayoutTest | D |
| 工具層 | 魔杖模式、指令、隔離開關 | 純 Java＋實機指令 | WandModeTest | D |
| UI 層 | 字重疊/切字、流程手感、三門人卡 | 真 Client 截圖預檢（鯨鯨）→真人體感（使用者 5–10 分鐘） | 截圖清單，非 JUnit | E |

## NPC 邏輯大類（N1/N2 以此分組，每類必有 Should/ShouldNOT）
- SCHEDULED（店長/店員）：上班站點位、招手過閘門、夜裡真躺床、隔天釋放再睡。
- NIGHT_WATCH（夜哨）：夜站崗可攻擊、永不睡、永不招手、白天休息不找床。
- HIRED（僱傭）：壓作息不睡不交易、跟隨護衛、解約回作息。
- FREE（無作息）：不強迫睡覺、不交易、閒聊過閘門。

## Gate A–E（全勾才交使用者）
- Gate A L0：CI 綠＋棘輪數字只降不升。
- Gate B N1（pending）：單元＋fuzzer全綠僅為前置；真行為接線後才勾。
- Gate C N2+N3（pending）：FakeWorld/姿態全綠僅為前置；真世界daytest＋真Client後才勾。
- Gate D 介面+工具：GuiAudit/WandMode 全綠＋真 Client 截圖無重疊切字。
- Gate E UI 真人：使用者只看 5–10 分鐘回答像人/出戲；未過原地修不跳版。
