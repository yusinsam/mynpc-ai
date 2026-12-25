# MyNPC AI

Minecraft Java 版 AI NPC 模組：玩家自創有身分、個性、記憶與自主行為的 NPC，AI 依玩家寫的世界觀與人設扮演。

接手開發前請先讀 [HANDOFF.md](HANDOFF.md)（專案理念、現況、已拍板規格與驗收標準）。

> [!WARNING]
> **使用警語（1.10.0 起）**：本模組可以改用你電腦上的 Claude Code CLI、Google Antigravity 或 Gemini CLI 讓 NPC 回話。
> - 玩家對 NPC 說的話、人設與記憶會送到 Anthropic 或 Google，用的是**執行遊戲那台電腦上登入的帳號與額度**。請自行確認符合各服務條款。
> - 模組會在你的電腦上啟動這些外部程式。`config/mynpc.properties` 裡的程式路徑只填你信任的路徑。
> - **Antigravity 的代理有終端機／檔案工具且無法關閉**。模組只回應單人房主、偵測到工具使用就自動停用，但擋不住所有情況。使用前請到 Antigravity 設定把「終端機指令自動執行」改成 **Off**，也不要在有陌生人的世界使用。
> - 這些模式是 beta，尚未在遊戲中完整實測；請先備份存檔。本專案與 Anthropic、Google、Mojang 無關，按現狀提供、不附任何擔保。
>
> 完整說明見 [docs/本機AI使用警語.md](docs/本機AI使用警語.md)。

- Minecraft **1.21.1** / NeoForge / Java **21**
- 目前版本：2.0.0-alpha7（beta，已驗與未驗的範圍見 [HANDOFF.md](HANDOFF.md) 第 7 節）
- NPC 大腦：Google Gemini API（沒填金鑰時自動用離線 Mock 回覆），或本機的 Claude Code CLI、Google Antigravity、Gemini CLI（`aiProvider` 設定，見[使用警語](docs/本機AI使用警語.md)）

## 功能

- **性格會改變行為**：同樣是守衛，勇敢的 18 格外就迎敵、重傷才退；膽小的怪靠近才動手、血剩六成就撤。追多遠、守夜怎麼對人、認不認床、門口讓不讓路也跟著變，創建畫面「平常會：…」那一列會寫出來
- **NPC 之間的關係會變**：相處會熟、打架會結仇、救命會記恩；創建時就能設定「他認識誰」
- **八卦**：你幫了路人、或看到有人被搶卻走開，在場的居民會傳開
- **場所**：拿認領魔杖對房子按兩次右鍵就認領好（自動圈整棟、找好床和櫃台），接著就能派店主、店員、夜哨；站位、床、巡邏點壞了或被占，場所頁會標出來；點人名可以分頁看他的各項職責
- **自己的皮膚**：把 64×64 PNG 放進 `config/mynpc/skins` 就能在創建和編輯畫面選；只存在你的電腦，其他玩家沒有同名檔案會看到內建皮膚
- **指揮棒**（beta）：帶兵用。左鍵跟我來，右鍵指地面就去列隊守著、指怪物就集火；圓陣、橫排、縱隊三種隊形
- GUI 創建/編輯 NPC：職業、外觀、特質、勢力、弱點全選單，可自訂
- 作息/交易自訂選單（1.12 beta）：作息預設（早起店家/夜貓子/守夜）＋上班下班睡覺小時滑桿；交易預設（食物攤/雜貨/鐵匠/不賣）＋自選物品價格數量，牧師永遠不賣
- 行為模塊選單（1.11）：惹毛就打含兩段警告、前搖強關對話/交易視窗、預設不致命、受傷逃跑、怕怪後退、怕黑/怕雷回家、守點打怪、巡邏周邊、主動跟隨；預設行為可選作息/跟隨/巡邏/守點/回家/遊走
- 9 種職業：商人、雇傭兵、守衛、村民、牧師（復活）、鐵匠、藥師、占卜師、旅人
- 對話、記憶、好感、耐心、情緒、作息、關係網、八卦、勢力
- 交易（商人夜間打烊）、僱傭（綠寶石）、交付任務與任務鏈、成長換裝、遠程武器
- 上帝視角：所有 NPC 清單、關係圖、年表、世界法則開關
- 31 隻預設 NPC、成書傳記憶、AI 完善角色

## 安裝（玩家）

1. 裝 Java 21 與 NeoForge 1.21.1（注意不是 1.21.10、不是 Forge）。
2. 把 jar 放進 `.minecraft/mods/`（只放 jar，不要放整個資料夾）。
3. 進一次世界，自動產生 `config/mynpc.properties`。
4. 到 Google AI Studio 申請 Gemini API 金鑰，填在 `gemini.api.key=` 後面，存檔後 `/mynpc reload`。
   - 或改用本機 AI：把 `aiProvider=` 改成 `claude`、`antigravity` 或 `geminicli`，存檔後 `/mynpc reload`。**請先讀 [docs/本機AI使用警語.md](docs/本機AI使用警語.md)。**
5. 遊戲內按 **N** 開選單，一鍵體驗小隊先玩；右鍵 NPC 聊天，Shift+右鍵編輯。

完整步驟見 [docs/下載者指南.md](docs/下載者指南.md)、[docs/使用者手冊.md](docs/使用者手冊.md) 與 [docs/本機AI使用警語.md](docs/本機AI使用警語.md)。

> 金鑰只放自己電腦/伺服器，不要分享、不要提交到 GitHub。多人服金鑰放伺服器端，玩家看不到。
> 建議開新世界或先備份存檔再試 beta。

## 開發（從原始碼建置）

```bash
./gradlew build        # Windows: gradlew.bat build
# 產出在 build/libs/
./gradlew runClient    # 開開發用客戶端
./gradlew runServer    # 開開發用伺服器
```

原始碼在 `src/main/java/com/example/mynpc/`，`core/` 是不依賴 Minecraft 的邏輯層，`platform/` 是 NeoForge 接線層。

## 授權

MIT，見 [LICENSE](LICENSE)。Minecraft 模組不可販售（EULA），本專案免費開源。
