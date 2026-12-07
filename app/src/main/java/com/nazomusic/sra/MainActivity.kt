package com.nazomusic.sra

import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.MotionEvent
import android.widget.Button
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.nazomusic.sra.databinding.ActivityMainBinding
import java.io.File
import java.io.FileOutputStream

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var usbMidi: UsbMidiHandler
    private val uiHandler = Handler(Looper.getMainLooper())
    private var chordOffset = 0

    private data class ChordPadSpec(
        val button: Button,
        val rootPc: Int,
        val suffix: String,
        val bassPc: Int?,
        val baseNotes: IntArray
    )

    private lateinit var chordPads: List<ChordPadSpec>

    private val pickStyleLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let { loadStyleFromUri(it) }
    }

    private val pickSf2Launcher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let { loadSf2FromUri(it) }
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            refreshStatus()
            uiHandler.postDelayed(this, 60)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (!SraEngine.nativeInit(0, 0)) {
            Toast.makeText(this, getString(R.string.toast_init_failed), Toast.LENGTH_LONG).show()
        }

        usbMidi = UsbMidiHandler(this) { statusText ->
            runOnUiThread { binding.tvMidiStatus.text = statusText }
        }
        usbMidi.start()

        setupButtons()
        uiHandler.post(pollRunnable)
    }

    override fun onDestroy() {
        uiHandler.removeCallbacks(pollRunnable)
        usbMidi.stop()
        SraEngine.nativeDestroy()
        super.onDestroy()
    }

    private fun setupButtons() {
        binding.btnLoadStyle.setOnClickListener {
            pickStyleLauncher.launch(arrayOf("*/*"))
        }
        binding.btnLoadSf2.setOnClickListener {
            pickSf2Launcher.launch(arrayOf("*/*"))
        }

        binding.btnStart.setOnClickListener { SraEngine.nativeCommand(SraEngine.CMD_START) }
        binding.btnSyncStart.setOnClickListener { SraEngine.nativeCommand(SraEngine.CMD_SYNC_START) }
        binding.btnFadeout.setOnClickListener { SraEngine.nativeCommand(SraEngine.CMD_FADEOUT) }
        binding.btnTempoDown.setOnClickListener { SraEngine.nativeCommand(SraEngine.CMD_TEMPO_DOWN) }
        binding.btnTempoUp.setOnClickListener { SraEngine.nativeCommand(SraEngine.CMD_TEMPO_UP) }
        binding.btnReset.setOnClickListener { SraEngine.nativeCommand(SraEngine.CMD_RESET) }

        binding.btnIeA.setOnClickListener { SraEngine.nativeCommand(SraEngine.CMD_INTRO_ENDING_A) }
        binding.btnIeB.setOnClickListener { SraEngine.nativeCommand(SraEngine.CMD_INTRO_ENDING_B) }
        binding.btnIeC.setOnClickListener { SraEngine.nativeCommand(SraEngine.CMD_INTRO_ENDING_C) }
        binding.btnIeD.setOnClickListener { SraEngine.nativeCommand(SraEngine.CMD_INTRO_ENDING_D) }

        binding.btnMainA.setOnClickListener { SraEngine.nativeCommand(SraEngine.CMD_MAIN_A) }
        binding.btnMainB.setOnClickListener { SraEngine.nativeCommand(SraEngine.CMD_MAIN_B) }
        binding.btnMainC.setOnClickListener { SraEngine.nativeCommand(SraEngine.CMD_MAIN_C) }
        binding.btnMainD.setOnClickListener { SraEngine.nativeCommand(SraEngine.CMD_MAIN_D) }

        binding.btnFillA.setOnClickListener { SraEngine.nativeCommand(SraEngine.CMD_FILL_A) }
        binding.btnFillB.setOnClickListener { SraEngine.nativeCommand(SraEngine.CMD_FILL_B) }
        binding.btnFillC.setOnClickListener { SraEngine.nativeCommand(SraEngine.CMD_FILL_C) }
        binding.btnFillD.setOnClickListener { SraEngine.nativeCommand(SraEngine.CMD_FILL_D) }
        binding.btnBreak.setOnClickListener { SraEngine.nativeCommand(SraEngine.CMD_BREAK) }

        binding.btnPartDrum.setOnClickListener { SraEngine.nativeCommand(SraEngine.CMD_TOGGLE_DRUM) }
        binding.btnPartBass.setOnClickListener { SraEngine.nativeCommand(SraEngine.CMD_TOGGLE_ACCBASS) }
        binding.btnPartAcc.setOnClickListener { SraEngine.nativeCommand(SraEngine.CMD_TOGGLE_ACC) }
        binding.btnPartMbass.setOnClickListener { SraEngine.nativeCommand(SraEngine.CMD_TOGGLE_MBASS) }

        binding.btnChordFlat.setOnClickListener {
            if (chordOffset > -6) {
                chordOffset--
                updateChordPadLabels()
            }
        }
        binding.btnChordNatural.setOnClickListener {
            if (chordOffset != 0) {
                chordOffset = 0
                updateChordPadLabels()
            }
        }
        binding.btnChordSharp.setOnClickListener {
            if (chordOffset < 5) {
                chordOffset++
                updateChordPadLabels()
            }
        }

        chordPads = listOf(
            ChordPadSpec(binding.btnChordC, 0, "", null, intArrayOf(48, 52, 55)),
            ChordPadSpec(binding.btnChordF, 5, "", null, intArrayOf(41, 45, 48)),
            ChordPadSpec(binding.btnChordG, 7, "", null, intArrayOf(43, 47, 50)),
            ChordPadSpec(binding.btnChordGB, 7, "", 11, intArrayOf(47, 50, 55)),
            ChordPadSpec(binding.btnChordAm, 9, "m", null, intArrayOf(45, 48, 52)),
            ChordPadSpec(binding.btnChordDm, 2, "m", null, intArrayOf(50, 53, 57)),
            ChordPadSpec(binding.btnChordEm, 4, "m", null, intArrayOf(40, 43, 47)),
            ChordPadSpec(binding.btnChordE7, 4, "7", null, intArrayOf(40, 44, 47, 50)),
            ChordPadSpec(binding.btnChordC7, 0, "7", null, intArrayOf(48, 52, 55, 58)),
            ChordPadSpec(binding.btnChordD7, 2, "7", null, intArrayOf(50, 54, 57, 60)),
            ChordPadSpec(binding.btnChordA7, 9, "7", null, intArrayOf(45, 49, 52, 55)),
            ChordPadSpec(binding.btnChordFm, 5, "m", null, intArrayOf(41, 44, 48))
        )
        chordPads.forEach { setupChordPad(it) }
        updateChordPadLabels()
    }

    private fun updateChordPadLabels() {
        val sharpNames = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
        val flatNames = arrayOf("C", "Db", "D", "Eb", "E", "F", "Gb", "G", "Ab", "A", "Bb", "B")
        val names = if (chordOffset < 0) flatNames else sharpNames

        chordPads.forEach { spec ->
            val root = names[(spec.rootPc + chordOffset + 12) % 12]
            val label = if (spec.bassPc != null) {
                val bass = if (chordOffset == 1 && spec.bassPc == 11) {
                    "B#"
                } else {
                    names[(spec.bassPc + chordOffset + 12) % 12]
                }
                "$root${spec.suffix}/$bass"
            } else {
                "$root${spec.suffix}"
            }
            spec.button.text = label
        }

        binding.btnChordNatural.text = when {
            chordOffset > 0 -> getString(R.string.btn_chord_natural_offset, "+$chordOffset")
            chordOffset < 0 -> getString(R.string.btn_chord_natural_offset, "$chordOffset")
            else -> getString(R.string.btn_chord_natural)
        }
        binding.btnChordFlat.isEnabled = chordOffset > -6
        binding.btnChordSharp.isEnabled = chordOffset < 5
    }

    private fun setupChordPad(spec: ChordPadSpec) {
        var activeNotes: IntArray? = null
        spec.button.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    val notes = IntArray(spec.baseNotes.size) { i -> spec.baseNotes[i] + chordOffset }
                    activeNotes = notes
                    notes.forEach { SraEngine.nativeMidiIn(0x90, it, 100) }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    activeNotes?.forEach { SraEngine.nativeMidiIn(0x80, it, 0) }
                    activeNotes = null
                    v.performClick()
                    true
                }
                else -> false
            }
        }
    }

    private fun loadStyleFromUri(uri: Uri) {
        val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
        if (bytes == null || bytes.isEmpty()) {
            Toast.makeText(this, getString(R.string.toast_style_read_failed), Toast.LENGTH_SHORT).show()
            return
        }
        val ok = SraEngine.nativeLoadStyleMemory(bytes)
        val name = queryDisplayName(uri)
        Toast.makeText(
            this,
            if (ok) getString(R.string.toast_style_loaded, name)
            else getString(R.string.toast_style_invalid, name),
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun loadSf2FromUri(uri: Uri) {
        val name = queryDisplayName(uri)
        binding.tvSfStatus.text = getString(R.string.sf2_loading)
        Thread {
            val dest = File(cacheDir, "active.sf2")
            val copied = runCatching {
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(dest).use { output -> input.copyTo(output) }
                }
                true
            }.getOrDefault(false)

            val ok = copied && SraEngine.nativeLoadSoundFont(dest.absolutePath)
            runOnUiThread {
                binding.tvSfStatus.text = if (ok) {
                    getString(R.string.sf2_loaded, name)
                } else {
                    getString(R.string.sf2_load_failed)
                }
                Toast.makeText(
                    this,
                    if (ok) getString(R.string.toast_sf2_loaded, name)
                    else getString(R.string.toast_sf2_load_failed),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }.start()
    }

    private fun queryDisplayName(uri: Uri): String {
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) {
                return cursor.getString(idx)
            }
        }
        return uri.lastPathSegment ?: "unknown"
    }

    private fun refreshStatus() {
        val st = SraEngine.getStatus()
        binding.tvStyleName.text = if (st.styleLoaded) {
            getString(R.string.style_loaded, st.styleName)
        } else {
            getString(R.string.style_unloaded)
        }
        binding.tvTempoSig.text = "${st.tempo} BPM  ${st.beatsPerBar}/${st.noteValue}"
        binding.tvChord.text = st.chordName.ifEmpty { "---" }
        binding.tvBeat.text = when {
            st.playing -> "Bar ${st.currentBar}/${st.totalBars}  ${st.beatStr}"
            st.syncStart -> "[SYNC]"
            else -> "[STOP]"
        }

        binding.btnStart.text = if (st.playing) "STOP" else "START"
        setTint(binding.btnStart, if (st.playing) 0xFFC62828.toInt() else 0xFF2E7D32.toInt())
        setTint(binding.btnSyncStart, if (st.syncStart) 0xFFEF6C00.toInt() else 0xFF37474F.toInt())
        setTint(binding.btnFadeout, if (st.fadeout) 0xFFEF6C00.toInt() else 0xFF37474F.toInt())

        setTint(binding.btnPartDrum, if (st.partDrum) 0xFF2E7D32.toInt() else 0xFF37474F.toInt())
        setTint(binding.btnPartBass, if (st.partAccBass) 0xFF2E7D32.toInt() else 0xFF37474F.toInt())
        setTint(binding.btnPartAcc, if (st.partAcc) 0xFF2E7D32.toInt() else 0xFF37474F.toInt())
        setTint(binding.btnPartMbass, if (st.partMbass) 0xFF2E7D32.toInt() else 0xFF37474F.toInt())
    }

    private fun setTint(btn: Button, color: Int) {
        btn.backgroundTintList = ColorStateList.valueOf(color)
    }
}
