// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.chinese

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
import kotlin.math.abs
import kotlin.math.min
import kotlin.random.Random

class StarHalmaGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "chinese",
            name = "Star Halma",
            tagline = "Hop pegs across the star",
            color = 0xFF00B4D8.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 2,
            category = "Board"
        ) { app, session -> StarHalmaGame(app, session) }
    }

    private class Node(val id: Int, val x: Float, val y: Float, val q: Int, val r: Int, val s: Int)
    
    private val nodes = ArrayList<Node>()
    private val nodeMap = HashMap<Long, Int>()
    private val board = IntArray(121)
    
    private var turn = 0
    private var winner = -1
    private var selectedNode = -1
    private val legalMoves = ArrayList<Move>()
    private class Move(val from: Int, val to: Int, val isJump: Boolean)
    
    private var redWins = 0
    private var cyanWins = 0
    
    private val buttons = ButtonSet()
    private val boardRect = RectF()
    private var boardScale = 1f
    private var boardOffsetX = 0f
    private var boardOffsetY = 0f

    private val bgPaint = Paint().apply { color = Ui.BG; style = Paint.Style.FILL }
    private val panelPaint = Paint().apply { color = Ui.CARD; style = Paint.Style.FILL }
    private val panelStroke = Paint().apply { color = Ui.CARD2; strokeWidth = Ui.dp(2f); style = Paint.Style.STROKE }
    
    private val nodeEmptyPaint = Paint().apply { color = 0xFF1E293B.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val nodeStroke = Paint().apply { color = 0xFF334155.toInt(); strokeWidth = Ui.dp(1.5f); style = Paint.Style.STROKE; isAntiAlias = true }
    
    private val redPiecePaint = Paint().apply { color = 0xFFEF4444.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val redInnerPaint = Paint().apply { color = 0xFFB91C1C.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    
    private val cyanPiecePaint = Paint().apply { color = 0xFF06B6D4.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val cyanInnerPaint = Paint().apply { color = 0xFF0E7490.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    
    private val selectedPaint = Paint().apply { color = 0xFFFFD700.toInt(); strokeWidth = Ui.dp(3f); style = Paint.Style.STROKE; isAntiAlias = true }
    private val targetPaint = Paint().apply { color = 0xAA10B981.toInt(); style = Paint.Style.FILL; isAntiAlias = true }

    init {
        initBoardGeometryFull()
        resetGame()
        setupUI()
        startLoop()
    }

    private fun packCube(q: Int, r: Int): Long {
        return (q.toLong() shl 32) or (r.toLong() and 0xFFFFFFFFL)
    }

    private val sqrt3 = 1.7320508f

    private fun addNodeUnique(q: Int, r: Int, s: Int) {
        val key = packCube(q, r)
        if (!nodeMap.containsKey(key)) {
            val x = sqrt3 * (q + r / 2f)
            val y = 1.5f * r
            val id = nodes.size
            nodes.add(Node(id, x, y, q, r, s))
            nodeMap[key] = id
        }
    }

    private fun initBoardGeometryFull() {
        nodes.clear()
        nodeMap.clear()
        
        for (q in -4..4) {
            for (r in maxOf(-4, -q-4)..minOf(4, -q+4)) {
                addNodeUnique(q, r, -q-r)
            }
        }
        
        for (q in 5..8) {
            for (r in -4..(4 - q)) addNodeUnique(q, r, -q - r)
        }
        for (q in -8..-5) {
            for (r in (-4 - q)..4) addNodeUnique(q, r, -q - r)
        }
        for (r in 5..8) {
            for (q in -4..(4 - r)) addNodeUnique(q, r, -q - r)
        }
        for (r in -8..-5) {
            for (q in (-4 - r)..4) addNodeUnique(q, r, -q - r)
        }
        for (s in 5..8) {
            for (q in -4..(4 - s)) {
                val r = -s - q
                addNodeUnique(q, r, s)
            }
        }
        for (s in -8..-5) {
            for (q in (-4 - s)..4) {
                val r = -s - q
                addNodeUnique(q, r, s)
            }
        }
    }

    private fun resetGame() {
        initBoardGeometryFull()
        for (i in board.indices) board[i] = 0
        
        for (node in nodes) {
            if (node.id < board.size) {
                if (node.r >= 5) {
                    board[node.id] = 1
                } else if (node.r <= -5) {
                    board[node.id] = 2
                }
            }
        }
        
        turn = 0
        winner = -1
        selectedNode = -1
        updateLegalMoves()
    }

    private fun setupUI() {
        buttons.clear()
        buttons.add(Button("‹", 0xFF333344.toInt(), null) {
            app.back()
        }.apply {
            rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f))
        })
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val availableW = w.toFloat() - Ui.dp(24f)
        val availableH = h.toFloat() - Ui.dp(150f)
        
        var minX = 0f; var maxX = 0f; var minY = 0f; var maxY = 0f
        for (n in nodes) {
            if (n.x < minX) minX = n.x
            if (n.x > maxX) maxX = n.x
            if (n.y < minY) minY = n.y
            if (n.y > maxY) maxY = n.y
        }
        val boardW = maxX - minX + 2f
        val boardH = maxY - minY + 2f
        
        boardScale = min(availableW / boardW, availableH / boardH) * 0.9f
        boardOffsetX = w / 2f - (minX + maxX) / 2f * boardScale
        boardOffsetY = Ui.dp(130f) + availableH / 2f - (minY + maxY) / 2f * boardScale
        
        boardRect.set(Ui.dp(12f), Ui.dp(120f), w.toFloat() - Ui.dp(12f), h.toFloat() - Ui.dp(12f))
    }

    private fun updateLegalMoves() {
        legalMoves.clear()
        val pColor = if (turn == 0) 1 else 2
        
        for (n in nodes) {
            if (board[n.id] != pColor) continue
            val neighbors = intArrayOf(
                1, -1, 0,
                1, 0, -1,
                0, 1, -1,
                -1, 1, 0,
                -1, 0, 1,
                0, -1, 1
            )
            for (i in 0 until 6) {
                val dq = neighbors[i * 3]
                val dr = neighbors[i * 3 + 1]
                val ds = neighbors[i * 3 + 2]
                val targetQ = n.q + dq
                val targetR = n.r + dr
                val targetS = n.s + ds
                val targetId = nodeMap[packCube(targetQ, targetR)]
                if (targetId != null && board[targetId] == 0) {
                    legalMoves.add(Move(n.id, targetId, false))
                }
            }
            
            val visitedJumps = HashSet<Int>()
            val queue = ArrayList<Int>()
            queue.add(n.id)
            visitedJumps.add(n.id)
            
            while (queue.isNotEmpty()) {
                val currId = queue.removeAt(0)
                val currNode = nodes[currId]
                
                for (i in 0 until 6) {
                    val dq = neighbors[i * 3]
                    val dr = neighbors[i * 3 + 1]
                    val ds = neighbors[i * 3 + 2]
                    
                    val midQ = currNode.q + dq
                    val midR = currNode.r + dr
                    val midS = currNode.s + ds
                    val midId = nodeMap[packCube(midQ, midR)]
                    
                    val landQ = currNode.q + dq * 2
                    val landR = currNode.r + dr * 2
                    val landS = currNode.s + ds * 2
                    val landId = nodeMap[packCube(landQ, landR)]
                    
                    if (midId != null && landId != null) {
                        if (board[midId] != 0 && board[landId] == 0 && !visitedJumps.contains(landId)) {
                            visitedJumps.add(landId)
                            queue.add(landId)
                            legalMoves.add(Move(n.id, landId, true))
                        }
                    }
                }
            }
        }
    }

    override fun update(dt: Float) {
        if (!session.isOnline && winner == -1 && turn == 1) {
            makeBotMove()
        }
    }

    private fun makeBotMove() {
        if (legalMoves.isEmpty()) return
        var bestMove = legalMoves[0]
        var maxProgress = -999f
        
        for (m in legalMoves) {
            val fromN = nodes[m.from]
            val toN = nodes[m.to]
            val progress = toN.r - fromN.r + (if (m.isJump) 5f else 0f)
            if (progress > maxProgress) {
                maxProgress = progress
                bestMove = m
            }
        }
        
        applyMoveAndContinue(bestMove.from, bestMove.to)
    }

    private fun applyMoveAndContinue(from: Int, to: Int) {
        var valid = false
        for (m in legalMoves) {
            if (m.from == from && m.to == to) {
                valid = true
                break
            }
        }
        if (!valid) return
        
        val p = board[from]
        board[from] = 0
        board[to] = p
        
        selectedNode = -1
        turn = 1 - turn
        updateLegalMoves()
        checkGameOver()
        
        if (session.isOnline && session.isHost) {
            broadcastState()
        }
        invalidate()
    }

    private fun checkGameOver() {
        var redInTop = 0
        var cyanInBottom = 0
        
        for (n in nodes) {
            val p = board[n.id]
            if (p == 1 && n.r <= -5) redInTop++
            if (p == 2 && n.r >= 5) cyanInBottom++
        }
        
        if (redInTop == 10) {
            winner = 0
            redWins++
            stopLoop()
        } else if (cyanInBottom == 10) {
            winner = 1
            cyanWins++
            stopLoop()
        }
    }

    private fun broadcastState() {
        if (!session.isOnline || !session.isHost) return
        val bStr = StringBuilder()
        for (n in nodes) {
            bStr.append(board[n.id])
        }
        session.broadcast("s|$bStr|$turn|$winner|$redWins|$cyanWins")
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true
        if (e.action != MotionEvent.ACTION_DOWN) return true
        
        if (winner != -1) {
            if (session.isOnline) {
                if (session.isHost) {
                    resetGame()
                    broadcastState()
                    startLoop()
                    invalidate()
                } else {
                    session.sendToHost("a|restart")
                }
            } else {
                resetGame()
                startLoop()
                invalidate()
            }
            return true
        }
        
        if (session.isOnline) {
            val mySeat = if (session.isHost) 0 else 1
            if (turn != mySeat) return true
        } else {
            if (turn == 1) return true
        }
        
        val x = e.x
        val y = e.y
        
        var tappedId = -1
        val radiusSq = Ui.dp(18f) * Ui.dp(18f)
        for (n in nodes) {
            val cx = boardOffsetX + n.x * boardScale
            val cy = boardOffsetY + n.y * boardScale
            val dx = x - cx
            val dy = y - cy
            if (dx * dx + dy * dy <= radiusSq) {
                tappedId = n.id
                break
            }
        }
        
        if (tappedId != -1) {
            handleNodeClick(tappedId)
        }
        return true
    }

    private fun handleNodeClick(id: Int) {
        val p = board[id]
        val pColor = if (turn == 0) 1 else 2
        
        if (p == pColor) {
            selectedNode = id
            invalidate()
        } else if (selectedNode != -1 && p == 0) {
            var isLegal = false
            for (m in legalMoves) {
                if (m.from == selectedNode && m.to == id) {
                    isLegal = true
                    break
                }
            }
            if (isLegal) {
                if (session.isOnline && !session.isHost) {
                    session.sendToHost("a|move|$selectedNode|$id")
                } else {
                    applyMoveAndContinue(selectedNode, id)
                }
            }
        }
    }

    override fun onNetMessage(from: Int, msg: String) {
        val parts = msg.split("|")
        if (parts.isEmpty()) return
        val type = parts[0]
        
        if (type == "a" && parts.size >= 4) {
            val action = parts[1]
            if (action == "move" && session.isHost) {
                val f = parts[2].toIntOrNull() ?: return
                val t = parts[3].toIntOrNull() ?: return
                if (turn == 1) {
                    var legal = false
                    for (m in legalMoves) {
                        if (m.from == f && m.to == t) {
                            legal = true
                            break
                        }
                    }
                    if (legal) {
                        applyMoveAndContinue(f, t)
                    }
                }
            } else if (action == "restart" && session.isHost) {
                resetGame()
                broadcastState()
                startLoop()
                invalidate()
            }
        } else if (type == "s" && parts.size >= 6 && !session.isHost) {
            val bStr = parts[1]
            for (i in nodes.indices) {
                board[i] = bStr[i].toString().toIntOrNull() ?: 0
            }
            turn = parts[2].toIntOrNull() ?: 0
            winner = parts[3].toIntOrNull() ?: -1
            redWins = parts[4].toIntOrNull() ?: 0
            cyanWins = parts[5].toIntOrNull() ?: 0
            updateLegalMoves()
            if (winner != -1) stopLoop() else startLoop()
            invalidate()
        }
    }

    override fun draw(c: Canvas) {
        c.drawPaint(bgPaint)
        
        val headerRect = RectF(Ui.dp(12f), Ui.dp(70f), width.toFloat() - Ui.dp(12f), Ui.dp(125f))
        c.drawRoundRect(headerRect, Ui.dp(12f), Ui.dp(12f), panelPaint)
        c.drawRoundRect(headerRect, Ui.dp(12f), Ui.dp(12f), panelStroke)
        
        val scoreStr = "Red: $redWins  |  Cyan: $cyanWins"
        Ui.textCenter(c, scoreStr, width / 2f, Ui.dp(90f), Ui.dp(14f), Ui.TEXT, true)
        
        val turnStr = when (winner) {
            0 -> "Red Wins! Tap to Play Again"
            1 -> "Cyan Wins! Tap to Play Again"
            else -> if (turn == 0) "Turn: Red (Bottom)" else "Turn: Cyan (Top)"
        }
        Ui.textCenter(c, turnStr, width / 2f, Ui.dp(112f), Ui.dp(13f), if (winner != -1) 0xFFFFD740.toInt() else Ui.MUTED, false)
        
        c.drawRoundRect(boardRect, Ui.dp(16f), Ui.dp(16f), panelPaint)
        c.drawRoundRect(boardRect, Ui.dp(16f), Ui.dp(16f), panelStroke)
        
        val nodeRadius = Ui.dp(11f)
        
        for (n in nodes) {
            val cx = boardOffsetX + n.x * boardScale
            val cy = boardOffsetY + n.y * boardScale
            
            var isTarget = false
            if (selectedNode != -1) {
                for (m in legalMoves) {
                    if (m.from == selectedNode && m.to == n.id) {
                        isTarget = true
                        break
                    }
                }
            }
            
            if (isTarget) {
                c.drawCircle(cx, cy, nodeRadius * 1.3f, targetPaint)
            }
            
            val p = board[n.id]
            if (p == 0) {
                c.drawCircle(cx, cy, nodeRadius, nodeEmptyPaint)
                c.drawCircle(cx, cy, nodeRadius, nodeStroke)
            } else {
                val outerP = if (p == 1) redPiecePaint else cyanPiecePaint
                val innerP = if (p == 1) redInnerPaint else cyanInnerPaint
                c.drawCircle(cx, cy, nodeRadius, outerP)
                c.drawCircle(cx, cy, nodeRadius * 0.7f, innerP)
                
                if (n.id == selectedNode) {
                    c.drawCircle(cx, cy, nodeRadius * 1.25f, selectedPaint)
                }
            }
        }
        
        buttons.draw(c)
    }
}
