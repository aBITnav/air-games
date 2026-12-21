// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://abitnav.github.io/eAbhiSoft/license.html

package com.airgames.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.View
import kotlin.concurrent.thread
import kotlin.math.*
import kotlin.random.Random

/**
 * Real-time procedural synthesizer for Air Games!
 * Zero MP3 bloat — generates lush multi-voice background music & crisp juicy SFX on the fly.
 */
object SoundEngine {
    enum class Mood { NONE, MENU, ACTION, CHILL, TENSE }

    private const val SAMPLE_RATE = 22050
    private const val TWO_PI = (2.0 * PI).toFloat()

    @Volatile var musicEnabled = true
    @Volatile var sfxEnabled = true
    @Volatile var hapticsEnabled = true
    @Volatile private var currentMood = Mood.MENU
    @Volatile private var running = false

    private var track: AudioTrack? = null
    private var appCtx: Context? = null

    // Lock-free SFX ring queue
    private class Voice(
        @Volatile var active: Boolean = false,
        var freq: Float = 440f,
        var freqEnd: Float = 440f,
        var phase: Float = 0f,
        var age: Float = 0f,
        var dur: Float = 0.1f,
        var vol: Float = 0.2f,
        var wave: Int = 0 // 0=sine, 1=square, 2=tri, 3=noise
    )

    private val voices = Array(14) { Voice() }
    private var vPtr = 0

    // Music sequencer state
    private var stepSample = 0
    private var stepIdx = 0
    private var bassPhase = 0f
    private var leadPhase = 0f
    private var padPhaseA = 0f
    private var padPhaseB = 0f
    private var kickAge = 99f
    private var hatAge = 99f

    // Musical scales (frequencies in Hz)
    private val menuChords = arrayOf(
        floatArrayOf(220.0f, 261.6f, 329.6f, 392.0f), // Am7
        floatArrayOf(174.6f, 220.0f, 261.6f, 329.6f), // Fmaj7
        floatArrayOf(196.0f, 246.9f, 293.7f, 392.0f), // G6
        floatArrayOf(164.8f, 196.0f, 246.9f, 329.6f)  // Em7
    )
    private val actionBass = floatArrayOf(110f, 110f, 130.8f, 110f, 87.3f, 87.3f, 98.0f, 130.8f)
    private val actionArp = floatArrayOf(440f, 523.3f, 659.3f, 523.3f, 349.2f, 440f, 523.3f, 659.3f, 392f, 493.9f, 587.3f, 784f, 329.6f, 392f, 493.9f, 659.3f)
    private val chillNotes = floatArrayOf(261.6f, 329.6f, 392.0f, 493.9f, 440.0f, 349.2f, 392.0f, 293.7f)
    private val tenseBass = floatArrayOf(82.4f, 82.4f, 87.3f, 82.4f, 73.4f, 73.4f, 98.0f, 82.4f)

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        val prefs = ctx.getSharedPreferences("airgames_settings", Context.MODE_PRIVATE)
        musicEnabled = prefs.getBoolean("music", true)
        sfxEnabled = prefs.getBoolean("sfx", true)
        hapticsEnabled = prefs.getBoolean("haptics", true)
        if (running) return
        running = true

        thread(name = "ag-audio", isDaemon = true, priority = Thread.MAX_PRIORITY - 1) {
            runLoop()
        }
    }

    fun setMood(mood: Mood) {
        if (currentMood != mood) {
            currentMood = mood
            stepIdx = 0
        }
    }

    fun toggleMusic(): Boolean {
        musicEnabled = !musicEnabled
        appCtx?.getSharedPreferences("airgames_settings", Context.MODE_PRIVATE)?.edit()?.putBoolean("music", musicEnabled)?.apply()
        return musicEnabled
    }

    fun toggleSfx(): Boolean {
        sfxEnabled = !sfxEnabled
        appCtx?.getSharedPreferences("airgames_settings", Context.MODE_PRIVATE)?.edit()?.putBoolean("sfx", sfxEnabled)?.apply()
        return sfxEnabled
    }

    fun pause() {
        try { track?.pause() } catch (_: Exception) {}
    }

    fun resume() {
        try { track?.play() } catch (_: Exception) {}
    }

    fun stop() {
        running = false
        try { track?.stop(); track?.release() } catch (_: Exception) {}
        track = null
    }

    private fun spawn(freq: Float, freqEnd: Float, dur: Float, vol: Float, wave: Int) {
        if (!sfxEnabled) return
        val v = voices[vPtr % voices.size]
        vPtr++
        v.freq = freq
        v.freqEnd = freqEnd
        v.phase = 0f
        v.age = 0f
        v.dur = dur
        v.vol = vol
        v.wave = wave
        v.active = true
    }

    // ---- Crisp Juicy SFX Library ----
    fun tap() = spawn(560f, 380f, 0.055f, 0.16f, 0)
    fun click() = spawn(720f, 520f, 0.04f, 0.14f, 2)
    fun jump() = spawn(240f, 640f, 0.14f, 0.18f, 2)
    fun flip() = spawn(340f, 580f, 0.09f, 0.14f, 0)
    fun boost() = spawn(220f, 1180f, 0.28f, 0.16f, 1)
    fun coin(combo: Int = 0) {
        val boost = 1f + (combo.coerceIn(0, 12)) * 0.06f
        spawn(880f * boost, 1320f * boost, 0.11f, 0.17f, 0)
        spawn(1320f * boost, 1760f * boost, 0.09f, 0.10f, 2)
    }
    fun perfect(combo: Int = 1) {
        val semi = (combo.coerceIn(0, 12)).toDouble()
        val f = (440.0 * 2.0.pow(semi / 12.0)).toFloat()
        spawn(f, f * 1.02f, 0.18f, 0.20f, 0)
        spawn(f * 1.25f, f * 1.26f, 0.16f, 0.14f, 2)
    }
    fun merge(combo: Int = 1) {
        val f = 330f * 2f.pow((combo.coerceIn(1, 12) - 1) / 12f)
        spawn(f, f * 1.5f, 0.16f, 0.18f, 2)
        spawn(f * 1.5f, f * 2f, 0.20f, 0.12f, 0)
    }
    fun hit() = spawn(190f, 68f, 0.14f, 0.24f, 1)
    fun explode() = spawn(140f, 38f, 0.34f, 0.28f, 3)
    fun laser() = spawn(980f, 280f, 0.08f, 0.12f, 1)
    fun card() = spawn(1800f, 400f, 0.045f, 0.10f, 3)
    fun dice() {
        spawn(520f, 340f, 0.045f, 0.14f, 3)
        spawn(420f, 280f, 0.055f, 0.10f, 2)
    }
    fun win() {
        spawn(523.3f, 523.3f, 0.14f, 0.18f, 2)
        spawn(659.3f, 659.3f, 0.20f, 0.16f, 0)
        spawn(784.0f, 1046.5f, 0.32f, 0.18f, 0)
    }
    fun lose() {
        spawn(330f, 165f, 0.35f, 0.20f, 1)
        spawn(247f, 110f, 0.42f, 0.16f, 2)
    }

    // ---- Tactile Haptics ----
    fun haptic(view: View? = null, heavy: Boolean = false) {
        if (!hapticsEnabled) return
        val ctx = appCtx ?: return
        try {
            val vib = if (Build.VERSION.SDK_INT >= 31) {
                (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vib != null && vib.hasVibrator()) {
                val ms = if (heavy) 38L else 14L
                val amp = if (heavy) 210 else 95
                vib.vibrate(VibrationEffect.createOneShot(ms, amp))
            } else {
                view?.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
            }
        } catch (_: Exception) {}
    }

    private fun runLoop() {
        val bufSize = maxOf(1024, AudioTrack.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        ))
        val audio = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(bufSize)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (_: Exception) { return }

        track = audio
        audio.play()

        val chunk = ShortArray(512)
        val dt = 1f / SAMPLE_RATE

        while (running) {
            val mood = currentMood
            val bpm = when (mood) {
                Mood.ACTION -> 128f
                Mood.TENSE -> 142f
                Mood.CHILL -> 84f
                else -> 98f
            }
            val samplesPerStep = ((SAMPLE_RATE * 60f) / (bpm * 2f)).toInt().coerceAtLeast(1000)

            for (i in chunk.indices) {
                var out = 0f

                // Background Music Synth
                if (musicEnabled && mood != Mood.NONE) {
                    if (stepSample >= samplesPerStep) {
                        stepSample = 0
                        stepIdx++
                        if (mood == Mood.ACTION && stepIdx % 2 == 0) kickAge = 0f
                        if (mood == Mood.TENSE && stepIdx % 2 == 0) kickAge = 0f
                        if ((mood == Mood.ACTION || mood == Mood.TENSE) && stepIdx % 2 == 1) hatAge = 0f
                    }
                    stepSample++

                    when (mood) {
                        Mood.MENU -> {
                            val ch = menuChords[(stepIdx / 8) % menuChords.size]
                            padPhaseA = (padPhaseA + ch[0] * dt) % 1f
                            padPhaseB = (padPhaseB + ch[2] * dt) % 1f
                            val arpF = ch[stepIdx % 4] * 2f
                            leadPhase = (leadPhase + arpF * dt) % 1f
                            val env = (1f - stepSample.toFloat() / samplesPerStep).pow(1.6f)
                            out += sin(padPhaseA * TWO_PI) * 0.045f + sin(padPhaseB * TWO_PI) * 0.03f
                            out += sin(leadPhase * TWO_PI) * env * 0.055f
                        }
                        Mood.ACTION -> {
                            val bf = actionBass[(stepIdx / 2) % actionBass.size]
                            val af = actionArp[stepIdx % actionArp.size]
                            bassPhase = (bassPhase + bf * dt) % 1f
                            leadPhase = (leadPhase + af * dt) % 1f
                            val bEnv = (1f - stepSample.toFloat() / samplesPerStep).pow(1.3f)
                            val bassWave = if (bassPhase < 0.5f) 1f else -1f
                            out += bassWave * 0.055f * bEnv
                            out += (abs(leadPhase * 4f - 2f) - 1f) * 0.048f * bEnv
                        }
                        Mood.CHILL -> {
                            val ch = menuChords[(stepIdx / 8) % menuChords.size]
                            padPhaseA = (padPhaseA + ch[0] * dt) % 1f
                            padPhaseB = (padPhaseB + ch[1] * dt) % 1f
                            val nf = chillNotes[stepIdx % chillNotes.size]
                            leadPhase = (leadPhase + nf * dt) % 1f
                            val env = (1f - stepSample.toFloat() / samplesPerStep).pow(2.0f)
                            out += sin(padPhaseA * TWO_PI) * 0.035f + sin(padPhaseB * TWO_PI) * 0.025f
                            out += sin(leadPhase * TWO_PI) * env * 0.05f
                        }
                        Mood.TENSE -> {
                            val bf = tenseBass[stepIdx % tenseBass.size]
                            bassPhase = (bassPhase + bf * dt) % 1f
                            leadPhase = (leadPhase + bf * 4f * dt) % 1f
                            val env = (1f - stepSample.toFloat() / samplesPerStep).pow(1.2f)
                            out += (if (bassPhase < 0.5f) 1f else -1f) * 0.065f * env
                            out += sin(leadPhase * TWO_PI) * 0.04f * env
                        }
                        Mood.NONE -> {}
                    }

                    // Synth Kick Drum
                    if (kickAge < 0.14f) {
                        val kf = 135f * (1f - kickAge * 5.2f).coerceAtLeast(0.28f)
                        val kEnv = (1f - kickAge / 0.14f).pow(2f)
                        out += sin(kickAge * kf * TWO_PI) * kEnv * 0.17f
                        kickAge += dt
                    }
                    // Crisp Hi-Hat
                    if (hatAge < 0.04f) {
                        val hEnv = (1f - hatAge / 0.04f)
                        out += (Random.nextFloat() * 2f - 1f) * hEnv * 0.045f
                        hatAge += dt
                    }
                }

                // SFX Voices
                for (v in voices) {
                    if (!v.active) continue
                    val t = v.age / v.dur
                    if (t >= 1f) { v.active = false; continue }
                    val f = v.freq + (v.freqEnd - v.freq) * t
                    v.phase = (v.phase + f * dt) % 1f
                    val env = (1f - t).pow(1.35f)
                    val s = when (v.wave) {
                        0 -> sin(v.phase * TWO_PI)
                        1 -> if (v.phase < 0.5f) 0.7f else -0.7f
                        2 -> 1f - 4f * abs(v.phase - 0.5f)
                        else -> Random.nextFloat() * 2f - 1f
                    }
                    out += s * v.vol * env
                    v.age += dt
                }

                chunk[i] = (out.coerceIn(-0.92f, 0.92f) * 32767f).toInt().toShort()
            }

            try {
                audio.write(chunk, 0, chunk.size)
            } catch (_: Exception) {
                break
            }
        }
    }
}
