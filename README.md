# SRA for Android (Software-based Real-time Arranger)

*by ZZ-Denis @ NazoMusic*

**SRA for Android** brings the exact same **`libsracore`** real-time arranger engine from **SRA for Linux / Windows** to Android devices. Core arranger capabilities—including style playback, chord recognition, section transitions, and multi-format style parsing—are carried over directly from the desktop engine.

In many everyday scenarios, the Android edition is even more practical than the desktop version: it bundles a **FluidSynth** SoundFont synthesizer with **low-latency AAudio** output (via Oboe), offers **plug-and-play OTG USB MIDI** and **Bluetooth LE MIDI (BLE MIDI)** without complex driver configuration, and provides an on-screen touch chord & arranger control surface ready to play anywhere.

---

## Key Features

* **Desktop-Grade `libsracore` Engine**
  * Uses the exact same C core as SRA for Linux/Windows.
  * Supports **Yamaha `.sty` / `.prs`**, **Roland `.stl`**, and **Standard MIDI (`.mid`, SRA Format A/B)** style files, with a built-in default **`style0.mid`** ready out of the box.
  * Full **4-variation arranger structure**: **4 Intros, 4 Mains, 4 Fill-Ins, 4 Endings**, plus **Break**, **Sync Start**, and **Fade Out** (with automatic fallback for styles with fewer sections).
* **Built-in FluidSynth + Low-Latency AAudio**
  * Integrated FluidSynth engine outputting through Google Oboe / **AAudio (`LowLatency` mode)** on Android 8.1+—no external synth or PC required.
  * Load any `.sf2` SoundFont directly from your phone storage.
* **Plug-and-Play USB & Bluetooth LE MIDI (with Dual MIDI IN CTRL Support)**
  * Connect a USB MIDI keyboard via an OTG adapter with hot-plug support, or pair wirelessly with a **Bluetooth LE MIDI (BLE MIDI)** controller (supported on Android 8.0+).
  * Just like the Linux/Windows editions, SRA for Android supports a **dedicated second MIDI IN device as a CTRL controller**—assign any connected USB or BLE MIDI device in **Settings**, and customize command mappings and initialization via **`ctrl.cfg`** and **`sra_init.hex`** (plus configurable **KeyCH** and **Offset**).
* **On-Screen Touch Chord & Arranger Surface**
  * **12 Preset Chord Pads** + **12 Customizable Chord Pads** (supporting all 22 `libsracore` chord types and optional slash-chord bass notes).
  * **One-Tap Transposition (`-5` to `+5` semitones)** for the touch chord pads, plus instant **Reset to Natural (`0`)**.
  * **Chord Name / Nashville Number System (NNS) Toggle**: Switch seamlessly between note names (`C`, `F`, `G`, `G/B`) and scale degrees (`1`, `4`, `5`, `5/7`), keeping NNS numbers fixed across key changes.
  * **Full Arranger Controls**: `START/STOP`, `SYNC`, `FADE`, `BPM -/+`, `I/E A–D` (4 Intros / 4 Endings), `MAIN A–D` (4 Variations), `FILL A–D` (4 Fill-Ins), `BREAK`, `RESET`, and part mutes (`DRUM`, `BASS`, `ACC`, `MBASS`).
* **Smart State Persistence & Bilingual UI**
  * Automatically remembers your last loaded style, `.sf2` SoundFont, transpose offset, NNS display mode, and all 12 custom chord slots.
  * Automatically adapts between **English** (default) and **Traditional Chinese** based on system language.

---

## Practical Use Cases

1. **A Pocket Accompaniment Rig for Singer-Keyboardists**
   When you don't have a keyboard or guitar on hand, your phone becomes a complete real-time arranger. Triggering fills, intros/endings, and switching chords on the touch screen feels natural and responsive—letting you **sing and accompany yourself anywhere** with zero extra gear.
2. **A Portable Style Library Auditioning Tool**
   If you maintain a large collection of **Yamaha `.sty`/`.prs`** and **Roland `.stl`** styles, SRA for Android turns your phone into a mobile style browser and auditioning deck. Preview rhythms, test chord progressions, and capture musical inspiration while waiting for a bus or riding a train.
3. **Turn Any MIDI Keyboard into a Mid-Range PSR-Class Arranger**
   Plug any MIDI keyboard into your phone via OTG and wired headphones, and the combo instantly transforms into a full **one-man-band arranger keyboard** rivaling a mid-range Yamaha PSR—completely offline, battery-powered, and without needing a laptop.

---

## Quick Start

1. Tap **Load SoundFont (.sf2)** to select a `.sf2` SoundFont file.
2. Tap **Load Style (.mid/.stl/.sty)** to load a style file.
3. Tap **START** (or **SYNC** followed by a chord pad / USB MIDI chord) to begin playing.
   * For the lowest audio latency, use **wired headphones** or the device speaker (Bluetooth audio adds ~100–300 ms latency).

---

## SoundFonts

Compatible soundfonts for SRA: https://archive.org/details/SF_zzdenis

---

## License

**SRA for Android** and **`libsracore`** are licensed under the **GNU Affero General Public License v3.0 (AGPL-3.0)** — see [LICENSE](LICENSE) for full terms.

This project also integrates compatible open-source components including FluidSynth (LGPL-2.1-or-later), GLib / libsndfile (LGPL-2.1-or-later), and Google Oboe / AndroidX (Apache-2.0).

Default SoundFont (Full edition): GeneralUser GS by S. Christian Collins (licensed under GeneralUser GS License v2.0).
