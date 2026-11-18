# FitnessRider 沉浸式視覺盒（FRView — RPi + BLE Visual Box）開發規格書

*狀態：產品與技術規格定案（規劃階段）*  
*更新日期：2026-11-18*
*產品名稱：**FRView**（Powered by FitnessRider）*
*目標輸出：4K (3840×2160) / 1080p 16:9 橫向 (Landscape) 教室電視／投影機顯示*

---

## 1. 產品定位與商業策略

### 1.1 解決痛點
目前 FitnessRider App 已具備完整的課表編排、無損變速音樂與教練端 HUD，但教室端缺少「大螢幕沉浸式視覺體驗」。  
公司既有的 3D Biking 系統需要每台飛輪車加裝感測器（每車至少 NT$ 6,000，20 台車僅感測器即需 **NT$ 120,000**，加上 Windows 3D 主機與施工，總建置門檻達 NT$ 15～25 萬以上），導致多數中小型工作室與傳統健身房卻步。

本產品（**Visual Box**）透過 **Raspberry Pi 5 + BLE** 與既有電視／投影機連接，**免改車、免裝單車感測器、不依賴場館 Wi-Fi**，插電接上 HDMI 即可由教練的 FitnessRider App 控制教室大螢幕的沉浸式視覺與課堂動作同步提示。

### 1.2 產品階梯定位（避免互相蠶食）

| 層級 | 產品 | 核心定位 | 建置規模／參考價位 | 目標客群 |
| :--- | :--- | :--- | :--- | :--- |
| **Tier 1** | **FitnessRider 教練版 App** | 個人編課、無損變速音樂、平板 HUD | NT$ 390/月、NT$ 2,390/年 | 個人自由教練 |
| **Tier 2** | **Visual Box（本產品）** | **大螢幕氛圍視覺與課堂引導**（RPM 調速影片、BPM 光影、Zone 色帶、大螢幕 Cue 提示；**無單車感測器、無學員即時數據排行**） | **NT$ 39,800～49,800**（不分車數，整間教室單台價） | **中小型工作室、傳統健身房、社區／飯店健身房** |
| **Tier 3** | **3D Biking + FitnessRider 3D** | 多人即時數據競賽、學員排行、鏡頭追蹤 | NT$ 15～25 萬+（含單車感測器）+ US$4.99/月 | 大型連鎖健身房、旗艦競技飛輪館 |

---

## 2. 硬體選型與單台 BOM 規格

### 2.1 核心選型：`Raspberry Pi 5 (2GB)`
* **為何選 Pi 5 (2GB)**：
  * 搭載 VideoCore VII GPU 與 **H.265 (HEVC) 4Kp60 硬體解碼器**，跑 1080p60 影片最高 **2.0x 倍速**流暢無壓力。
  * 作為單一用途 Kiosk 設備（僅跑 1 個 BLE 服務 + 1 個全螢幕播放器），記憶體實佔約 1.0～1.3 GB，2GB 足夠且能守住成本線。
* **為何不選其他型號**：
  * `Pi Zero 2 W`（512MB RAM）：效能與記憶體不足以穩定跑 60fps 動態 HUD 疊層與調速。
  * `Pi 4B`：零售價接近 Pi 5 (2GB)，但 GPU 效能明顯較弱。
  * `Pi 5 (4GB)`：單板貴約 NT$ 1,500，會壓縮 70% 毛利結構下的售價空間，僅在未來確認需渲染重度 3D 場景時作為高階選項。

### 2.2 單台硬體 BOM 估算

| 成本項目 | 預估成本 (TWD) | 規格與工程要求 |
| :--- | :---: | :--- |
| **Raspberry Pi 5 (2GB) 主板** | NT$ 2,500 | 含稅估價 |
| **官方 27W (5V/5A) USB-C PD 電源** | NT$ 450 | 必備，防止低電壓警告與降頻掉幀 |
| **官方主動散熱器 (Active Cooler)** | NT$ 200 | 必備，防止健身房高溫長時間上課熱當 |
| **自製 3D 列印外殼** | NT$ 180 | 含材料＋折舊/後處理。**禁止使用 PLA**（易在 55~60°C 軟化變形），須用 **PETG / ABS / ASA**；非金屬材質不屏蔽 BLE 訊號，整合 VESA 鎖孔／束帶槽與散熱開孔 |
| **兩段式 HDMI 線組** | NT$ 300 | **殼內 Micro-HDMI 公轉標準 HDMI 母座短線（鎖於外殼）＋ 外部標準 1.5~2m HDMI 線**，避免工作人員粗暴插拔扯斷主板脆弱的 Micro-HDMI 接口 |
| **128GB 高耐久 MicroSD 卡** | NT$ 250～450 | High Endurance / Industrial 等級，預載唯讀系統與 10 個場景影片（約需 20~50GB） |
| **包材、銘牌、燒錄與老化測試** | NT$ 320 | 外盒、說明卡、出貨全檢工時 |
| **單台硬體 BOM 合計** | **約 NT$ 4,400** | *（未來單批 50~100 台以上可評估轉 CM4/CM5 eMMC 版降低故障率與成本）* |

---

## 3. 定價結構與毛利模型（目標毛利率 ≥ 70%）

### 3.1 內容與保固計價原則
1. **內容費用**：內建 **10 個自生成影片場景**，每個場景買斷定價 **NT$ 2,000**（合計內容價值 **NT$ 20,000**）；後續新增第 11 個起每個 **NT$ 2,000 買斷**（數位複製邊際成本趨近於 0）。
2. **保固費用**：提供 **1 年硬體換新保固**，成本模型直接預提 **1 套完整 RPi 盒子備品**（NT$ 4,400）。

### 3.2 定價試算與建議方案

* **牌價基準（保守財務法：出貨機 + 100% 備品皆抓 70% 毛利）**：
  * 主機含全額備品（含稅 70% 毛利）：$(4,400 + 4,400) \div 0.30 \times 1.05 = \text{NT\$\ 30,800}$
  * 加上 10 個買斷場景（NT$ 20,000）＝ **NT$ 50,800** → **建議官方牌價：NT$ 45,800 ～ 49,800（含稅）**。
* **首波推廣／標準商用套裝價：NT$ 39,800（含稅）**
  * 組成概念：主機（70% 毛利含稅 NT$ 15,400）＋ 1 套 RPi 保固備品（NT$ 4,400）＋ 10 個影片場景買斷（NT$ 20,000）。
  * **毛利驗證**（未稅實收 NT$ 37,905）：
    * 最極端情境（100% 客戶都在保固期內換新一台，扣除 2 套 BOM = NT$ 8,800）：淨毛利 NT$ 29,105，**實質毛利率 76.8%**。
    * 正常營運情境（1 年故障率 15%，平均成本 NT$ 5,060）：淨毛利 NT$ 32,845，**實質毛利率 86.7%**。
  * **市場優勢**：守住「4 萬有找」關卡，對標 15～25 萬 3D 系統僅約 **1/4 價格**，成交阻力低且毛利完全達標。
* **可搭配之入門選配階梯（待定）**：
  * 入門 3 場景組：NT$ 24,800（主機 + 保固 + 3 個經典場景，後續再單買場景每個 NT$ 2,000）。
  * 場館訂閱制（選配）：首年 NT$ 9,800（含硬體）＋ 次年起 NT$ 3,600/年。

---

## 4. 系統架構與 BLE 通訊協定設計

### 4.1 角色分工與音訊分離原則
* **RPi 端**：擔任 **BLE Peripheral（GATT Server）**，負責接收指令與控制本地影片／HUD 顯示。
* **FitnessRider App（iOS / Android 雙端對等）**：擔任 **BLE Central（Client）**，主動掃描與連線 RPi。
* **嚴格禁止透過 BLE 傳輸音訊或影片串流**：課程音樂維持由教練平板播放給教室音響；所有視覺影片與資產預先儲存於 RPi 本地。

### 4.2 同步策略（三通道分流：高頻 Heartbeat ＋ Cue 事件 ＋ 即時音效觸發）
因中文字串（`message`、`resistanceLevel`）在 UTF-8 下佔用較多 bytes，為兼顧 BLE 傳輸穩定性與即時性，將資料拆為三種通道：

1. **高頻狀態 Heartbeat（每 1 秒，約 50~70 bytes，單一 BLE 封包完成）**：
   * 僅傳遞短代碼與數值：`segmentIndex`、`isPlaying`、`targetRpm`、`postureCode`（0~6）、`handPosition`（1~3）、`intensityZone`（1~5）、`playbackRate`、`effectiveBpm`、**`remainingCueSeconds`**（由 App 依變速後時鐘計算，確保與平板倒數 100% 同步）、**`remainingSegmentSeconds`**、以及大螢幕顯示模式（標準／純淨）。
   * 若教室發生 BLE 短暫斷線重連，RPi 收到下一包 Heartbeat 即自動恢復正確區間顏色、速度與 HUD 數值。
   * **單一事實來源原則**：若段落未設 Cue 或尚未進入第一個 Cue，Fallback 預設值統一由 App 端算好送出，RPi 端不自行推測。
2. **低頻文字與預告封包（Cue / 段落切換時送出，支援 BLE Long Write / 分片）**：
   * `session_start` / `session_stop`：指定啟動場景 ID、課表標題、總時長。
   * `segment_change`：段落切換（含選用曲名、Z1~Z5、`baseBpm`）。
   * `cue_update`：動作切換時傳送 `resistanceLevel`、`message` / `reminders`、以及 `nextCue` 資訊（下一動作之 `postureCode`、`handPosition`、`targetRpm`、`resistanceLevel`）。
   * 中文姿勢名稱（如 `站姿重爬坡`）與姿勢向量圖示**直接內建於 RPi 端字典表**，App 僅傳代碼 `0~6` 與 `1~3`。
   * `rate_change`：音樂變速（`0.80 ~ 1.20`），App 端做 `100~150ms` 節流（Throttle）避免滑動手勢洗爆 BLE 通道。
3. **即時音效視覺觸發通道（`SFX Trigger`，獨立 Characteristic / `Write Without Response`）**：
   * 對應 App 端 `SoundEffectPlayer`（含時間軸自動觸發與 `liveSoundboardPanel` 現場點擊）。
   * 呼叫播放音檔的**同一毫秒**送出極簡封包（約 25~35 bytes）：`{"e":"sfx","id":"countdown5","d":5350}`（`custom` 自訂音效另附 `"t":"標題"`），確保雷射、起跑紅綠燈、5 秒倒數等特效與聲音零時差。
   * 預留 **0 ~ 300ms 視覺延遲補償設定**，供搭配藍牙無線音響（自身具 100~200ms 音訊延遲）時做音畫對位。

### 4.3 跨平台 BLE 與多教室防護
* **iOS / Android 對等識別**：iOS `CoreBluetooth` 無法取得裝置硬體 MAC Address，一律透過 **自訂 GATT Service UUID + BLE 廣播名稱（如 `FR-BOX-XXXX`）** 識別連線。
* **多教室防連錯設計**：RPi 未連線時於螢幕顯示專屬裝置代號與 4 位數確認碼（或 QR Code），防止鄰近教室教練誤連。
* **權限隔離**：iOS 需於 `Info.plist` 加入 `NSBluetoothAlwaysUsageDescription`；Android 12+ 需於 `AndroidManifest.xml` 加入 `BLUETOOTH_SCAN`、`BLUETOOTH_CONNECT`。

---

## 5. 教室大螢幕 HUD 疊層與音效視覺特效規格

大螢幕畫面是給**全教室學員抬頭觀看**，原則上採「**四邊深色半透明浮層（Glassmorphism）＋ 中央 75% 以上留給沉浸式影片**」，不放播放鈕、歌單或調速滑桿等教練操控元件。

### 5.1 App 資料欄位與大螢幕顯示對照

| App 資料來源 | 內容 | 大螢幕呈現方式 |
| :--- | :--- | :--- |
| `WorkoutCue.targetRpm` | `40 ~ 140 RPM` | 左下角特大字主數字（如 `85 RPM`）＋ 依 `effectiveBpm` 脈動之節拍光環 |
| `WorkoutCue.posture` | 7 種姿勢（`SEATED_FLAT`、`STANDING_FLAT`、`SEATED_CLIMB`、`STANDING_CLIMB`、`JUMPS`、`SPRINT`、`RECOVERY`） | 亮色剪影圖示 ＋ 大字中文名稱（字典與圖資內建於 RPi 端） |
| `WorkoutCue.handPosition` | `1` / `2` / `3` 號位 | 把位圖示 ＋ `1號位` / `2號位` / `3號位` 標籤 |
| `WorkoutCue.resistanceLevel` | 自訂阻力文案（如 `LEVEL 6`） | 顯示於目標 RPM / 姿勢卡片內 |
| `WorkoutSegment.intensityZone` | `Zone 1 ~ Zone 5` | 區間色帶 ＋ 螢幕邊緣氣氛光暈（Z1 藍 → Z2 綠 → Z3 黃 → Z4 橘 → Z5 紅） |
| `nextCue` ＋ 倒數秒數 | 下一動作預告 | 提前 10 秒出現預告條，**最後 5 秒轉紅/橘色閃爍大字倒數**（`5 秒後 → 站姿重爬坡 65 RPM・3號位`） |
| `WorkoutCue.message` / `reminders` | 教練自訂提醒（有設定時才顯示） | 底部字幕浮層；無內容時自動隱藏 |
| 課程進度 / 剩餘時間 | 總時長進度 | 頂部極簡列（高度 `< 6%` 螢幕），顯示極細進度條與課程剩餘時間 |

#### 顯示模式（可由 App 一鍵切換）
* **標準教學模式（預設）**：影片 ＋ 頂部極簡進度 ＋ 左下角目標卡 ＋ 底部預告與提醒。
* **純淨沉浸模式**：隱藏大部分卡片，僅留角落小型 `RPM / 姿勢` 徽章與最後 5 秒倒數（適合派對風格或最後極限衝刺）。

#### 待確認顯示細項（開工 V2 前拍板，未定前先採以下預設）
1. **備註文字（`message` / `reminders`）**：預設全部推送顯示（未來可於編輯器或設定頁加「投影顯示」開關）。
2. **無 Cue 段落**：預設由 App 端計算 Fallback（顯示預設姿勢／RPM 或僅保留 Zone + BPM，開工前確認偏好）。
3. **頂部列資訊**：預設僅放進度條與剩餘時間（曲名與預估卡路里預設隱藏，避免畫面雜亂）。

### 5.3 FRView 4K Landscape 視覺設計與 Google Stitch 原型
* **Stitch Project ID**：`17628503168686774138`（`FRView — 4K Classroom Visual Display`）
* **Design System Asset**：`assets/179592c178b44091bc370fb9551f86db`（`Obsidian Kinetic` — 深曜石 `#090D16`、電光草綠 `#99E300` / `#84BF09`、極光青 `#00E5FF`、Space Grotesk + JetBrains Mono 10 公尺遠距可讀排版）
* **4K 16:9 Landscape 核心畫面**：
  1. **課前預備／待機畫面（Standby & BLE Fast Pairing）**：Screen ID `2426207e10d4457eb03c4bafc6e2137e`
     * 顯示 `FRView` 品牌識別、`BLE 藍牙待機中 • 等待連線` 狀態、`4K 60Hz` 標記、教室主機代號（如 `FR-BOX-A2`）、4 位數配對確認碼（`4829`）、掃描連線 QR Code、3 步驟教練連線引導，以及下方 4 張內建沉浸式場景預覽列。
  2. **課堂進行中畫面（Active Workout Projection HUD）**：Screen ID `9f6bb12dd5fa4e1fa45f0629713c5c82`
     * 第一人稱視角 4K 沉浸式動態賽道（中央 75%+ 全淨空），頂端極簡進度列（課程名稱、多段進度條、`Z4` 區間標籤、剩餘時間、已連線裝置）、左下角半透明毛玻璃主數據卡（`85 RPM` 圓環、段內倒數 `00:38`、`音樂節拍 132 BPM`、`視覺倍速 1.2x`、騎乘姿勢、握把把位、阻力等級，嚴格不含瓦特與心率），以及右下角 `5 秒後切換` 下一動作預告與教練提醒橫幅。

---

### 5.2 特效音效對應視覺呈現（對接 `SoundEffectLibrary`）

當 App 端透過時間軸自動觸發或教練於 `liveSoundboardPanel` 手動點擊音效時，RPi 上層透明 2D Canvas / CSS GPU / 輕量 Lottie 疊層同步播放對應視覺特效（持續約 `durationHintMs` 後自動淡出退場，底層 `1080p60` 影片不中斷）：

| 類別 | 音效 ID | 對應視覺特效 |
| :--- | :--- | :--- |
| **激勵氣氛 (`motivation`)** | `cheer` / `applause` / `stadium_cheer` | 螢幕左右下角噴射**全螢幕金色/彩色紙花彩帶（Confetti Cannon）** ＋ 底部聚光燈橫掃（~4.5–5.0s） |
| **激勵氣氛 (`motivation`)** | `fanfare` / `level_up` / `victory` | 中央放射狀金光衝擊波 ＋ **獎盃／徽章／LEVEL UP 彈跳放大字卡**（~1.9–2.7s） |
| **激勵氣氛 (`motivation`)** | `small_applause` / `success_chime` | 四周飄起柔和金色星塵光點（Sparkle）＋ 暖色邊框呼吸光（~1.4–4.0s） |
| **倒數與指令 (`countdown`)** | `countdown_beep` | **賽車起跑紅綠燈**：螢幕上方中央三顆光燈隨節奏 `🔴 → 🟡 → 🟢 GO!` 亮起（~4.0s） |
| **倒數與指令 (`countdown`)** | `countdown5` | **中央巨型半透明倒數數字 `5 → 4 → 3 → 2 → 1 → GO!`**，每拍震動縮放與紅色脈衝框（~5.4s） |
| **倒數與指令 (`countdown`)** | `whistle` / `airhorn` / `bell` | **螢幕四邊強力白/黃閃光震動（Screen Flash + Shockwave）** ＋ 指令衝擊波紋（~1.7–2.9s） |
| **倒數與指令 (`countdown`)** | `heartbeat` | **螢幕四周紅色暗角心跳脈動（Red Vignette Pulse）**，頻率隨心跳聲加速（~6.9s） |
| **倒數與指令 (`countdown`)** | `drumroll` | 左右側邊緣光條隨鼓點高速閃爍推進 ＋ 輕微畫面蓄力震動（~3.1s） |
| **趣味搞笑 (`fun`)** | `laser` | **霓虹青/紫雷射光束橫掃全螢幕** ＋ 短暫閃電光痕（~0.85s） |
| **趣味搞笑 (`fun`)** | `boing` | 畫面下方 Q 彈波浪晃動與趣味彈跳圖示閃出（~1.05s） |
| **趣味搞笑 (`fun`)** | `fail_trombone` | **畫面短暫轉黑白灰階 2 秒** ＋ 向下飄落音符特效，結束後恢復彩色（~2.2s） |
| **趣味搞笑 (`fun`)** | `duck` | 趣味小鴨／水波紋動畫從螢幕底部快閃滑過（~1.05s） |
| **自訂音效 (`custom`)** | `custom` | 頂部／中央浮出**通用跳動音波條（Audio Equalizer Pulse）＋ 自訂音效標題**（~2.0s） |

* **App 端控制選項**：設定頁提供「Visual Box 同步音效特效」開關，以及「僅保留指令/激勵特效（隱藏趣味搞笑）」選項。
* **效能保護**：所有疊層特效一律採輕量 2D Canvas / CSS Transform，確保底層 `1080p60 H.265` 影片以 `2.0x` 播放時不搶佔 GPU/CPU 資源。

---

## 6. RPi 多媒體播放器與 `0.5x ~ 2.0x` 動態調速規格

### 6.1 影片母帶製作規格（10 個自生成場景）
1. **解析度與幀率**：統一輸出 **`1080p / 60 fps`**。
   * 確保降速至 **`0.5x`** 時螢幕仍有 `30 fps` 流暢度（避免 24/30fps 母帶降速後出現幻燈片感）。
2. **編碼格式**：**`H.265 (HEVC)`**。
   * 跑 **`2.0x`** 時每秒需解碼 `1080p120` 幀率；RPi 5 移除了 H.264 硬解、僅保留 **H.265 硬體解碼（規格達 4Kp60）**，用 H.265 可確保 `2.0x` 全速衝刺時 CPU 低負載、不發熱、不掉幀。
3. **無縫循環結構（Seamless Loop）**：
   * 每個場景製作成 **2～5 分鐘頭尾無縫循環影片**，讓影片速度可依教練 RPM 在 `0.5x ~ 2.0x` 自由變化，無須與 45 分鐘音樂時間軸 1:1 綁死，避免播完黑屏。
4. **密 Keyframe 設定**：壓片設定每秒 1 個 IDR 關鍵幀（`keyint=60`），確保快速切換或跳轉不卡頓。

### 6.2 播放器與 RPM 調速演算法
* **推薦播放器架構**：底層 **`mpv`（`libmpv`）透過本機 Unix Socket JSON IPC** 控制播放（支援 `< 10ms` 切換延遲、`--video-sync=display-resample` 消除非整數倍速抖動、`--loop-file=inf` 無縫循環），上層疊加輕量透明 HUD（Wayland / Chromium / Qt）顯示大字目標 RPM、姿勢圖示、Z1~Z5 強度色帶、5 秒動作倒數與音效特效。
  * *備註*：若 MVP 先採用全螢幕 Chromium Kiosk `<video muted>`，需確認該系統版本可正常啟用 V4L2 H.265 硬解。
* **RPM 對應倍速（支援 `40 ~ 140 RPM`）**：
  * **段位模式**：`< 65 RPM` → `0.5x`；`65~95 RPM` → `1.0x`；`96~115 RPM` → `1.5x`；`> 115 RPM` → `2.0x`。
  * **連續線性模式**（推薦）：
    $$\text{videoSpeed} = \text{clamp}\left(\frac{\text{targetRpm}}{70.0} \times \text{musicPlaybackRate},\ 0.5,\ 2.0\right)$$
* **緩動過渡（Easing Ramp）**：跨區間切換倍速（例如從 `0.5x` 爬坡切換到 `2.0x` 衝刺）時，RPi 端以 **1.5～2.0 秒**（每 50ms 微調）平滑漸變 `speed`，呈現自然的加速與減速體感。
* **BPM 與 Zone 視覺連動**：依 App 傳入的 `effectiveBpm` 驅動 HUD 光效／邊框隨音樂節拍脈動，並依 `intensityZone`（Z1 藍 → Z5 紅）調整環境色調。

### 6.3 商用系統可靠度要求
* **防斷電系統保護**：Raspberry Pi OS (64-bit) 啟用 **Read-Only OverlayFS**，確保健身房工作人員直接切斷總電源時不損毀系統磁區。
* **開機即用**：開機 15 秒內自動啟動 BLE Server 與全螢幕待機畫面，無需鍵盤滑鼠操作。

---

## 7. 專案管理、分支策略與開發階段

### 7.1 Repo 歸屬與分支規則
* **開發位置**：App 端 BLE 模組、HUD 連動與本規格書置於 `fitnessrider` repo；MVP 階段可先於同 repo 暫設輕量目錄放置 RPi 控制腳本與網頁端原型（**嚴禁將 10 個大型影片檔與 OS 映像檔 commit 進 git**）。進入量產／映像檔封裝或跨團隊協作時，再將 RPi 端拆為獨立專案。
* **分支策略**：涉及 App 權限（iOS/Android 藍牙權限）與雙端實作時，**一律從乾淨的 `main` 切出 `feature/visual-box` 分支（建議搭配 `git worktree`）開發**，避免影響 `main` 的日常 bugfix 與發版節奏。
* **雙端對等**：Android 與 iOS 必須同步實作 BLE 掃描、連線與狀態傳送，且核心純函式（RPM 倍速換算、封包組裝、節流與狀態機）需補齊雙端單元測試。

### 7.2 開發里程碑
* **V0（已完成）**：產品定位、BOM、70% 毛利定價模型、大螢幕 HUD/音效特效規格與 BLE 架構定案（本文件）。
* **V1（RPi 播放器 MVP）**：在 RPi 5 (2GB) 建立 Python BLE GATT Server ＋ `mpv` IPC 控制（驗證 `0.5x ~ 2.0x` 緩動變速、H.265 硬解、透明 HUD 與音效特效疊層）。
* **V2（App 雙端 BLE 串接）**：於 `feature/visual-box` 實作 iOS / Android BLE Central 掃描配對、設定頁管理、HUD 即時事件、Heartbeat 與 SFX Trigger 同步（雙端測試全過）。
* **V3（內容與機構打樣）**：產出 10 組 `1080p60 H.265` 無縫循環場景影片、完成 PETG/ABS 3D 列印外殼（含 VESA/束帶孔）與兩段式 HDMI 機構整合。
* **V4（商用硬化與實機驗證）**：啟用 Read-Only OverlayFS、教室 60 分鐘連續高負載散熱測試、斷電重開測試與多教室 BLE 抗干擾實測。
