// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games

/**
 * Every flagship game is listed here. Only metadata lives in memory; game classes load lazily on open.
 * Plus 8,000 additional playable games (1,000 per category) generated lazily by [com.airgames.games.packs.PackCatalog].
 */
object GameRegistry {
    val games: List<GameInfo> by lazy {
        listOf(
            // GAMES-BEGIN
            // True OpenGL ES 3D Showcase (8 flagship games!)
            com.airgames.games.runner3d.SkyDash3DGame.INFO,
            com.airgames.games.arena3d.NeonArena3DGame.INFO,
            com.airgames.games.ludo3d.Ludo3DGame.INFO,
            com.airgames.games.doubleup3d.DoubleUp3DGame.INFO,
            com.airgames.games.racer3d.TurboDrift3DGame.INFO,
            com.airgames.games.helix3d.HelixTower3DGame.INFO,
            com.airgames.games.stack3d.StackSpire3DGame.INFO,
            com.airgames.games.flight3d.AirCanyon3DGame.INFO,
            com.airgames.games.horde3d.HordeZero3DGame.INFO,
            com.airgames.games.archer3d.VaultArcher3DGame.INFO,
            com.airgames.games.brawl3d.BrawlPods3DGame.INFO,
            com.airgames.games.kart3d.ApexKart3DGame.INFO,
            com.airgames.games.driftedge3d.DriftEdge3DGame.INFO,
            com.airgames.games.hilltorque.HillTorqueGame.INFO,

            // Popular Board Games (20 classic & modern icons!)
            com.airgames.games.chess8.ChessGame.INFO,
            com.airgames.games.monopoly.AirPropertyGame.INFO,
            com.airgames.games.uno.ColorCardsGame.INFO,
            com.airgames.games.carrom.CarromGame.INFO,
            com.airgames.games.ludo.LudoGame.INFO,
            com.airgames.games.snakes.SnakesAndLaddersGame.INFO,
            com.airgames.games.chinese.StarHalmaGame.INFO,
            com.airgames.games.dominoes.DominoesGame.INFO,
            com.airgames.games.yahtzee.DicePokerGame.INFO,
            com.airgames.games.backgammon.BackgammonGame.INFO,
            com.airgames.games.gomoku.GomokuGame.INFO,
            com.airgames.games.sorrychase.SorryChaseGame.INFO,
            com.airgames.games.mystery.AirMysteryGame.INFO,
            com.airgames.games.riskmini.WorldConquestGame.INFO,
            com.airgames.games.chess.MiniChessGame.INFO,
            com.airgames.games.checkers.CheckersGame.INFO,
            com.airgames.games.reversi.ReversiGame.INFO,
            com.airgames.games.mancala.MancalaGame.INFO,
            com.airgames.games.battleship.SeaBattleGame.INFO,
            com.airgames.games.connectfour.ConnectFourGame.INFO,

            // Signature & Viral Reels Games
            com.airgames.games.doubleup.DoubleUpGame.INFO,
            com.airgames.games.runner.SkyDashGame.INFO,
            com.airgames.games.stack.TowerStackGame.INFO,
            com.airgames.games.helix.SpiralBounceGame.INFO,
            com.airgames.games.knifethrow.KnifeHitGame.INFO,
            com.airgames.games.colorjump.ColorSwitchGame.INFO,
            com.airgames.games.fruitninja.NeonSliceGame.INFO,
            com.airgames.games.crossy.HopLaneGame.INFO,
            com.airgames.games.piano.BeatTilesGame.INFO,
            com.airgames.games.slither.OrbitWormGame.INFO,
            com.airgames.games.bounce.GravityFlipGame.INFO,
            com.airgames.games.colorsort.TubeSortGame.INFO,

            // COVID Viral Party Games (AirMesh Browser + Native!)
            com.airgames.games.partyweb.PartyWebGame.IMPOSTOR_INFO,
            com.airgames.games.partyweb.PartyWebGame.SKETCH_INFO,
            com.airgames.games.partyweb.PartyWebGame.TELEPHONE_INFO,
            com.airgames.games.partyweb.PartyWebGame.SPYGRID_INFO,
            com.airgames.games.partyweb.PartyWebGame.BOMBWORD_INFO,
            com.airgames.games.partyweb.PartyWebGame.BLUFF_INFO,
            com.airgames.games.partyweb.PartyWebGame.MAFIA_INFO,

            // Party & Word (Offline Hotspot Multiplayer!)
            com.airgames.games.trivia.QuizClashGame.INFO,
            com.airgames.games.flagquiz.FlagDashGame.INFO,
            com.airgames.games.mathduel.MathBlitzGame.INFO,
            com.airgames.games.wordle.FiveGuessGame.INFO,
            com.airgames.games.wordscramble.WordScrambleGame.INFO,
            com.airgames.games.hangman.HangmanGame.INFO,
            com.airgames.games.reaction.QuickDrawGame.INFO,
            com.airgames.games.highlow.HighLowGame.INFO,
            com.airgames.games.rps.RpsGame.INFO,
            com.airgames.games.memory.MemoryMatchGame.INFO,
            com.airgames.games.tictactoe.TicTacToeGame.INFO,
            com.airgames.games.dots.DotsAndBoxesGame.INFO,

            // Action & Arcade
            com.airgames.games.shooter.MonsterShooterGame.INFO,
            com.airgames.games.galaga.AlienWingGame.INFO,
            com.airgames.games.asteroids.StarBlasterGame.INFO,
            com.airgames.games.pinball.MiniPinballGame.INFO,
            com.airgames.games.pong.AirPongGame.INFO,
            com.airgames.games.dino.SkyDinoGame.INFO,
            com.airgames.games.doodle.CloudJumpGame.INFO,
            com.airgames.games.bricks.BrickBreakerGame.INFO,
            com.airgames.games.flappy.FlappyPlaneGame.INFO,
            com.airgames.games.whack.WhackABotGame.INFO,
            com.airgames.games.aimtrainer.TargetTapGame.INFO,
            com.airgames.games.snake.SnakeGame.INFO,

            // Puzzles & Classics
            com.airgames.games.blockdrop.BlockFitGame.INFO,
            com.airgames.games.bubbleshoot.BubblePopGame.INFO,
            com.airgames.games.g2048.Game2048.INFO,
            com.airgames.games.sudoku.SudokuGame.INFO,
            com.airgames.games.minesweeper.MinesweeperGame.INFO,
            com.airgames.games.mastermind.CodeBreakerGame.INFO,
            com.airgames.games.maze.MazeRunnerGame.INFO,
            com.airgames.games.slide15.Puzzle15Game.INFO,
            com.airgames.games.lightsout.LightsOutGame.INFO,
            com.airgames.games.simonsays.PatternPulseGame.INFO,
            com.airgames.games.nim.MatchsticksGame.INFO,
            com.airgames.games.blackjack.BlackjackGame.INFO,
            // GAMES-END
        )
    }

    fun find(id: String) = games.firstOrNull { it.id == id }
}
