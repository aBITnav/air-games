// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games

import com.airgames.core.AppView
import com.airgames.core.Screen
import com.airgames.net.Session

/**
 * Base class for every game.
 *
 * Contract:
 *  - Draw with Canvas primitives only. Avoid allocating objects inside draw().
 *  - Call invalidate() when something changes. For continuous games (runners, shooters) use [startLoop]/[stopLoop].
 *  - Multiplayer: if session.isHost, run the real logic and session.broadcast(state). Guests send intents
 *    via session.sendToHost(...) and render the state they receive in [onNetMessage].
 */
abstract class Game(app: AppView, val session: Session) : Screen(app) {
    @Volatile protected var destroyed = false
    private var looping = false
    private var lastFrameNs = 0L

    private val frame = object : Runnable {
        override fun run() {
            if (!looping || destroyed) return
            val now = System.nanoTime()
            val dt = if (lastFrameNs == 0L) 0.016f else ((now - lastFrameNs) / 1_000_000_000f).coerceAtMost(0.05f)
            lastFrameNs = now
            update(dt)
            app.invalidate()
            app.postOnAnimation(this)
        }
    }

    init {
        session.onGameMessage = { from, msg -> if (!destroyed) onNetMessage(from, msg) }
        session.onPlayerLeft = { id -> if (!destroyed) onPlayerLeft(id) }
        session.onClosed = { reason -> if (!destroyed) onSessionClosed(reason) }
    }

    /** Message from the network. On the host, [from] is the sender's player id; on guests, it is always 0 (host). */
    open fun onNetMessage(from: Int, msg: String) {}
    open fun onPlayerLeft(id: Int) {}
    open fun onSessionClosed(reason: String) {}

    /** Per-frame update for real-time games (seconds). Only called while the loop is running. */
    open fun update(dt: Float) {}

    fun startLoop() { if (!looping) { looping = true; lastFrameNs = 0L; app.postOnAnimation(frame) } }
    fun stopLoop() { looping = false; app.removeCallbacks(frame) }

    override fun onDestroy() {
        destroyed = true
        stopLoop()
        session.onGameMessage = null
        session.onPlayerLeft = null
        session.onClosed = null
        session.close()
    }
}

/** Lightweight metadata. The game class is only loaded when [create] is invoked. */
class GameInfo(
    val id: String,
    val name: String,
    val tagline: String,
    val color: Int,
    val singlePlayer: Boolean,
    val multiPlayer: Boolean,
    val maxPlayers: Int = 4,
    val category: String = "Classic",
    val create: (AppView, Session) -> Game
)
