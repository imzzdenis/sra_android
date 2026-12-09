# SRA for Android（即時軟體自動伴奏器）

*by ZZ-Denis @ NazoMusic*

**Software-based Real-time Arranger (SRA) for Android** 採用與 **SRA for Linux / Windows** 完全相同的 **`libsracore`** 核心引擎，因此桌面版既有的自動伴奏核心能力（節奏解析、即時和弦辨識、段落過門與變奏切換）都能原汁原味帶到手機上。

在實際使用上，Android 版本甚至比桌面版更輕便實用：它直接內建 **FluidSynth** 合成器並透過 **AAudio 低延遲音訊通道**發聲，免除電腦端繁瑣的軟體音源設定；同時支援 **OTG USB MIDI 隨插即用** 與 **藍牙 MIDI（BLE MIDI）**，並提供專為觸控設計的和弦演奏面板。

---

## 主要特色

* **與桌面版完全一致的 `libsracore` 核心**
  * 原生支援 **Yamaha `.sty` / `.prs`**、**Roland `.stl`** 與 **Standard MIDI（`.mid`，SRA Format A/B）** 節奏格式，安裝後即內建預設 **`style0.mid`** 可立即試彈。
  * 完整支援專業編曲鍵盤的 **4 組段落架構**：**4 種前奏（Intro A–D）、4 種主奏變奏（Main A–D）、4 種過門（Fill-In A–D）、4 種尾奏（Ending A–D）**，外加 **Break**、**Sync Start** 與 **Fade Out**（段落較少的節奏檔會自動智慧回退）。
* **內建 FluidSynth + 低延遲 AAudio**
  * 透過 Google Oboe 驅動在 Android 8.1+ 自動啟用 **AAudio（LowLatency 模式）**，不需外接任何音源器或電腦，即可載入手機內的 `.sf2` 音色庫即時發聲。
* **隨插即用 USB OTG 與藍牙 MIDI（支援第二組 MIDI IN CTRL 控制）**
  * 支援透過 OTG 轉接線熱插拔 USB MIDI 鍵盤，也支援掃描並連線 **藍牙 BLE MIDI** 無線鍵盤（相容 Android 8.0 以上）。
  * **如同 Linux / Windows 版一樣，支援指定第二組 MIDI IN 作為專用 CTRL 控制裝置**：可在「設定」中指定任一已連線的 USB 或藍牙裝置為 CTRL，並可自由匯入自訂 **`ctrl.cfg`** 與 **`sra_init.hex`**（亦支援設定 **KeyCH** 與 **Offset**）。
* **直覺順手的觸控和弦與伴奏面板**
  * **12 顆常用預設和弦** ＋ **12 顆可自訂和弦按鈕**（完整支援 `libsracore` 全部 22 種和弦類型與斜線轉位低音）。
  * **一鍵升降半音移調（`-5` ～ `+5`）**：隨時為觸控和弦鍵快速換調，並支援一鍵回到原調。
  * **音名和弦 / 納什維爾數字系統（NNS）一鍵切換**：可在音名（`C`、`F`、`G`、`G/B`）與級數（`1`、`4`、`5`、`5/7`）之間自由切換；在 NNS 模式下換調時級數顯示固定不變，方便視譜與即興。
  * **完整伴奏控制**：`START/STOP`、`SYNC`、`FADE`、`BPM -/+`、`I/E A–D`（4 組前奏／尾奏）、`MAIN A–D`（4 組主奏）、`FILL A–D`（4 組過門）、`BREAK`、`RESET`，以及各聲部獨立開關（`DRUM`、`BASS`、`ACC`、`MBASS`）。
* **自動記憶狀態與雙語介面**
  * 自動記住上次使用的節奏檔、`.sf2` 音色庫、移調設定、NNS 模式與 12 顆自訂和弦，下次開啟即刻開彈。
  * 依系統語言自動切換**繁體中文**與**英文**介面。

---

## 實用場景

1. **歌手兼鍵盤手的隨身「自彈自唱」伴奏機**
   當您出門在外、手邊剛好沒有帶任何樂器時，這支 App 能讓手機直接化身即時自動伴奏器。無論是即時切換過門（Fill）、進退尾奏（Intro/Ending）或觸控更換和弦，在螢幕上操作都非常順手，單靠一支手機就能輕鬆「自彈自唱」。
2. **隨身攜帶的「行動節奏庫試聽平台」**
   如果您手邊累積了龐大的 **Yamaha `.sty` / `.prs`** 或 **Roland `.stl`** 節奏檔庫，這款 App 就是最方便的行動試聽工具。無論是在外頭等公車、搭乘火車或高鐵時，隨時打開手機就能試聽節奏律動、測試和弦進行，把握每一個創作靈感。
3. **接上任一款 MIDI 鍵盤，立刻化身中階 PSR 等級的單人樂團伴奏琴**
   無論您手邊有任何形式的 MIDI 鍵盤，只要透過 OTG 線接上手機與有線耳機，這套組合瞬間就能變成一台可與中階 PSR 媲美的**單人樂團自動伴奏琴**，完全離線、免筆電、隨處開彈。

---

## 快速上手

1. 點擊上方 **「選擇音色庫 (.sf2)」** 載入一個 `.sf2` SoundFont 音色檔。
2. 點擊上方 **「選擇節奏檔 (.mid/.stl/.sty)」** 載入節奏檔。
3. 按下 **`START`**（或先按 **`SYNC`** 再點下方觸控和弦鍵／彈奏 USB MIDI 鍵盤）即可開始伴奏。
   * 建議使用**有線耳機**或手機喇叭以獲得最佳低延遲體驗（藍牙耳機本身會產生約 100～300 ms 傳輸延遲）。

---

## 音色庫資源

Compatible soundfonts for SRA: https://archive.org/details/SF_zzdenis

---

## 授權說明

**SRA for Android** 與 **`libsracore`** 核心引擎皆採用 **GNU Affero General Public License v3.0（AGPL-3.0）** 授權條款，完整內容請參閱 [LICENSE](LICENSE)。

本專案同時整合相容之開源元件：FluidSynth（LGPL-2.1-or-later）、GLib / libsndfile（LGPL-2.1-or-later）與 Google Oboe / AndroidX（Apache-2.0）。

Default SoundFont (Full edition): GeneralUser GS by S. Christian Collins (licensed under GeneralUser GS License v2.0).
