package com.riya.assistant.voice

import android.content.Context
import android.content.Intent
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.Virtualizer
import android.provider.Settings
import android.util.Log

/**
 * 3D / spatial sound for music and videos.
 *
 * Real "Dolby Atmos" is licensed and built into the phone's own sound system, so an app cannot install it. This gives the
 * same kind of result with Android's built-in audio effects, applied to the whole phone output (and to any player that
 * announces its audio session): a virtual surround stage (Virtualizer), deep clean bass (BassBoost), a clarity / cinema
 * equaliser curve and a loudness lift. If the phone blocks global effects, the Sound settings screen (where Dolby Atmos /
 * Spatial audio lives on supported phones) can be opened with [openSystemSoundSettings].
 */
object SoundEnhancer {
    private const val TAG = "VegaSound"
    private const val PREFS = "vega_sound_v1"

    enum class Mode { OFF, CINEMA, MUSIC }

    private class Chain(val session: Int) {
        var virt: Virtualizer? = null
        var bass: BassBoost? = null
        var loud: LoudnessEnhancer? = null
        var eq: Equalizer? = null
        fun release() {
            runCatching { virt?.release() }; runCatching { bass?.release() }
            runCatching { loud?.release() }; runCatching { eq?.release() }
            virt = null; bass = null; loud = null; eq = null
        }
    }

    private val chains = HashMap<Int, Chain>()   // audio session id -> effects (0 = whole phone output)

    fun mode(c: Context): Mode = runCatching {
        Mode.valueOf(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("mode", Mode.CINEMA.name)!!)
    }.getOrDefault(Mode.CINEMA)

    fun setMode(c: Context, m: Mode) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("mode", m.name).apply()
        applyAll(c)
    }

    @Synchronized
    fun applyAll(c: Context) {
        val m = mode(c)
        if (m == Mode.OFF) { chains.values.forEach { it.release() }; chains.clear(); return }
        if (!chains.containsKey(0)) chains[0] = Chain(0)
        chains.values.forEach { configure(it, m) }
    }

    /** Called when a player announces its audio session (OPEN_AUDIO_EFFECT_CONTROL_SESSION). */
    @Synchronized
    fun attachSession(c: Context, session: Int) {
        if (session <= 0 || mode(c) == Mode.OFF) return
        val ch = chains.getOrPut(session) { Chain(session) }
        configure(ch, mode(c))
    }

    @Synchronized
    fun detachSession(session: Int) { if (session > 0) chains.remove(session)?.release() }

    private fun configure(ch: Chain, m: Mode) {
        val virtStrength: Int; val bassStrength: Int; val gainMb: Int; val low: Int; val mid: Int; val high: Int
        when (m) {
            Mode.CINEMA -> { virtStrength = 950; bassStrength = 850; gainMb = 650; low = 7; mid = 0; high = 4 }
            else        -> { virtStrength = 800; bassStrength = 1000; gainMb = 550; low = 8; mid = 1; high = 4 }
        }
        runCatching {
            if (ch.virt == null) ch.virt = Virtualizer(0, ch.session)
            ch.virt?.let { if (it.strengthSupported) it.setStrength(virtStrength.toShort()); it.enabled = true }
        }.onFailure { Log.w(TAG, "virtualizer(${ch.session}) unavailable") }
        runCatching {
            if (ch.bass == null) ch.bass = BassBoost(0, ch.session)
            ch.bass?.let { if (it.strengthSupported) it.setStrength(bassStrength.toShort()); it.enabled = true }
        }.onFailure { Log.w(TAG, "bassboost(${ch.session}) unavailable") }
        runCatching {
            if (ch.loud == null) ch.loud = LoudnessEnhancer(ch.session)
            ch.loud?.let { it.setTargetGain(gainMb); it.enabled = true }
        }.onFailure { Log.w(TAG, "loudness(${ch.session}) unavailable") }
        runCatching {
            if (ch.eq == null) ch.eq = Equalizer(0, ch.session)
            ch.eq?.let { eq ->
                val range = eq.bandLevelRange   // millibel
                val bands = eq.numberOfBands.toInt()
                for (b in 0 until bands) {
                    val centerHz = eq.getCenterFreq(b.toShort()) / 1000
                    val db = when { centerHz < 150 -> low; centerHz < 1000 -> if (centerHz < 500) low - 1 else mid; centerHz < 5000 -> mid + 2; else -> high }
                    eq.setBandLevel(b.toShort(), (db * 100).coerceIn(range[0].toInt(), range[1].toInt()).toShort())
                }
                eq.enabled = true
            }
        }.onFailure { Log.w(TAG, "equalizer(${ch.session}) unavailable") }
    }

    fun openSystemSoundSettings(c: Context) {
        runCatching {
            c.startActivity(Intent(Settings.ACTION_SOUND_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /**
     * Voice control: "3D sound on/off", "spatial audio", "surround", "dolby", "cinema mode", "music mode", "bass boost".
     * Returns the spoken reply, or null if the sentence is not about sound effects.
     */
    fun handleCommand(c: Context, raw: String): String? {
        var t = raw.lowercase().replace(Regex("[.,!?]+"), " ").replace(Regex("\\s+"), " ").trim()
        if (t.split(" ").size > 9) return null
        if (!Regex("\\b(3d|three d|spatial|surround|dolby|atmos|sound effects?|sound enhancer|bass boost|cinema mode|music mode)\\b").containsMatchIn(t)) return null
        val hasOn = Regex("\\b(on|enable|turn|switch|activate|boost|mode)\\b").containsMatchIn(t)
        val hasOff = Regex("\\b(off|disable|stop|normal|remove)\\b").containsMatchIn(t)
        val wantsSettings = Regex("\\b(open|show)\\b").containsMatchIn(t) && t.contains("sound effect")
        if (!hasOn && !hasOff && !wantsSettings) return null   // e.g. "play dolby atmos songs" is not a sound command
        return when {
            wantsSettings && !hasOff -> { openSystemSoundSettings(c); "Opening sound settings." }
            hasOff -> { setMode(c, Mode.OFF); "3D sound off." }
            t.contains("music") -> { setMode(c, Mode.MUSIC); "Music sound on." }
            else -> { setMode(c, Mode.CINEMA); "3D cinema sound on." }
        }
    }
}
