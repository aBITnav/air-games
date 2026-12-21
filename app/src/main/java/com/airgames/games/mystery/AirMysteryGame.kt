// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.mystery

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import com.airgames.core.Button
import com.airgames.core.ButtonSet
import com.airgames.core.Ui
import com.airgames.games.Game
import com.airgames.games.GameInfo
import com.airgames.net.Session
import kotlin.random.Random

class AirMysteryGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "mystery",
            name = "Air Mystery",
            tagline = "Deduce suspect, item & room",
            color = 0xFF5E60CE.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 4,
            category = "Board"
        ) { app, session -> AirMysteryGame(app, session) }

        const val STATE_PLAY = 0
        const val STATE_RESULT = 1
        const val STATE_GAMEOVER = 2
    }

    private val suspects = arrayOf("Captain", "Chef", "Pilot", "VIP")
    private val items = arrayOf("Key", "Compass", "Briefcase", "Ring")
    private val cabins = arrayOf("Cockpit", "Lounge", "Galley", "Suite")

    private var secretSuspect = 0
    private var secretItem = 0
    private var secretCabin = 0

    private val notes = Array(3) { IntArray(4) }

    private var gameState = STATE_PLAY
    private var winner = -1
    private var messageText = "Deduce who committed the crime!"
    private var activeTab = 0

    private var suggestSuspect = 0
    private var suggestItem = 0
    private var suggestCabin = 0

    private val buttons = ButtonSet()
    private val tabBtns = Array(3) { Button("", 0xFF4A4E69.toInt()) {} }
    private val gridBtns = Array(4) { Button("", 0xFF3A3850.toInt()) {} }
    
    private val btnSuggest = Button("Make Suggestion", 0xFF4361EE.toInt()) { openSuggestDialog() }
    private val btnAccuse = Button("Accuse!", 0xFFF72585.toInt()) { openAccuseDialog() }
    private val btnRestart = Button("Restart Flight", 0xFF4CC9F0.toInt()) { resetGame() }

    private var modalType = 0
    private var resultTitle = ""
    private var resultDesc = ""

    init {
        resetGame()
        startLoop()
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        rebuildUI(w, h)
    }

    private fun rebuildUI(w: Int, h: Int) {
        buttons.clear()

        val tabW = (w - Ui.dp(40f)) / 3f
        val tabH = Ui.dp(36f)
        val tabTop = Ui.dp(60f)
        for (i in 0 until 3) {
            val name = if (i == 0) "Suspects" else if (i == 1) "Items" else "Cabins"
            tabBtns[i] = Button(name, if (activeTab == i) 0xFF4361EE.toInt() else 0xFF3A3850.toInt()) {
                activeTab = i
                rebuildUI(w, h)
            }
            tabBtns[i].rect.set(Ui.dp(16f) + i * (tabW + Ui.dp(4f)), tabTop, Ui.dp(16f) + i * (tabW + Ui.dp(4f)) + tabW, tabTop + tabH)
            buttons.add(tabBtns[i])
        }

        val gridTop = tabTop + tabH + Ui.dp(12f)
        val itemH = Ui.dp(48f)
        for (i in 0 until 4) {
            val name = if (activeTab == 0) suspects[i] else if (activeTab == 1) items[i] else cabins[i]
            val state = notes[activeTab][i]
            val col = if (state == 1) 0xFF331E22.toInt() else if (state == 2) 0xFF1E3A2F.toInt() else 0xFF2B2D42.toInt()
            val badge = if (state == 1) "✗" else if (state == 2) "✓" else "?"
            gridBtns[i] = Button("$name [$badge]", col) {
                notes[activeTab][i] = (notes[activeTab][i] + 1) % 3
                rebuildUI(w, h)
            }
            gridBtns[i].rect.set(Ui.dp(16f), gridTop + i * (itemH + Ui.dp(8f)), w - Ui.dp(16f), gridTop + i * (itemH + Ui.dp(8f)) + itemH)
            buttons.add(gridBtns[i])
        }

        val btnY = gridTop + 4 * (itemH + Ui.dp(8f)) + Ui.dp(12f)
        val halfW = (w - Ui.dp(36f)) / 2f

        btnSuggest.rect.set(Ui.dp(16f), btnY, Ui.dp(16f) + halfW, btnY + Ui.dp(48f))
        btnAccuse.rect.set(Ui.dp(20f) + halfW, btnY, w - Ui.dp(16f), btnY + Ui.dp(48f))

        buttons.add(btnSuggest)
        buttons.add(btnAccuse)

        if (gameState == STATE_GAMEOVER) {
            btnRestart.rect.set(Ui.dp(16f), btnY + Ui.dp(56f), w - Ui.dp(16f), btnY + Ui.dp(104f))
            buttons.add(btnRestart)
        }
    }

    private fun resetGame() {
        secretSuspect = Random.nextInt(4)
        secretItem = Random.nextInt(4)
        secretCabin = Random.nextInt(4)

        for (r in 0 until 3) {
            for (c in 0 until 4) {
                notes[r][c] = 0
            }
        }
        gameState = STATE_PLAY
        winner = -1
        messageText = "Flight in progress. Deduce the mystery!"
        modalType = 0
        rebuildUI(width, height)
    }

    private fun openSuggestDialog() {
        if (gameState == STATE_GAMEOVER) return
        modalType = 1
    }

    private fun openAccuseDialog() {
        if (gameState == STATE_GAMEOVER) return
        modalType = 2
    }

    private fun submitSuggestion(s: Int, i: Int, c: Int) {
        modalType = 0
        if (session.isOnline && session.isHost.not()) {
            session.sendToHost("a|ask|$s|$i|$c")
            messageText = "Suggestion sent to cockpit..."
            return
        }
        evaluateSuggestion(-1, s, i, c)
    }

    private fun submitAccusation(s: Int, i: Int, c: Int) {
        modalType = 0
        if (session.isOnline && session.isHost.not()) {
            session.sendToHost("a|accuse|$s|$i|$c")
            return
        }
        evaluateAccusation(-1, s, i, c)
    }

    private fun evaluateSuggestion(playerId: Int, s: Int, i: Int, c: Int) {
        val matchSuspect = (s == secretSuspect)
        val matchItem = (i == secretItem)
        val matchCabin = (c == secretCabin)

        if (matchSuspect && matchItem && matchCabin) {
            resultTitle = "Correct Suggestion!"
            resultDesc = "All 3 elements match the flight manifest!"
        } else {
            val matching = ArrayList<String>()
            if (s == secretSuspect) matching.add("Suspect: ${suspects[s]}")
            if (i == secretItem) matching.add("Item: ${items[i]}")
            if (c == secretCabin) matching.add("Cabin: ${cabins[c]}")

            if (matching.isNotEmpty()) {
                val revealed = matching[Random.nextInt(matching.size)]
                resultTitle = "Clue Disproven!"
                resultDesc = "A rival officer refutes part of your claim: $revealed"
            } else {
                resultTitle = "No Objections"
                resultDesc = "Nobody could disprove your suggestion!"
            }
        }
        modalType = 3
        messageText = resultTitle
        invalidate()
    }

    private fun evaluateAccusation(playerId: Int, s: Int, i: Int, c: Int) {
        val correct = (s == secretSuspect && i == secretItem && c == secretCabin)
        if (correct) {
            gameState = STATE_GAMEOVER
            winner = if (playerId == -1) session.localId else playerId
            resultTitle = "Case Solved!"
            resultDesc = "Accusation correct! The mystery of the jumbo jet is solved."
        } else {
            gameState = STATE_GAMEOVER
            winner = 99
            resultTitle = "False Accusation!"
            resultDesc = "Incorrect! The correct answer was ${suspects[secretSuspect]}, ${items[secretItem]}, ${cabins[secretCabin]}."
        }
        modalType = 3
        messageText = resultTitle
        rebuildUI(width, height)
    }

    override fun update(dt: Float) {}

    override fun onNetMessage(from: Int, msg: String) {
        val parts = msg.split("|")
        if (parts.size >= 2 && parts[0] == "a") {
            val action = parts[1]
            if (session.isHost) {
                if (action == "ask" && parts.size >= 5) {
                    val s = parts[2].toInt()
                    val i = parts[3].toInt()
                    val c = parts[4].toInt()
                    evaluateSuggestion(from, s, i, c)
                    session.broadcast("g|result|$s|$i|$c")
                } else if (action == "accuse" && parts.size >= 5) {
                    val s = parts[2].toInt()
                    val i = parts[3].toInt()
                    val c = parts[4].toInt()
                    evaluateAccusation(from, s, i, c)
                } else if (action == "restart") {
                    resetGame()
                    session.broadcast("g|restart")
                }
            } else {
                if (action == "result" && parts.size >= 5) {
                    val s = parts[2].toInt()
                    val i = parts[3].toInt()
                    val c = parts[4].toInt()
                    evaluateSuggestion(from, s, i, c)
                } else if (action == "restart") {
                    resetGame()
                }
            }
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_DOWN) {
            if (e.x < Ui.dp(54f) && e.y < Ui.dp(54f)) {
                return app.back()
            }

            if (modalType > 0) {
                val w = width.toFloat()
                val h = height.toFloat()
                val dialogW = w - Ui.dp(48f)
                val dialogH = Ui.dp(360f)
                val left = (w - dialogW) / 2f
                val top = (h - dialogH) / 2f

                if (modalType == 3) {
                    modalType = 0
                    invalidate()
                    return true
                }

                if (modalType == 1 || modalType == 2) {
                    val btnH = Ui.dp(36f)
                    val startY = top + Ui.dp(60f)
                    
                    for (i in 0 until 4) {
                        val bx = left + Ui.dp(16f) + i * ((dialogW - Ui.dp(40f)) / 4f)
                        val bw = (dialogW - Ui.dp(40f)) / 4f - Ui.dp(4f)
                        val r = RectF(bx, startY, bx + bw, startY + btnH)
                        if (r.contains(e.x, e.y)) {
                            suggestSuspect = i
                            invalidate()
                            return true
                        }
                    }

                    val startY2 = startY + btnH + Ui.dp(44f)
                    for (i in 0 until 4) {
                        val bx = left + Ui.dp(16f) + i * ((dialogW - Ui.dp(40f)) / 4f)
                        val bw = (dialogW - Ui.dp(40f)) / 4f - Ui.dp(4f)
                        val r = RectF(bx, startY2, bx + bw, startY2 + btnH)
                        if (r.contains(e.x, e.y)) {
                            suggestItem = i
                            invalidate()
                            return true
                        }
                    }

                    val startY3 = startY2 + btnH + Ui.dp(44f)
                    for (i in 0 until 4) {
                        val bx = left + Ui.dp(16f) + i * ((dialogW - Ui.dp(40f)) / 4f)
                        val bw = (dialogW - Ui.dp(40f)) / 4f - Ui.dp(4f)
                        val r = RectF(bx, startY3, bx + bw, startY3 + btnH)
                        if (r.contains(e.x, e.y)) {
                            suggestCabin = i
                            invalidate()
                            return true
                        }
                    }

                    val subBtnY = top + dialogH - Ui.dp(54f)
                    val subBtn = RectF(left + Ui.dp(16f), subBtnY, left + dialogW - Ui.dp(16f), subBtnY + Ui.dp(40f))
                    if (subBtn.contains(e.x, e.y)) {
                        if (modalType == 1) submitSuggestion(suggestSuspect, suggestItem, suggestCabin)
                        else submitAccusation(suggestSuspect, suggestItem, suggestCabin)
                        return true
                    }

                    val cancelRect = RectF(left, top, left + dialogW, top + dialogH)
                    if (!cancelRect.contains(e.x, e.y)) {
                        modalType = 0
                        invalidate()
                        return true
                    }
                }
                return true
            }
        }
        return buttons.onTouch(e, app)
    }

    override fun draw(c: Canvas) {
        c.drawColor(0xFF1E1E2E.toInt())

        Ui.textCenter(c, "Air Mystery", width / 2f, Ui.dp(28f), Ui.dp(20f), 0xFFE0E0E0.toInt(), true)
        Ui.textCenter(c, messageText, width / 2f, Ui.dp(48f), Ui.dp(12f), 0xFFA0A0B0.toInt(), false)

        Ui.roundRect(c, RectF(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f)), Ui.dp(8f), 0xFF3A3850.toInt())
        Ui.textCenter(c, "‹", Ui.dp(33f), Ui.dp(32f), Ui.dp(24f), 0xFFFFFFFF.toInt(), true)

        buttons.draw(c)

        for (i in 0 until 4) {
            val btn = gridBtns[i]
            val state = notes[activeTab][i]
            val badge = if (state == 1) "✗ Crossed Out" else if (state == 2) "✓ Confirmed" else "? Unknown"
            val col = if (state == 1) 0xFFFF6B6B.toInt() else if (state == 2) 0xFF4BB543.toInt() else 0xFF8D99AE.toInt()
            Ui.textLeft(c, badge, btn.rect.right - Ui.dp(110f), btn.rect.centerY(), Ui.dp(13f), col, true)
        }

        if (modalType == 1 || modalType == 2) {
            drawPickerModal(c, if (modalType == 1) "Make a Suggestion" else "Final Accusation")
        } else if (modalType == 3) {
            drawResultModal(c)
        }
    }

    private fun drawPickerModal(c: Canvas, title: String) {
        val w = width.toFloat()
        val h = height.toFloat()
        val dialogW = w - Ui.dp(48f)
        val dialogH = Ui.dp(360f)
        val left = (w - dialogW) / 2f
        val top = (h - dialogH) / 2f

        Ui.roundRect(c, RectF(left, top, left + dialogW, top + dialogH), Ui.dp(16f), 0xFF2A283E.toInt())
        Ui.textCenter(c, title, w / 2f, top + Ui.dp(28f), Ui.dp(18f), 0xFFFFFFFF.toInt(), true)

        val btnH = Ui.dp(36f)
        val startY = top + Ui.dp(60f)

        Ui.textLeft(c, "Suspect:", left + Ui.dp(16f), startY - Ui.dp(8f), Ui.dp(12f), 0xFFA0A0B0.toInt(), false)
        for (i in 0 until 4) {
            val bx = left + Ui.dp(16f) + i * ((dialogW - Ui.dp(40f)) / 4f)
            val bw = (dialogW - Ui.dp(40f)) / 4f - Ui.dp(4f)
            val r = RectF(bx, startY, bx + bw, startY + btnH)
            val sel = (suggestSuspect == i)
            Ui.roundRect(c, r, Ui.dp(6f), if (sel) 0xFF4361EE.toInt() else 0xFF3A3850.toInt())
            Ui.textCenter(c, suspects[i], r.centerX(), r.centerY(), Ui.dp(11f), 0xFFFFFFFF.toInt(), sel)
        }

        val startY2 = startY + btnH + Ui.dp(44f)
        Ui.textLeft(c, "Item:", left + Ui.dp(16f), startY2 - Ui.dp(8f), Ui.dp(12f), 0xFFA0A0B0.toInt(), false)
        for (i in 0 until 4) {
            val bx = left + Ui.dp(16f) + i * ((dialogW - Ui.dp(40f)) / 4f)
            val bw = (dialogW - Ui.dp(40f)) / 4f - Ui.dp(4f)
            val r = RectF(bx, startY2, bx + bw, startY2 + btnH)
            val sel = (suggestItem == i)
            Ui.roundRect(c, r, Ui.dp(6f), if (sel) 0xFF4361EE.toInt() else 0xFF3A3850.toInt())
            Ui.textCenter(c, items[i], r.centerX(), r.centerY(), Ui.dp(11f), 0xFFFFFFFF.toInt(), sel)
        }

        val startY3 = startY2 + btnH + Ui.dp(44f)
        Ui.textLeft(c, "Cabin:", left + Ui.dp(16f), startY3 - Ui.dp(8f), Ui.dp(12f), 0xFFA0A0B0.toInt(), false)
        for (i in 0 until 4) {
            val bx = left + Ui.dp(16f) + i * ((dialogW - Ui.dp(40f)) / 4f)
            val bw = (dialogW - Ui.dp(40f)) / 4f - Ui.dp(4f)
            val r = RectF(bx, startY3, bx + bw, startY3 + btnH)
            val sel = (suggestCabin == i)
            Ui.roundRect(c, r, Ui.dp(6f), if (sel) 0xFF4361EE.toInt() else 0xFF3A3850.toInt())
            Ui.textCenter(c, cabins[i], r.centerX(), r.centerY(), Ui.dp(11f), 0xFFFFFFFF.toInt(), sel)
        }

        val subBtnY = top + dialogH - Ui.dp(54f)
        val subBtn = RectF(left + Ui.dp(16f), subBtnY, left + dialogW - Ui.dp(16f), subBtnY + Ui.dp(40f))
        Ui.roundRect(c, subBtn, Ui.dp(8f), 0xFF4BB543.toInt())
        Ui.textCenter(c, if (modalType == 1) "Submit Suggestion" else "Confirm Accusation", subBtn.centerX(), subBtn.centerY(), Ui.dp(14f), 0xFFFFFFFF.toInt(), true)
    }

    private fun drawResultModal(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val dialogW = w - Ui.dp(64f)
        val dialogH = Ui.dp(200f)
        val left = (w - dialogW) / 2f
        val top = (h - dialogH) / 2f

        Ui.roundRect(c, RectF(left, top, left + dialogW, top + dialogH), Ui.dp(16f), 0xFF2A283E.toInt())
        Ui.textCenter(c, resultTitle, w / 2f, top + Ui.dp(36f), Ui.dp(18f), 0xFF4CC9F0.toInt(), true)
        
        Ui.textWrapped(c, resultDesc, left + Ui.dp(24f), top + Ui.dp(70f), dialogW - Ui.dp(48f), Ui.dp(14f), 0xFFE0E0E0.toInt())

        Ui.textCenter(c, "Tap anywhere to continue", w / 2f, top + dialogH - Ui.dp(28f), Ui.dp(12f), 0xFFA0A0B0.toInt(), false)
    }
}
