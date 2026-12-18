package com.nazomusic.sra

object SraEngine {
    init {
        System.loadLibrary("sra_android")
    }

    // SraCommand enum values matching sracore.h
    const val CMD_START = 0
    const val CMD_STOP = 1
    const val CMD_SYNC_START = 2
    const val CMD_INTRO_ENDING_A = 3
    const val CMD_INTRO_ENDING_B = 4
    const val CMD_INTRO_ENDING_C = 5
    const val CMD_INTRO_ENDING_D = 6
    const val CMD_BREAK = 7
    const val CMD_FILL_A = 8
    const val CMD_FILL_B = 9
    const val CMD_FILL_C = 10
    const val CMD_FILL_D = 11
    const val CMD_MAIN_A = 12
    const val CMD_MAIN_B = 13
    const val CMD_MAIN_C = 14
    const val CMD_MAIN_D = 15
    const val CMD_FADEOUT = 16
    const val CMD_TEMPO_UP = 17
    const val CMD_TEMPO_DOWN = 18
    const val CMD_TOGGLE_MBASS = 20
    const val CMD_TOGGLE_ACC = 21
    const val CMD_TOGGLE_ACCBASS = 22
    const val CMD_TOGGLE_DRUM = 23
    const val CMD_RESET = 26
    const val CMD_TOGGLE_ON_BASS = 37

    data class Status(
        val styleLoaded: Boolean,
        val playing: Boolean,
        val syncStart: Boolean,
        val fadeout: Boolean,
        val tempo: Int,
        val beatsPerBar: Int,
        val noteValue: Int,
        val currentBeat: Int,
        val currentBar: Int,
        val totalBars: Int,
        val activeSlot: Int,
        val partDrum: Boolean,
        val partAccBass: Boolean,
        val partAcc: Boolean,
        val partMbass: Boolean,
        val lastError: Int,
        val fillPending: Boolean,
        val iePending: Boolean,
        val styleName: String,
        val chordName: String,
        val beatStr: String
    )

    private val intBuf = IntArray(18)

    var onUpdateListener: (() -> Unit)? = null
    var onMidiOutputListener: ((Int) -> Unit)? = null

    fun onEngineUpdate() {
        onUpdateListener?.invoke()
    }

    fun onMidiOutput(packed: Int) {
        onMidiOutputListener?.invoke(packed)
    }

    external fun nativeInit(workDir: String, channel: Int, offset: Int): Boolean
    external fun nativeDestroy()
    external fun nativeLoadSoundFont(path: String): Boolean
    external fun nativeLoadStyleMemory(data: ByteArray): Boolean
    external fun nativeCommand(cmd: Int): Boolean
    external fun nativeSetTempo(bpm: Int): Boolean
    external fun nativeMidiIn(status: Int, data1: Int, data2: Int)
    external fun nativeMidiCtrlIn(status: Int, data1: Int, data2: Int)
    external fun nativeSetEffects(reverbLevel: Int, reverbRoom: Int, chorusLevel: Int)
    external fun nativeSetSplitPoint(note: Int)
    external fun nativeSetMidiOutEnabled(enabled: Boolean)
    external fun nativeGetStatus(outInts: IntArray): String

    fun getStatus(): Status {
        val raw = nativeGetStatus(intBuf)
        val parts = raw.split("|", limit = 3)
        return Status(
            styleLoaded = intBuf[0] != 0,
            playing = intBuf[1] != 0,
            syncStart = intBuf[2] != 0,
            fadeout = intBuf[3] != 0,
            tempo = intBuf[4],
            beatsPerBar = intBuf[5],
            noteValue = intBuf[6],
            currentBeat = intBuf[7],
            currentBar = intBuf[8],
            totalBars = intBuf[9],
            activeSlot = intBuf[10],
            partDrum = intBuf[11] != 0,
            partAccBass = intBuf[12] != 0,
            partAcc = intBuf[13] != 0,
            partMbass = intBuf[14] != 0,
            lastError = intBuf[15],
            fillPending = intBuf[16] != 0,
            iePending = intBuf[17] != 0,
            styleName = parts.getOrElse(0) { "" },
            chordName = parts.getOrElse(1) { "" },
            beatStr = parts.getOrElse(2) { "" }
        )
    }
}
