# 本機 AI 模式：使用警語與設定說明

從 1.10.0 起，NPC 除了用 Gemini API 金鑰，也可以改用你電腦上的 AI 工具回話：

| `aiProvider=` | 用什麼回話 | 需要什麼 |
|---|---|---|
| `claude` | Claude Code CLI（`claude -p`） | 安裝 Claude Code CLI，並用 `claude auth login` 登入 |
| `antigravity` | 正在執行的 Google Antigravity | 安裝並開著 Antigravity |
| `geminicli` | Gemini CLI（`gemini -p`） | 安裝 Gemini CLI 並登入（見下方限制） |
| `gemini` / `auto` / `mock` | 原本的 Gemini API／自動／離線測試 | 同原本說明 |

設定檔在 `.minecraft/config/mynpc.properties`（第一次進世界才會產生），改完在遊戲裡打 `/mynpc reload`。

---

## ⚠ 使用前請先讀完

**這些模式是 beta，還沒有在遊戲裡完整實測。** 開新世界或先備份存檔再試。
使用本模組代表你了解並自行承擔以下風險。本模組以 MIT 授權「按現狀」提供，不附任何擔保。

### 1. 你的對話會送到 AI 服務商，用的是你的帳號

- 玩家打給 NPC 的話、NPC 人設、世界觀、對話記憶，都會送到 Anthropic（Claude）或 Google（Antigravity／Gemini）。
- 用量算在**執行遊戲（或伺服器）那台電腦上登入的帳號**的額度裡。開放其他人連線時，他們跟 NPC 聊天也是用你的額度。
- 請自行確認這樣使用符合各服務的使用條款與方案限制。本專案與 Anthropic、Google、Mojang、Microsoft 都沒有關係，也不是它們的官方產品。
- 不要在 NPC 對話裡打密碼、個資或任何你不想送出去的內容。

### 2. 模組會在你的電腦上啟動外部程式

每一句 NPC 台詞，模組都會在背景啟動一次對應的程式（`claude`、`node`＋Gemini CLI，或 Antigravity 的 `language_server.exe`）。
`config/mynpc.properties` 裡的路徑設定（`claudePath`、`geminiCliPath`、`antigravityExe` 等）決定要執行哪個程式，**只填你信任的路徑**，也不要使用別人傳給你的設定檔。

### 3. Antigravity 模式風險最高

Antigravity 的代理本身有**終端機、檔案、瀏覽器等工具，而且模組沒有辦法關掉**。
有人可能在對 NPC 說的話裡夾帶指令（提示注入），誘使代理在你的電腦上執行東西。

模組的防護：

- **只回應單人模式的房主。** 開區域網路或在專用伺服器上時，其他玩家的話一律改用簡易台詞，不會交給 Antigravity；「AI 完善」也只有房主能用。
- 每次都在提示最前面要求代理只寫台詞、不准使用任何工具。
- 每句回完會檢查 Antigravity 的對話紀錄，只要代理做了回話以外的事，就**立刻停用 Antigravity 模式**，遊戲裡會跳警告；確認沒事後打 `/mynpc reload` 才恢復。
- 這個模式不做記憶摘要（記憶裡可能有其他玩家說過的話）。

**這些防護擋不住所有情況**：偵測是在代理動作「之後」才發生，指令可能已經執行了。所以請務必：

1. 到 Antigravity 的設定，把**終端機指令自動執行（Terminal command auto-execution）改成 Off**。設成 Eager／Auto 時，代理可以不經你同意直接執行指令。
2. 不要在有陌生人的世界或伺服器上使用這個模式。
3. 玩的時候 Antigravity 要開著；NPC 每說一句，Antigravity 裡就會多一個「MyNPC NPC 對話」，記得定期清理。

### 4. Claude Code 模式

- 模組呼叫時會加上 `--tools ""`（不給任何工具）、`--safe-mode`、`--strict-mcp-config`、`--no-session-persistence` 等參數，Claude 只能回文字，不能動你的檔案。
- 需要你自己在終端機執行 `claude auth login` 登入。模組不會、也沒有辦法使用 Claude 桌面 App 內部的登入狀態。
- 回覆速度約幾秒到十幾秒，依網路與模型而定。可用 `claudeModel`、`claudeEffort` 調整。

### 5. Gemini CLI 模式

- 模組用拒絕所有工具的 policy 檔與 `--approval-mode plan` 呼叫，Gemini CLI 不能使用工具。
- **目前個人 Google 帳號已無法登入 Gemini CLI**（Google 回應要改用 Antigravity）。只有可用 API 金鑰或公司帳號登入的人才能使用這個模式。

---

## 出問題時

- NPC 回「（AI 還沒登入…）」「找不到…」之類的括號提示：照提示處理後打 `/mynpc reload`。
- 看詳細原因：`.minecraft/logs/latest.log` 搜尋 `[MyNPC]`。
- 想退回原本的 Gemini API：把 `aiProvider` 改成 `auto` 或 `gemini`，再 `/mynpc reload`。
