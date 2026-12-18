package com.nazomusic.sra

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.provider.OpenableColumns
import android.view.MotionEvent
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.nazomusic.sra.databinding.ActivityMainBinding
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var usbMidi: UsbMidiHandler
    private val uiHandler = Handler(Looper.getMainLooper())
    private var chordOffset = 0
    private var splitPoint = 60
    private var nnsMode = false
    private var customEditMode = false
    private var savedStyleName: String? = null

    private val prefs by lazy { getSharedPreferences(PREFS_NAME, MODE_PRIVATE) }

    companion object {
        private const val PREFS_NAME = "sra_prefs"
        private const val KEY_STYLE_NAME = "last_style_name"
        private const val KEY_SF2_NAME = "last_sf2_name"
        private const val KEY_CHORD_OFFSET = "chord_offset"
        private const val KEY_NNS_MODE = "nns_mode"
        private const val KEY_CHANNEL = "key_channel"
        private const val KEY_CTRL_OFFSET = "ctrl_offset"
        private const val KEY_SPLIT_POINT = "split_point"
        private const val KEY_ON_BASS = "on_bass"
        private const val KEY_CTRL_DEVICE_NAME = "ctrl_device_name"
        private const val KEY_OUTPUT_DEVICE_NAME = "output_device_name"
        private const val KEY_REVERB_LEVEL = "reverb_level"
        private const val KEY_REVERB_ROOM = "reverb_room"
        private const val KEY_CHORUS_LEVEL = "chorus_level"
        private const val KEY_CUSTOM_CHORD_PREFIX = "custom_chord_"
        private const val STYLE_FILE_NAME = "last_style.bin"
        private const val SF2_FILE_NAME = "active.sf2"
        private const val DEFAULT_STYLE_ASSET = "style0.mid"
        private const val DEFAULT_SF_ASSET = "default.sf3"
        private const val DEFAULT_SF_LABEL = "GeneralUser-GS (SF3)"
        private const val CTRL_CFG_NAME = "ctrl.cfg"
        private const val INIT_HEX_NAME = "sra_init.hex"
        private val NOTE_NAMES = arrayOf("C", "C#", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B")
        private val SLOT_NAMES = arrayOf(
            "IntroA", "MainA", "FillA", "MainB", "FillB", "EndA",
            "IntroB", "MainC", "FillC", "MainD", "FillD", "EndB",
            "IntroC", "EndC", "IntroD", "EndD", "FillE", "Break"
        )
    }

    private data class ChordTypeDef(
        val suffix: String,
        val displayName: String,
        val intervals: IntArray
    )

    private val chordTypes = listOf(
        ChordTypeDef("", "(Major)", intArrayOf(0, 4, 7)),
        ChordTypeDef("6", "6", intArrayOf(0, 4, 7, 9)),
        ChordTypeDef("7", "7", intArrayOf(0, 4, 7, 10)),
        ChordTypeDef("maj7", "maj7", intArrayOf(0, 4, 7, 11)),
        ChordTypeDef("9", "9", intArrayOf(0, 4, 7, 10, 14)),
        ChordTypeDef("add9", "add9", intArrayOf(0, 4, 7, 14)),
        ChordTypeDef("maj9", "maj9", intArrayOf(0, 4, 7, 11, 14)),
        ChordTypeDef("sus4", "sus4", intArrayOf(0, 5, 7)),
        ChordTypeDef("7sus4", "7sus4", intArrayOf(0, 5, 7, 10)),
        ChordTypeDef("m", "m", intArrayOf(0, 3, 7)),
        ChordTypeDef("m6", "m6", intArrayOf(0, 3, 7, 9)),
        ChordTypeDef("m7", "m7", intArrayOf(0, 3, 7, 10)),
        ChordTypeDef("m9", "m9", intArrayOf(0, 3, 7, 10, 14)),
        ChordTypeDef("madd9", "madd9", intArrayOf(0, 3, 7, 14)),
        ChordTypeDef("msus4", "msus4", intArrayOf(0, 3, 5, 7)),
        ChordTypeDef("m7sus4", "m7sus4", intArrayOf(0, 3, 5, 7, 10)),
        ChordTypeDef("aug", "aug", intArrayOf(0, 4, 8)),
        ChordTypeDef("dim", "dim", intArrayOf(0, 3, 6)),
        ChordTypeDef("dim7", "dim7", intArrayOf(0, 3, 6, 9)),
        ChordTypeDef("m75b", "m75b", intArrayOf(0, 3, 6, 10)),
        ChordTypeDef("sus", "sus", intArrayOf(0, 7, 12)),
        ChordTypeDef("7sus", "7sus", intArrayOf(0, 7, 10))
    )

    private data class ChordPadSpec(
        val button: Button,
        val rootPc: Int,
        val suffix: String,
        val bassPc: Int?,
        val intervals: IntArray
    )

    private data class CustomChordData(
        val rootPc: Int,
        val typeIndex: Int,
        val bassPc: Int?
    )

    private data class CustomChordSlot(
        val index: Int,
        val button: Button,
        var data: CustomChordData?
    )

    private lateinit var chordPads: List<ChordPadSpec>
    private lateinit var customSlots: List<CustomChordSlot>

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

    private val pickCfgLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let { saveConfigFileFromUri(it, CTRL_CFG_NAME) }
    }

    private val pickHexLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let { saveConfigFileFromUri(it, INIT_HEX_NAME) }
    }

    private val blePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants.values.all { it }) {
            showBleMidiScanDialog()
        } else {
            Toast.makeText(this, getString(R.string.ble_permission_denied), Toast.LENGTH_SHORT).show()
        }
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            refreshStatus()
            uiHandler.postDelayed(this, 200)
        }
    }

    private val immediateRefreshRunnable = Runnable {
        if (!isFinishing && !isDestroyed) {
            refreshStatus()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        chordOffset = prefs.getInt(KEY_CHORD_OFFSET, 0).coerceIn(-5, 5)
        splitPoint = prefs.getInt(KEY_SPLIT_POINT, 60).coerceIn(48, 72)
        nnsMode = prefs.getBoolean(KEY_NNS_MODE, false)
        val initChannel = prefs.getInt(KEY_CHANNEL, 0).let { if (it == 3) 3 else 0 }
        val initOffset = prefs.getInt(KEY_CTRL_OFFSET, 0).coerceIn(-2, 2)

        ensureDefaultAssets()

        SraEngine.onUpdateListener = {
            uiHandler.removeCallbacks(immediateRefreshRunnable)
            uiHandler.post(immediateRefreshRunnable)
        }

        if (!SraEngine.nativeInit(filesDir.absolutePath, initChannel, initOffset)) {
            Toast.makeText(this, getString(R.string.toast_init_failed), Toast.LENGTH_LONG).show()
        } else {
            val revLevel = prefs.getInt(KEY_REVERB_LEVEL, 90).coerceIn(0, 100)
            val revRoom = prefs.getInt(KEY_REVERB_ROOM, 40).coerceIn(0, 100)
            val choLevel = prefs.getInt(KEY_CHORUS_LEVEL, 40).coerceIn(0, 100)
            SraEngine.nativeSetEffects(revLevel, revRoom, choLevel)
            SraEngine.nativeSetSplitPoint(splitPoint)
            if (!prefs.getBoolean(KEY_ON_BASS, true)) {
                SraEngine.nativeCommand(SraEngine.CMD_TOGGLE_ON_BASS)
            }
            restoreSavedFiles()
        }

        usbMidi = UsbMidiHandler(this) { statusText ->
            runOnUiThread { binding.tvMidiStatus.text = statusText }
        }
        usbMidi.setCtrlDeviceName(prefs.getString(KEY_CTRL_DEVICE_NAME, null))
        SraEngine.onMidiOutputListener = { packed ->
            usbMidi.sendPackedMidi(packed)
        }
        usbMidi.setOutputDeviceName(prefs.getString(KEY_OUTPUT_DEVICE_NAME, null))
        usbMidi.start()

        setupButtons()
        uiHandler.post(pollRunnable)
    }

    override fun onDestroy() {
        SraEngine.onUpdateListener = null
        SraEngine.onMidiOutputListener = null
        uiHandler.removeCallbacks(pollRunnable)
        uiHandler.removeCallbacks(immediateRefreshRunnable)
        usbMidi.stop()
        SraEngine.nativeDestroy()
        super.onDestroy()
    }

    private fun setupTempoRepeatButton(button: Button, cmd: Int) {
        val repeatRunnable = object : Runnable {
            override fun run() {
                SraEngine.nativeCommand(cmd)
                uiHandler.postDelayed(this, 65)
            }
        }
        button.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    SraEngine.nativeCommand(cmd)
                    uiHandler.removeCallbacks(repeatRunnable)
                    uiHandler.postDelayed(repeatRunnable, 400)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    uiHandler.removeCallbacks(repeatRunnable)
                    v.performClick()
                    true
                }
                else -> false
            }
        }
    }

    private fun setupButtons() {
        binding.btnLoadStyle.setOnClickListener {
            pickStyleLauncher.launch(arrayOf("*/*"))
        }
        binding.btnLoadSf2.setOnClickListener {
            pickSf2Launcher.launch(arrayOf("*/*"))
        }
        binding.btnSettings.setOnClickListener {
            showSettingsDialog()
        }

        binding.btnStart.setOnClickListener { SraEngine.nativeCommand(SraEngine.CMD_START) }
        binding.btnSyncStart.setOnClickListener { SraEngine.nativeCommand(SraEngine.CMD_SYNC_START) }
        binding.btnFadeout.setOnClickListener { SraEngine.nativeCommand(SraEngine.CMD_FADEOUT) }
        setupTempoRepeatButton(binding.btnTempoDown, SraEngine.CMD_TEMPO_DOWN)
        setupTempoRepeatButton(binding.btnTempoUp, SraEngine.CMD_TEMPO_UP)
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
            if (chordOffset > -5) {
                chordOffset--
                prefs.edit().putInt(KEY_CHORD_OFFSET, chordOffset).apply()
                updateChordPadLabels()
            }
        }
        binding.btnChordNatural.setOnClickListener {
            if (chordOffset != 0) {
                chordOffset = 0
                prefs.edit().putInt(KEY_CHORD_OFFSET, chordOffset).apply()
                updateChordPadLabels()
            }
        }
        binding.btnChordSharp.setOnClickListener {
            if (chordOffset < 5) {
                chordOffset++
                prefs.edit().putInt(KEY_CHORD_OFFSET, chordOffset).apply()
                updateChordPadLabels()
            }
        }

        chordPads = listOf(
            ChordPadSpec(binding.btnChordC, 0, "", null, intArrayOf(0, 4, 7)),
            ChordPadSpec(binding.btnChordF, 5, "", null, intArrayOf(0, 4, 7)),
            ChordPadSpec(binding.btnChordG, 7, "", null, intArrayOf(0, 4, 7)),
            ChordPadSpec(binding.btnChordGB, 7, "", 11, intArrayOf(0, 4, 7)),
            ChordPadSpec(binding.btnChordAm, 9, "m", null, intArrayOf(0, 3, 7)),
            ChordPadSpec(binding.btnChordDm, 2, "m", null, intArrayOf(0, 3, 7)),
            ChordPadSpec(binding.btnChordEm, 4, "m", null, intArrayOf(0, 3, 7)),
            ChordPadSpec(binding.btnChordE7, 4, "7", null, intArrayOf(0, 4, 7, 10)),
            ChordPadSpec(binding.btnChordC7, 0, "7", null, intArrayOf(0, 4, 7, 10)),
            ChordPadSpec(binding.btnChordD7, 2, "7", null, intArrayOf(0, 4, 7, 10)),
            ChordPadSpec(binding.btnChordA7, 9, "7", null, intArrayOf(0, 4, 7, 10)),
            ChordPadSpec(binding.btnChordFm, 5, "m", null, intArrayOf(0, 3, 7))
        )
        chordPads.forEach { setupChordPad(it) }

        val customButtons = listOf(
            binding.btnCustomChord1, binding.btnCustomChord2,
            binding.btnCustomChord3, binding.btnCustomChord4,
            binding.btnCustomChord5, binding.btnCustomChord6,
            binding.btnCustomChord7, binding.btnCustomChord8,
            binding.btnCustomChord9, binding.btnCustomChord10,
            binding.btnCustomChord11, binding.btnCustomChord12
        )
        customSlots = customButtons.mapIndexed { idx, btn ->
            CustomChordSlot(idx, btn, loadCustomChordSlot(idx))
        }
        customSlots.forEach { setupCustomChordPad(it) }

        binding.btnNnsToggle.setOnClickListener {
            nnsMode = !nnsMode
            prefs.edit().putBoolean(KEY_NNS_MODE, nnsMode).apply()
            updateChordPadLabels()
        }

        binding.btnCustomChord.setOnClickListener {
            customEditMode = !customEditMode
            updateChordPadLabels()
        }

        updateChordPadLabels()
    }

    private fun formatChordLabel(rootPc: Int, suffix: String, bassPc: Int?): String {
        val useNns = nnsMode && !customEditMode
        if (useNns) {
            val nnsDegrees = arrayOf("1", "b2", "2", "b3", "3", "4", "#4", "5", "b6", "6", "b7", "7")
            val root = nnsDegrees[(rootPc + 12) % 12]
            val nnsSuffix = suffix.replace("7", "⁷")
            return if (bassPc != null) {
                val bass = nnsDegrees[(bassPc + 12) % 12]
                "$root$nnsSuffix/$bass"
            } else {
                "$root$nnsSuffix"
            }
        }

        val root = NOTE_NAMES[(rootPc + chordOffset + 12) % 12]
        return if (bassPc != null) {
            val bass = NOTE_NAMES[(bassPc + chordOffset + 12) % 12]
            "$root$suffix/$bass"
        } else {
            "$root$suffix"
        }
    }

    private fun updateChordPadLabels() {
        chordPads.forEach { spec ->
            spec.button.text = formatChordLabel(spec.rootPc, spec.suffix, spec.bassPc)
        }

        customSlots.forEach { slot ->
            val d = slot.data
            slot.button.text = if (d != null) {
                val suffix = chordTypes.getOrNull(d.typeIndex)?.suffix ?: ""
                formatChordLabel(d.rootPc, suffix, d.bassPc)
            } else {
                ""
            }
            setTint(
                slot.button,
                if (customEditMode) 0xFF455A64.toInt() else 0xFF1E272C.toInt()
            )
        }

        binding.btnChordNatural.text = when {
            chordOffset > 0 -> getString(R.string.btn_chord_natural_offset, "+$chordOffset")
            chordOffset < 0 -> getString(R.string.btn_chord_natural_offset, "$chordOffset")
            else -> getString(R.string.btn_chord_natural)
        }
        binding.btnChordFlat.isEnabled = chordOffset > -5
        binding.btnChordSharp.isEnabled = chordOffset < 5
        setTint(binding.btnNnsToggle, if (nnsMode && !customEditMode) 0xFF00838F.toInt() else 0xFF37474F.toInt())
        setTint(binding.btnCustomChord, if (customEditMode) 0xFFEF6C00.toInt() else 0xFF37474F.toInt())
    }

    private fun buildChordNotes(rootPc: Int, intervals: IntArray, bassPc: Int?): IntArray {
        val transposedRootPc = (rootPc + chordOffset + 12) % 12
        val maxInterval = intervals.maxOrNull() ?: 0
        var rootNote = 36 + transposedRootPc
        while (rootNote + maxInterval >= splitPoint && rootNote - 12 >= 24) {
            rootNote -= 12
        }
        val notes = mutableListOf<Int>()
        if (bassPc != null && bassPc != rootPc) {
            val transposedBassPc = (bassPc + chordOffset + 12) % 12
            val diff = (transposedRootPc - transposedBassPc + 12) % 12
            notes.add(rootNote - diff)
        }
        intervals.forEach { interval ->
            notes.add(rootNote + interval)
        }
        return notes.toIntArray()
    }

    private fun buildCustomChordNotes(data: CustomChordData): IntArray {
        val def = chordTypes.getOrElse(data.typeIndex) { chordTypes[0] }
        return buildChordNotes(data.rootPc, def.intervals, data.bassPc)
    }

    private fun setupCustomChordPad(slot: CustomChordSlot) {
        var activeNotes: IntArray? = null
        slot.button.setOnTouchListener { v, event ->
            if (customEditMode) {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        v.isPressed = true
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        v.isPressed = false
                        v.performClick()
                        showEditCustomChordDialog(slot)
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        v.isPressed = false
                        true
                    }
                    else -> false
                }
            } else {
                val data = slot.data ?: return@setOnTouchListener false
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        v.isPressed = true
                        val notes = buildCustomChordNotes(data)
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
    }

    private fun showEditCustomChordDialog(slot: CustomChordSlot) {
        val padPx = (16 * resources.displayMetrics.density).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padPx, padPx, padPx, 0)
        }

        val lblRoot = TextView(this).apply { text = getString(R.string.label_root_note) }
        val spRoot = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                NOTE_NAMES
            )
        }

        val lblType = TextView(this).apply {
            text = getString(R.string.label_chord_type)
            setPadding(0, padPx / 2, 0, 0)
        }
        val spType = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                chordTypes.map { it.displayName }
            )
        }

        val lblBass = TextView(this).apply {
            text = getString(R.string.label_bass_note)
            setPadding(0, padPx / 2, 0, 0)
        }
        val bassOptions = listOf(getString(R.string.bass_none)) + NOTE_NAMES
        val spBass = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                bassOptions
            )
        }

        val existing = slot.data
        if (existing != null) {
            spRoot.setSelection((existing.rootPc + chordOffset + 12) % 12)
            spType.setSelection(existing.typeIndex.coerceIn(0, chordTypes.lastIndex))
            spBass.setSelection(
                if (existing.bassPc != null) ((existing.bassPc + chordOffset + 12) % 12) + 1 else 0
            )
        }

        container.addView(lblRoot)
        container.addView(spRoot)
        container.addView(lblType)
        container.addView(spType)
        container.addView(lblBass)
        container.addView(spBass)

        AlertDialog.Builder(this)
            .setTitle(getString(R.string.dialog_custom_chord_title, slot.index + 1))
            .setView(container)
            .setPositiveButton(R.string.btn_save) { _, _ ->
                val displayedRoot = spRoot.selectedItemPosition
                val baseRoot = (displayedRoot - chordOffset + 12) % 12
                val typeIdx = spType.selectedItemPosition
                val bassPos = spBass.selectedItemPosition
                val baseBass = if (bassPos == 0) null else ((bassPos - 1) - chordOffset + 12) % 12

                val newData = CustomChordData(baseRoot, typeIdx, baseBass)
                slot.data = newData
                saveCustomChordSlot(slot.index, newData)
                updateChordPadLabels()
            }
            .setNeutralButton(R.string.btn_clear) { _, _ ->
                slot.data = null
                saveCustomChordSlot(slot.index, null)
                updateChordPadLabels()
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    private fun saveCustomChordSlot(index: Int, data: CustomChordData?) {
        val editor = prefs.edit()
        val key = "$KEY_CUSTOM_CHORD_PREFIX$index"
        if (data == null) {
            editor.remove(key)
        } else {
            editor.putString(key, "${data.rootPc}|${data.typeIndex}|${data.bassPc ?: -1}")
        }
        editor.apply()
    }

    private fun loadCustomChordSlot(index: Int): CustomChordData? {
        val raw = prefs.getString("$KEY_CUSTOM_CHORD_PREFIX$index", null) ?: return null
        val parts = raw.split("|")
        if (parts.size != 3) return null
        val root = parts[0].toIntOrNull()?.takeIf { it in 0..11 } ?: return null
        val typeIdx = parts[1].toIntOrNull()?.takeIf { it in chordTypes.indices } ?: return null
        val bassRaw = parts[2].toIntOrNull() ?: return null
        val bass = if (bassRaw in 0..11) bassRaw else null
        return CustomChordData(root, typeIdx, bass)
    }

    private fun setupChordPad(spec: ChordPadSpec) {
        var activeNotes: IntArray? = null
        spec.button.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    val notes = buildChordNotes(spec.rootPc, spec.intervals, spec.bassPc)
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

    private fun ensureDefaultAssets() {
        listOf(CTRL_CFG_NAME, INIT_HEX_NAME).forEach { name ->
            val dest = File(filesDir, name)
            if (!dest.exists()) {
                runCatching {
                    assets.open(name).use { input ->
                        FileOutputStream(dest).use { output -> input.copyTo(output) }
                    }
                }
            }
        }
    }

    private fun loadDefaultStyleFromAssets(): Boolean {
        val bytes = runCatching { assets.open(DEFAULT_STYLE_ASSET).use { it.readBytes() } }.getOrNull()
        if (bytes != null && bytes.isNotEmpty() && SraEngine.nativeLoadStyleMemory(bytes)) {
            savedStyleName = DEFAULT_STYLE_ASSET
            return true
        }
        return false
    }

    private fun hasDefaultSoundFontAsset(): Boolean {
        return runCatching {
            assets.list("")?.contains(DEFAULT_SF_ASSET) == true
        }.getOrDefault(false)
    }

    private fun loadDefaultSoundFontFromAssets(showToast: Boolean = false) {
        binding.tvSfStatus.text = getString(R.string.sf2_loading)
        Thread {
            val dest = File(filesDir, SF2_FILE_NAME)
            val copied = runCatching {
                assets.open(DEFAULT_SF_ASSET).use { input ->
                    FileOutputStream(dest).use { output -> input.copyTo(output) }
                }
                true
            }.getOrDefault(false)
            val ok = copied && SraEngine.nativeLoadSoundFont(dest.absolutePath)
            if (ok) {
                prefs.edit().putString(KEY_SF2_NAME, DEFAULT_SF_LABEL).apply()
            }
            runOnUiThread {
                binding.tvSfStatus.text = if (ok) {
                    getString(R.string.sf2_loaded, DEFAULT_SF_LABEL)
                } else {
                    getString(R.string.sf2_load_failed)
                }
                if (showToast) {
                    Toast.makeText(
                        this,
                        if (ok) getString(R.string.toast_default_sf_loaded)
                        else getString(R.string.sf2_load_failed),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }.start()
    }

    private fun restoreSavedFiles() {
        val styleFile = File(filesDir, STYLE_FILE_NAME)
        if (styleFile.exists()) {
            val bytes = runCatching { styleFile.readBytes() }.getOrNull()
            if (bytes != null && bytes.isNotEmpty() && SraEngine.nativeLoadStyleMemory(bytes)) {
                savedStyleName = prefs.getString(KEY_STYLE_NAME, null)
            }
        } else {
            loadDefaultStyleFromAssets()
        }

        val sf2File = File(filesDir, SF2_FILE_NAME)
        if (sf2File.exists()) {
            val sf2Name = prefs.getString(KEY_SF2_NAME, SF2_FILE_NAME) ?: SF2_FILE_NAME
            binding.tvSfStatus.text = getString(R.string.sf2_loading)
            Thread {
                val ok = SraEngine.nativeLoadSoundFont(sf2File.absolutePath)
                runOnUiThread {
                    binding.tvSfStatus.text = if (ok) {
                        getString(R.string.sf2_loaded, sf2Name)
                    } else {
                        getString(R.string.sf2_load_failed)
                    }
                }
            }.start()
        } else if (hasDefaultSoundFontAsset()) {
            loadDefaultSoundFontFromAssets()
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
        if (ok) {
            savedStyleName = name
            prefs.edit().putString(KEY_STYLE_NAME, name).apply()
            runCatching { File(filesDir, STYLE_FILE_NAME).writeBytes(bytes) }
        }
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
            val tmp = File(filesDir, "$SF2_FILE_NAME.tmp")
            val dest = File(filesDir, SF2_FILE_NAME)
            val copied = runCatching {
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(tmp).use { output -> input.copyTo(output) }
                }
                true
            }.getOrDefault(false)

            var ok = false
            if (copied) {
                if (tmp.renameTo(dest) || tmp.copyTo(dest, overwrite = true).let { tmp.delete(); true }) {
                    ok = SraEngine.nativeLoadSoundFont(dest.absolutePath)
                }
            } else {
                tmp.delete()
            }

            if (ok) {
                prefs.edit().putString(KEY_SF2_NAME, name).apply()
            }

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

    private fun showSettingsDialog() {
        val padPx = (16 * resources.displayMetrics.density).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padPx, padPx, padPx, 0)
        }

        var dialog: AlertDialog? = null

        val btnBle = Button(this).apply {
            text = getString(R.string.btn_ble_midi)
            setOnClickListener {
                dialog?.dismiss()
                startBleMidiFlow()
            }
        }

        val allowedChannels = intArrayOf(0, 3)
        val channelLabels = arrayOf("Ch 1", "Ch 4")
        val curChannel = prefs.getInt(KEY_CHANNEL, 0).let { if (it == 3) 3 else 0 }

        val lblCh = TextView(this).apply {
            text = getString(R.string.label_key_channel)
            setPadding(0, padPx / 2, 0, 0)
        }
        val spCh = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                channelLabels
            )
            setSelection(if (curChannel == 3) 1 else 0)
        }

        val allowedOffsets = intArrayOf(-2, -1, 0, 1, 2)
        val offsetLabels = arrayOf("-2", "-1", "0", "+1", "+2")
        val curOffset = prefs.getInt(KEY_CTRL_OFFSET, 0).coerceIn(-2, 2)

        val lblOffset = TextView(this).apply {
            text = getString(R.string.label_ctrl_offset)
            setPadding(0, padPx / 2, 0, 0)
        }
        val spOffset = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                offsetLabels
            )
            setSelection(allowedOffsets.indexOf(curOffset).coerceAtLeast(0))
        }

        val splitNotes = (48..72).toList()
        val splitLabels = splitNotes.map { note ->
            val name = NOTE_NAMES[note % 12]
            val oct = (note / 12) - 1
            "$name$oct ($note)"
        }
        val lblSplit = TextView(this).apply {
            text = getString(R.string.label_split_point)
            setPadding(0, padPx / 2, 0, 0)
        }
        val spSplit = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                splitLabels
            )
            setSelection(splitNotes.indexOf(splitPoint).let { if (it >= 0) it else 12 })
        }

        val curOnBass = prefs.getBoolean(KEY_ON_BASS, true)
        val cbOnBass = CheckBox(this).apply {
            text = getString(R.string.label_on_bass)
            isChecked = curOnBass
            setPadding(0, padPx / 2, 0, padPx / 4)
        }

        val curCtrlName = prefs.getString(KEY_CTRL_DEVICE_NAME, null)
        val connectedNames = usbMidi.getConnectedDeviceNames()
        val ctrlCandidates = mutableListOf(getString(R.string.ctrl_device_none))
        connectedNames.forEach { ctrlCandidates.add(it) }
        if (!curCtrlName.isNullOrEmpty() && !connectedNames.contains(curCtrlName)) {
            ctrlCandidates.add(curCtrlName)
        }
        val lblCtrlDev = TextView(this).apply {
            text = getString(R.string.label_ctrl_device)
            setPadding(0, padPx / 2, 0, 0)
        }
        val spCtrlDev = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                ctrlCandidates
            )
            val selIdx = if (curCtrlName.isNullOrEmpty()) 0 else ctrlCandidates.indexOf(curCtrlName).coerceAtLeast(0)
            setSelection(selIdx)
        }

        val curOutName = prefs.getString(KEY_OUTPUT_DEVICE_NAME, null)
        val outConnectedNames = usbMidi.getConnectedOutputDeviceNames()
        val outCandidates = mutableListOf(getString(R.string.output_device_none))
        outConnectedNames.forEach { outCandidates.add(it) }
        if (!curOutName.isNullOrEmpty() && !outConnectedNames.contains(curOutName)) {
            outCandidates.add(curOutName)
        }
        val lblOutDev = TextView(this).apply {
            text = getString(R.string.label_output_device)
            setPadding(0, padPx / 2, 0, 0)
        }
        val spOutDev = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                outCandidates
            )
            val selIdx = if (curOutName.isNullOrEmpty()) 0 else outCandidates.indexOf(curOutName).coerceAtLeast(0)
            setSelection(selIdx)
        }

        val btnPickCfg = Button(this).apply {
            text = getString(R.string.btn_pick_ctrl_cfg)
            setOnClickListener {
                dialog?.dismiss()
                pickCfgLauncher.launch(arrayOf("*/*"))
            }
        }
        val btnPickHex = Button(this).apply {
            text = getString(R.string.btn_pick_init_hex)
            setOnClickListener {
                dialog?.dismiss()
                pickHexLauncher.launch(arrayOf("*/*"))
            }
        }
        val btnDefaultStyle = Button(this).apply {
            text = getString(R.string.btn_reset_default_style)
            setOnClickListener {
                dialog?.dismiss()
                File(filesDir, STYLE_FILE_NAME).delete()
                prefs.edit().remove(KEY_STYLE_NAME).apply()
                if (loadDefaultStyleFromAssets()) {
                    Toast.makeText(
                        this@MainActivity,
                        getString(R.string.toast_default_style_loaded),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

        var curRevLevel = prefs.getInt(KEY_REVERB_LEVEL, 90).coerceIn(0, 100)
        var curRevRoom = prefs.getInt(KEY_REVERB_ROOM, 40).coerceIn(0, 100)
        var curChoLevel = prefs.getInt(KEY_CHORUS_LEVEL, 40).coerceIn(0, 100)
        val savedRevLevel = curRevLevel
        val savedRevRoom = curRevRoom
        val savedChoLevel = curChoLevel

        fun createEffectSlider(
            labelRes: Int,
            initial: Int,
            onChange: (Int) -> Unit
        ): Pair<TextView, SeekBar> {
            val lbl = TextView(this).apply {
                text = getString(labelRes, initial)
                setPadding(0, padPx / 2, 0, 0)
            }
            val bar = SeekBar(this).apply {
                max = 100
                progress = initial
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        lbl.text = getString(labelRes, progress)
                        onChange(progress)
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {}
                })
            }
            return lbl to bar
        }

        val (lblRevLvl, sbRevLvl) = createEffectSlider(R.string.label_reverb_level, curRevLevel) {
            curRevLevel = it
            SraEngine.nativeSetEffects(curRevLevel, curRevRoom, curChoLevel)
        }
        val (lblRevRoom, sbRevRoom) = createEffectSlider(R.string.label_reverb_room, curRevRoom) {
            curRevRoom = it
            SraEngine.nativeSetEffects(curRevLevel, curRevRoom, curChoLevel)
        }
        val (lblChoLvl, sbChoLvl) = createEffectSlider(R.string.label_chorus_level, curChoLevel) {
            curChoLevel = it
            SraEngine.nativeSetEffects(curRevLevel, curRevRoom, curChoLevel)
        }

        container.addView(btnBle)
        container.addView(lblCh)
        container.addView(spCh)
        container.addView(lblOffset)
        container.addView(spOffset)
        container.addView(lblSplit)
        container.addView(spSplit)
        container.addView(cbOnBass)
        container.addView(lblCtrlDev)
        container.addView(spCtrlDev)
        container.addView(lblOutDev)
        container.addView(spOutDev)
        container.addView(lblRevLvl)
        container.addView(sbRevLvl)
        container.addView(lblRevRoom)
        container.addView(sbRevRoom)
        container.addView(lblChoLvl)
        container.addView(sbChoLvl)
        container.addView(btnPickCfg)
        container.addView(btnPickHex)
        container.addView(btnDefaultStyle)
        if (hasDefaultSoundFontAsset()) {
            val btnDefaultSf = Button(this).apply {
                text = getString(R.string.btn_reset_default_sf)
                setOnClickListener {
                    dialog?.dismiss()
                    loadDefaultSoundFontFromAssets(showToast = true)
                }
            }
            container.addView(btnDefaultSf)
        }

        val scrollWrapper = ScrollView(this).apply {
            addView(container)
        }

        dialog = AlertDialog.Builder(this)
            .setTitle(R.string.settings_title)
            .setView(scrollWrapper)
            .setPositiveButton(R.string.btn_save) { _, _ ->
                val newChannel = allowedChannels[spCh.selectedItemPosition]
                val newOffset = allowedOffsets[spOffset.selectedItemPosition]
                val newSplit = splitNotes[spSplit.selectedItemPosition]
                val newOnBass = cbOnBass.isChecked
                val ctrlPos = spCtrlDev.selectedItemPosition

                if (newOnBass != curOnBass) {
                    prefs.edit().putBoolean(KEY_ON_BASS, newOnBass).apply()
                    SraEngine.nativeCommand(SraEngine.CMD_TOGGLE_ON_BASS)
                }
                val newCtrlName = if (ctrlPos == 0) null else ctrlCandidates[ctrlPos]
                val outPos = spOutDev.selectedItemPosition
                val newOutName = if (outPos == 0) null else outCandidates[outPos]

                if (newSplit != splitPoint) {
                    splitPoint = newSplit
                    prefs.edit().putInt(KEY_SPLIT_POINT, splitPoint).apply()
                    SraEngine.nativeSetSplitPoint(splitPoint)
                }

                prefs.edit()
                    .putInt(KEY_REVERB_LEVEL, curRevLevel)
                    .putInt(KEY_REVERB_ROOM, curRevRoom)
                    .putInt(KEY_CHORUS_LEVEL, curChoLevel)
                    .apply()
                SraEngine.nativeSetEffects(curRevLevel, curRevRoom, curChoLevel)

                if (newCtrlName != curCtrlName) {
                    prefs.edit().apply {
                        if (newCtrlName == null) remove(KEY_CTRL_DEVICE_NAME)
                        else putString(KEY_CTRL_DEVICE_NAME, newCtrlName)
                    }.apply()
                    usbMidi.setCtrlDeviceName(newCtrlName)
                }

                if (newOutName != curOutName) {
                    prefs.edit().apply {
                        if (newOutName == null) remove(KEY_OUTPUT_DEVICE_NAME)
                        else putString(KEY_OUTPUT_DEVICE_NAME, newOutName)
                    }.apply()
                    usbMidi.setOutputDeviceName(newOutName)
                }

                if (newChannel != curChannel || newOffset != curOffset) {
                    prefs.edit()
                        .putInt(KEY_CHANNEL, newChannel)
                        .putInt(KEY_CTRL_OFFSET, newOffset)
                        .apply()
                    Toast.makeText(
                        this,
                        getString(R.string.settings_restart_hint),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            .setNegativeButton(R.string.btn_cancel) { _, _ ->
                SraEngine.nativeSetEffects(savedRevLevel, savedRevRoom, savedChoLevel)
            }
            .setOnCancelListener {
                SraEngine.nativeSetEffects(savedRevLevel, savedRevRoom, savedChoLevel)
            }
            .create()

        dialog.show()
    }

    private fun saveConfigFileFromUri(uri: Uri, targetName: String) {
        val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
        if (bytes == null) {
            Toast.makeText(this, getString(R.string.toast_file_read_failed), Toast.LENGTH_SHORT).show()
            return
        }
        val ok = runCatching {
            File(filesDir, targetName).writeBytes(bytes)
            true
        }.getOrDefault(false)
        Toast.makeText(
            this,
            if (ok) getString(R.string.toast_file_saved_restart, targetName)
            else getString(R.string.toast_file_read_failed),
            Toast.LENGTH_LONG
        ).show()
    }

    private fun startBleMidiFlow() {
        val requiredPerms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT
            )
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

        val missing = requiredPerms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            blePermissionLauncher.launch(missing.toTypedArray())
        } else {
            showBleMidiScanDialog()
        }
    }

    @SuppressLint("MissingPermission")
    private fun showBleMidiScanDialog() {
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)) {
            Toast.makeText(this, getString(R.string.ble_not_supported), Toast.LENGTH_SHORT).show()
            return
        }
        val btMgr = getSystemService(BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = btMgr?.adapter
        val scanner: BluetoothLeScanner? = if (adapter?.isEnabled == true) adapter.bluetoothLeScanner else null
        if (scanner == null) {
            Toast.makeText(this, getString(R.string.ble_not_supported), Toast.LENGTH_SHORT).show()
            return
        }

        val foundDevices = mutableListOf<BluetoothDevice>()
        val labels = mutableListOf<String>()
        val listAdapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, labels)

        var activeDialog: AlertDialog? = null
        val scanCallback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val dev = result.device ?: return
                if (foundDevices.any { it.address == dev.address }) return
                val name = dev.name ?: result.scanRecord?.deviceName ?: dev.address
                foundDevices.add(dev)
                labels.add("$name\n${dev.address}")
                runOnUiThread { listAdapter.notifyDataSetChanged() }
            }
        }

        val stopScan = {
            runCatching { scanner.stopScan(scanCallback) }
        }

        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(UUID.fromString("03B80E5A-EDE8-4B33-A751-6CE34EC4C700")))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        activeDialog = AlertDialog.Builder(this)
            .setTitle(R.string.ble_scan_title)
            .setAdapter(listAdapter) { _, which ->
                stopScan()
                val dev = foundDevices.getOrNull(which) ?: return@setAdapter
                val label = dev.name ?: dev.address
                Toast.makeText(this, getString(R.string.ble_connecting, label), Toast.LENGTH_SHORT).show()
                usbMidi.openBluetoothDevice(dev) { ok ->
                    runOnUiThread {
                        Toast.makeText(
                            this,
                            if (ok) getString(R.string.ble_connected_toast, label)
                            else getString(R.string.ble_connect_failed),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
            .setNegativeButton(R.string.btn_cancel) { _, _ -> stopScan() }
            .setOnDismissListener { stopScan() }
            .create()

        scanner.startScan(listOf(filter), settings, scanCallback)
        uiHandler.postDelayed({
            stopScan()
            if (activeDialog?.isShowing == true && foundDevices.isEmpty()) {
                Toast.makeText(this, getString(R.string.ble_no_devices), Toast.LENGTH_SHORT).show()
            }
        }, 10_000)

        activeDialog.show()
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
            getString(R.string.style_loaded, savedStyleName ?: st.styleName)
        } else {
            getString(R.string.style_unloaded)
        }
        binding.tvTempoSig.text = "${st.tempo} BPM  ${st.beatsPerBar}/${st.noteValue}"
        binding.tvChord.text = st.chordName.ifEmpty { "---" }
        val slotLabel = SLOT_NAMES.getOrElse(st.activeSlot) { "Bar" }
        binding.tvBeat.text = when {
            st.playing -> "$slotLabel ${st.currentBar}/${st.totalBars}  ${st.beatStr}"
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
