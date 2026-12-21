// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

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
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.math.*
import kotlin.random.Random

/**
 * Real-time procedural synthesizer v2 for Air Games!
 * Zero MP3 bloat — 24-voice polyphonic ADSR synth, low-pass filtering, detuned leads,
 * dynamic intensity layering, and synthesized PCM percussion & foley hits.
 */
object SoundEngine {
    enum class Mood { NONE, MENU, ACTION, CHILL, TENSE }

    private const val SAMPLE_RATE = 22050
    private const val TWO_PI = (2.0 * PI).toFloat()
    private const val VOICE_COUNT = 24

    // Wave types: 0=sine, 1=square, 2=tri, 3=noise, 4=saw, 5=hpNoise(hihat/snap)
    private const val WAVE_SINE = 0
    private const val WAVE_SQUARE = 1
    private const val WAVE_TRI = 2
    private const val WAVE_NOISE = 3
    private const val WAVE_SAW = 4
    private const val WAVE_HP_NOISE = 5

    @Volatile var musicEnabled = true
    @Volatile var sfxEnabled = true
    @Volatile var hapticsEnabled = true
    @Volatile var intensity = 0.45f; private set
    @Volatile private var currentMood = Mood.MENU
    @Volatile private var running = false

    private var track: AudioTrack? = null
    private var appCtx: Context? = null

    // Lock-free 24-voice polyphonic ADSR + low-pass + detuned dual-oscillator pool
    private class Voice(
        @Volatile var active: Boolean = false,
        var freq: Float = 440f,
        var freqEnd: Float = 440f,
        var phase: Float = 0f,
        var phase2: Float = 0f,
        var age: Float = 0f,
        var dur: Float = 0.1f,
        var vol: Float = 0.2f,
        var wave: Int = WAVE_SINE,
        var attack: Float = 0.004f,
        var decay: Float = 0.03f,
        var sustain: Float = 0.55f,
        var release: Float = 0.04f,
        var lpAlpha: Float = 0.65f,
        var lpState: Float = 0f,
        var prevNoise: Float = 0f,
        var detune: Float = 0f
    )

    private val voices = Array(VOICE_COUNT) { Voice() }
    private val vPtr = AtomicInteger(0)

    // Music sequencer state
    private var stepSample = 0
    private var stepIdx = 0
    private var bassPhase = 0f
    private var subPhase = 0f
    private var leadPhase = 0f
    private var leadPhase2 = 0f
    private var padPhaseA = 0f
    private var padPhaseB = 0f
    private var kickAge = 99f
    private var snareAge = 99f
    private var hatAge = 99f
    private var musicLp = 0f
    private var hatPrevNoise = 0f
    private var snareLp = 0f

    // Musical scales (frequencies in Hz)
    private val menuChords = arrayOf(
        floatArrayOf(220.0f, 261.6f, 329.6f, 392.0f), // Am7
        floatArrayOf(174.6f, 220.0f, 261.6f, 329.6f), // Fmaj7
        floatArrayOf(196.0f, 246.9f, 293.7f, 392.0f), // G6
        floatArrayOf(164.8f, 196.0f, 246.9f, 329.6f)  // Em7
    )
    private val actionBass = floatArrayOf(110f, 110f, 130.8f, 110f, 87.3f, 87.3f, 98.0f, 130.8f)
    private val actionArp = floatArrayOf(
        440f, 523.3f, 659.3f, 523.3f, 349.2f, 440f, 523.3f, 659.3f,
        392f, 493.9f, 587.3f, 784f, 329.6f, 392f, 493.9f, 659.3f
    )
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

    fun setIntensity(v: Float) {
        intensity = v.coerceIn(0f, 1f)
    }

    fun toggleMusic(): Boolean {
        musicEnabled = !musicEnabled
        appCtx?.getSharedPreferences("airgames_settings", Context.MODE_PRIVATE)
            ?.edit()?.putBoolean("music", musicEnabled)?.apply()
        return musicEnabled
    }

    fun toggleSfx(): Boolean {
        sfxEnabled = !sfxEnabled
        appCtx?.getSharedPreferences("airgames_settings", Context.MODE_PRIVATE)
            ?.edit()?.putBoolean("sfx", sfxEnabled)?.apply()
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

    private fun spawn(
        freq: Float,
        freqEnd: Float,
        dur: Float,
        vol: Float,
        wave: Int,
        attack: Float = 0.004f,
        decay: Float = 0.03f,
        sustain: Float = 0.55f,
        release: Float = 0.04f,
        lpAlpha: Float = 0.72f,
        detune: Float = 0f
    ) {
        if (!sfxEnabled) return
        val idx = vPtr.getAndIncrement() and 0x7FFFFFFF
        val v = voices[idx % voices.size]
        v.active = false
        v.freq = freq
        v.freqEnd = freqEnd
        v.phase = 0f
        v.phase2 = 0.17f
        v.age = 0f
        v.dur = dur.coerceAtLeast(0.015f)
        v.vol = vol
        v.wave = wave
        v.attack = attack.coerceAtLeast(0.001f)
        v.decay = decay.coerceAtLeast(0.001f)
        v.sustain = sustain.coerceIn(0f, 1f)
        v.release = release.coerceAtLeast(0.004f)
        v.lpAlpha = lpAlpha.coerceIn(0.05f, 1f)
        v.lpState = 0f
        v.prevNoise = 0f
        v.detune = detune
        v.active = true
    }

    // ---- Crisp Juicy SFX & Foley Library ----
    fun tap() = spawn(560f, 380f, 0.055f, 0.16f, WAVE_SINE, 0.002f, 0.02f, 0.4f, 0.025f, 0.85f)
    fun click() = spawn(720f, 520f, 0.042f, 0.14f, WAVE_TRI, 0.002f, 0.015f, 0.35f, 0.02f, 0.85f)
    fun jump() = spawn(240f, 640f, 0.15f, 0.18f, WAVE_TRI, 0.004f, 0.04f, 0.6f, 0.05f, 0.78f, detune = 0.006f)
    fun flip() = spawn(340f, 580f, 0.09f, 0.14f, WAVE_SINE, 0.003f, 0.025f, 0.5f, 0.03f, 0.85f)
    fun boost() {
        spawn(210f, 1180f, 0.28f, 0.16f, WAVE_SAW, 0.01f, 0.06f, 0.7f, 0.08f, 0.55f, detune = 0.012f)
        spawn(105f, 440f, 0.24f, 0.12f, WAVE_TRI, 0.01f, 0.05f, 0.6f, 0.07f, 0.65f)
    }

    fun coin(combo: Int = 0) {
        val b = 1f + (combo.coerceIn(0, 12)) * 0.06f
        spawn(880f * b, 1320f * b, 0.12f, 0.16f, WAVE_SINE, 0.002f, 0.03f, 0.65f, 0.05f, 0.90f, detune = 0.004f)
        spawn(1320f * b, 1760f * b, 0.10f, 0.10f, WAVE_TRI, 0.003f, 0.025f, 0.5f, 0.04f, 0.85f)
    }

    fun perfect(combo: Int = 1) {
        val semi = (combo.coerceIn(0, 12)).toDouble()
        val f = (440.0 * 2.0.pow(semi / 12.0)).toFloat()
        spawn(f, f * 1.02f, 0.20f, 0.19f, WAVE_SINE, 0.004f, 0.04f, 0.65f, 0.08f, 0.85f, detune = 0.005f)
        spawn(f * 1.25f, f * 1.26f, 0.18f, 0.13f, WAVE_TRI, 0.004f, 0.04f, 0.55f, 0.07f, 0.80f)
    }

    fun merge(combo: Int = 1) {
        val f = 330f * 2f.pow((combo.coerceIn(1, 12) - 1) / 12f)
        spawn(f, f * 1.5f, 0.17f, 0.18f, WAVE_TRI, 0.004f, 0.04f, 0.65f, 0.06f, 0.78f, detune = 0.007f)
        spawn(f * 1.5f, f * 2f, 0.21f, 0.12f, WAVE_SINE, 0.006f, 0.05f, 0.6f, 0.08f, 0.88f)
    }

    fun hit() {
        spawn(180f, 56f, 0.14f, 0.24f, WAVE_SAW, 0.002f, 0.04f, 0.45f, 0.05f, 0.35f)
        spawn(420f, 120f, 0.08f, 0.15f, WAVE_NOISE, 0.001f, 0.02f, 0.3f, 0.03f, 0.42f)
    }

    fun explode() {
        spawn(140f, 34f, 0.36f, 0.28f, WAVE_NOISE, 0.002f, 0.10f, 0.45f, 0.16f, 0.24f)
        spawn(110f, 32f, 0.28f, 0.22f, WAVE_SAW, 0.002f, 0.08f, 0.35f, 0.12f, 0.28f)
    }

    fun laser() = spawn(980f, 260f, 0.085f, 0.12f, WAVE_SAW, 0.002f, 0.02f, 0.4f, 0.03f, 0.62f, detune = 0.009f)

    fun card() = cardSnap()
    fun dice() = diceClack()

    fun win() {
        spawn(523.3f, 523.3f, 0.16f, 0.17f, WAVE_TRI, 0.005f, 0.04f, 0.7f, 0.06f, 0.85f, detune = 0.005f)
        spawn(659.3f, 659.3f, 0.22f, 0.16f, WAVE_SINE, 0.01f, 0.05f, 0.7f, 0.08f, 0.88f, detune = 0.005f)
        spawn(784.0f, 1046.5f, 0.34f, 0.18f, WAVE_SINE, 0.012f, 0.06f, 0.7f, 0.12f, 0.90f, detune = 0.006f)
    }

    fun lose() {
        spawn(330f, 165f, 0.36f, 0.19f, WAVE_SAW, 0.008f, 0.08f, 0.55f, 0.14f, 0.35f, detune = 0.008f)
        spawn(247f, 110f, 0.44f, 0.15f, WAVE_TRI, 0.01f, 0.10f, 0.5f, 0.16f, 0.45f)
    }

    // ---- Synthesized PCM Percussion & Foley Bank (v2) ----
    fun kickHit() {
        spawn(155f, 42f, 0.14f, 0.26f, WAVE_SINE, 0.001f, 0.04f, 0.35f, 0.05f, 0.55f)
        spawn(420f, 95f, 0.025f, 0.10f, WAVE_TRI, 0.001f, 0.008f, 0.2f, 0.01f, 0.70f)
    }

    fun snareHit() {
        spawn(185f, 120f, 0.09f, 0.16f, WAVE_TRI, 0.001f, 0.03f, 0.3f, 0.04f, 0.65f)
        spawn(900f, 500f, 0.11f, 0.15f, WAVE_HP_NOISE, 0.001f, 0.03f, 0.35f, 0.05f, 0.72f)
    }

    fun hiHat() {
        spawn(2400f, 1800f, 0.045f, 0.09f, WAVE_HP_NOISE, 0.001f, 0.015f, 0.2f, 0.02f, 0.88f)
    }

    fun clink() {
        spawn(1180f, 1175f, 0.14f, 0.12f, WAVE_SINE, 0.001f, 0.03f, 0.35f, 0.07f, 0.92f)
        spawn(1760f, 1752f, 0.11f, 0.09f, WAVE_SINE, 0.001f, 0.02f, 0.25f, 0.06f, 0.95f)
        spawn(2640f, 2630f, 0.08f, 0.06f, WAVE_TRI, 0.001f, 0.015f, 0.2f, 0.04f, 0.95f)
    }

    fun diceClack() {
        spawn(520f, 310f, 0.042f, 0.15f, WAVE_TRI, 0.001f, 0.012f, 0.3f, 0.018f, 0.58f)
        spawn(780f, 420f, 0.038f, 0.11f, WAVE_NOISE, 0.001f, 0.01f, 0.25f, 0.016f, 0.52f)
    }

    fun cardSnap() {
        spawn(2100f, 620f, 0.042f, 0.11f, WAVE_HP_NOISE, 0.001f, 0.012f, 0.25f, 0.018f, 0.82f)
        spawn(260f, 140f, 0.032f, 0.09f, WAVE_TRI, 0.001f, 0.01f, 0.2f, 0.014f, 0.65f)
    }

    fun enginePulse(rev: Float = 0.5f) {
        val r = rev.coerceIn(0f, 1f)
        val f = 68f + r * 74f
        spawn(f, f * 1.12f, 0.11f, 0.11f, WAVE_SAW, 0.015f, 0.03f, 0.6f, 0.04f, 0.24f, detune = 0.014f)
    }

    fun cheer() {
        val notes = floatArrayOf(523.3f, 659.3f, 784.0f, 987.8f, 1174.7f)
        for (i in notes.indices) {
            spawn(notes[i], notes[i] * 1.01f, 0.42f, 0.07f, WAVE_TRI, 0.04f, 0.08f, 0.65f, 0.16f, 0.82f, detune = 0.009f)
        }
        spawn(1400f, 1100f, 0.36f, 0.06f, WAVE_NOISE, 0.05f, 0.08f, 0.55f, 0.14f, 0.45f)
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

    private fun adsrEnvelope(age: Float, dur: Float, a: Float, d: Float, s: Float, r: Float): Float {
        if (age >= dur) return 0f
        val relStart = (dur - r).coerceAtLeast(a + d * 0.25f)
        return when {
            age < a -> age / a
            age < a + d -> 1f - (1f - s) * ((age - a) / d)
            age < relStart -> s
            else -> s * (1f - ((age - relStart) / (dur - relStart).coerceAtLeast(0.001f))).coerceIn(0f, 1f)
        }
    }

    private fun oscSample(wave: Int, phase: Float, prevNoise: Float): Float {
        return when (wave) {
            WAVE_SINE -> sin(phase * TWO_PI)
            WAVE_SQUARE -> if (phase < 0.5f) 0.72f else -0.72f
            WAVE_TRI -> 1f - 4f * abs(phase - 0.5f)
            WAVE_SAW -> phase * 2f - 1f
            WAVE_HP_NOISE -> {
                val n = Random.nextFloat() * 2f - 1f
                (n - prevNoise) * 0.65f
            }
            else -> Random.nextFloat() * 2f - 1f
        }
    }

    private fun runLoop() {
        val bufSize = maxOf(
            1024,
            AudioTrack.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
        )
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
        } catch (_: Exception) {
            return
        }

        track = audio
        audio.play()

        val chunk = ShortArray(512)
        val dt = 1f / SAMPLE_RATE

        while (running) {
            val mood = currentMood
            val inten = intensity
            val bpm = when (mood) {
                Mood.ACTION -> 128f + inten * 10f
                Mood.TENSE -> 142f + inten * 8f
                Mood.CHILL -> 84f
                else -> 98f
            }
            val samplesPerStep = ((SAMPLE_RATE * 60f) / (bpm * 2f)).toInt().coerceAtLeast(1000)

            for (i in chunk.indices) {
                var musicOut = 0f

                // Background Music Synth with dynamic intensity layering
                if (musicEnabled && mood != Mood.NONE) {
                    if (stepSample >= samplesPerStep) {
                        stepSample = 0
                        stepIdx++
                        if ((mood == Mood.ACTION || mood == Mood.TENSE) && stepIdx % 2 == 0) {
                            kickAge = 0f
                        }
                        if ((mood == Mood.ACTION || mood == Mood.TENSE) && inten >= 0.55f && stepIdx % 4 == 2) {
                            snareAge = 0f
                        }
                        if ((mood == Mood.ACTION || mood == Mood.TENSE) && (stepIdx % 2 == 1 || inten >= 0.80f)) {
                            hatAge = 0f
                        }
                    }
                    stepSample++

                    when (mood) {
                        Mood.MENU -> {
                            val ch = menuChords[(stepIdx / 8) % menuChords.size]
                            padPhaseA = (padPhaseA + ch[0] * dt) % 1f
                            padPhaseB = (padPhaseB + ch[2] * dt) % 1f
                            val arpF = ch[stepIdx % 4] * 2f
                            leadPhase = (leadPhase + arpF * dt) % 1f
                            leadPhase2 = (leadPhase2 + arpF * 1.004f * dt) % 1f
                            val env = (1f - stepSample.toFloat() / samplesPerStep).pow(1.6f)
                            musicOut += sin(padPhaseA * TWO_PI) * 0.045f + sin(padPhaseB * TWO_PI) * 0.03f
                            musicOut += (sin(leadPhase * TWO_PI) + sin(leadPhase2 * TWO_PI)) * 0.5f * env * 0.055f
                        }
                        Mood.ACTION -> {
                            val bf = actionBass[(stepIdx / 2) % actionBass.size]
                            val af = actionArp[stepIdx % actionArp.size]
                            bassPhase = (bassPhase + bf * dt) % 1f
                            subPhase = (subPhase + bf * 0.5f * dt) % 1f
                            leadPhase = (leadPhase + af * dt) % 1f
                            leadPhase2 = (leadPhase2 + af * 1.005f * dt) % 1f
                            val bEnv = (1f - stepSample.toFloat() / samplesPerStep).pow(1.3f)
                            val bassWave = if (bassPhase < 0.5f) 1f else -1f
                            musicOut += bassWave * 0.052f * bEnv
                            if (inten >= 0.45f) {
                                musicOut += sin(subPhase * TWO_PI) * 0.045f * inten * bEnv
                            }
                            val triA = abs(leadPhase * 4f - 2f) - 1f
                            val triB = abs(leadPhase2 * 4f - 2f) - 1f
                            musicOut += (triA + triB) * 0.5f * (0.042f + inten * 0.025f) * bEnv
                        }
                        Mood.CHILL -> {
                            val ch = menuChords[(stepIdx / 8) % menuChords.size]
                            padPhaseA = (padPhaseA + ch[0] * dt) % 1f
                            padPhaseB = (padPhaseB + ch[1] * dt) % 1f
                            val nf = chillNotes[stepIdx % chillNotes.size]
                            leadPhase = (leadPhase + nf * dt) % 1f
                            leadPhase2 = (leadPhase2 + nf * 1.003f * dt) % 1f
                            val env = (1f - stepSample.toFloat() / samplesPerStep).pow(2.0f)
                            musicOut += sin(padPhaseA * TWO_PI) * 0.035f + sin(padPhaseB * TWO_PI) * 0.025f
                            musicOut += (sin(leadPhase * TWO_PI) + sin(leadPhase2 * TWO_PI)) * 0.5f * env * 0.05f
                        }
                        Mood.TENSE -> {
                            val bf = tenseBass[stepIdx % tenseBass.size]
                            bassPhase = (bassPhase + bf * dt) % 1f
                            subPhase = (subPhase + bf * 0.5f * dt) % 1f
                            leadPhase = (leadPhase + bf * 4f * dt) % 1f
                            leadPhase2 = (leadPhase2 + bf * 4.02f * dt) % 1f
                            val env = (1f - stepSample.toFloat() / samplesPerStep).pow(1.2f)
                            musicOut += (if (bassPhase < 0.5f) 1f else -1f) * 0.06f * env
                            musicOut += sin(subPhase * TWO_PI) * 0.045f * inten * env
                            musicOut += (sin(leadPhase * TWO_PI) + sin(leadPhase2 * TWO_PI)) * 0.5f * 0.04f * env
                        }
                        Mood.NONE -> {}
                    }

                    // Warm 1-pole low-pass filter on synth music bed (brightens with intensity)
                    val lpCut = (0.35f + inten * 0.45f).coerceIn(0.25f, 0.85f)
                    musicLp += lpCut * (musicOut - musicLp)
                    musicOut = musicLp

                    // Synth Kick Drum
                    if (kickAge < 0.14f) {
                        val kf = 142f * (1f - kickAge * 5.2f).coerceAtLeast(0.28f)
                        val kEnv = (1f - kickAge / 0.14f).pow(2f)
                        musicOut += sin(kickAge * kf * TWO_PI) * kEnv * (0.15f + inten * 0.05f)
                        kickAge += dt
                    }
                    // Snare Drum (driven by intensity)
                    if (snareAge < 0.10f) {
                        val sEnv = (1f - snareAge / 0.10f).pow(1.8f)
                        val n = Random.nextFloat() * 2f - 1f
                        snareLp += 0.48f * (n - snareLp)
                        val body = sin(snareAge * 185f * TWO_PI) * 0.45f
                        musicOut += (snareLp * 0.75f + body) * sEnv * (0.06f + inten * 0.07f)
                        snareAge += dt
                    }
                    // Crisp High-Passed Hi-Hat
                    if (hatAge < 0.04f) {
                        val hEnv = (1f - hatAge / 0.04f)
                        val n = Random.nextFloat() * 2f - 1f
                        val hp = n - hatPrevNoise
                        hatPrevNoise = n
                        musicOut += hp * hEnv * (0.025f + inten * 0.025f)
                        hatAge += dt
                    }
                }

                var sfxOut = 0f
                // 24-Voice Polyphonic ADSR + Low-Pass SFX Voices
                for (v in voices) {
                    if (!v.active) continue
                    if (v.age >= v.dur) {
                        v.active = false
                        continue
                    }
                    val t = (v.age / v.dur).coerceIn(0f, 1f)
                    val f = v.freq + (v.freqEnd - v.freq) * t
                    v.phase = (v.phase + f * dt) % 1f

                    val raw1 = oscSample(v.wave, v.phase, v.prevNoise)
                    if (v.wave == WAVE_HP_NOISE) v.prevNoise = raw1
                    val raw = if (v.detune != 0f) {
                        v.phase2 = (v.phase2 + f * (1f + v.detune) * dt) % 1f
                        (raw1 + oscSample(v.wave, v.phase2, v.prevNoise)) * 0.5f
                    } else {
                        raw1
                    }

                    v.lpState += v.lpAlpha * (raw - v.lpState)
                    val env = adsrEnvelope(v.age, v.dur, v.attack, v.decay, v.sustain, v.release)
                    sfxOut += v.lpState * v.vol * env
                    v.age += dt
                }

                val out = musicOut + sfxOut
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
