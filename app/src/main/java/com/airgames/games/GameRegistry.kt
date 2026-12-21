package com.airgames.games

/**
 * Every game is listed here. Only metadata lives in memory; game classes load lazily on open.
 * To add a game: create games/<id>/<Name>Game.kt with a companion `INFO`, then add it below.
 */
object GameRegistry {
    val games: List<GameInfo> by lazy {
        listOf(
            // GAMES-BEGIN
            com.airgames.games.ludo.LudoGame.INFO,
            com.airgames.games.snakes.SnakesAndLaddersGame.INFO,
            com.airgames.games.doubleup.DoubleUpGame.INFO,
            com.airgames.games.runner.SkyDashGame.INFO,
            com.airgames.games.shooter.MonsterShooterGame.INFO,
            com.airgames.games.tictactoe.TicTacToeGame.INFO,
            com.airgames.games.connectfour.ConnectFourGame.INFO,
            com.airgames.games.memory.MemoryMatchGame.INFO,
            com.airgames.games.g2048.Game2048.INFO,
            com.airgames.games.bricks.BrickBreakerGame.INFO,
            com.airgames.games.flappy.FlappyPlaneGame.INFO,
            com.airgames.games.snake.SnakeGame.INFO,
            // GAMES-END
        )
    }

    fun find(id: String) = games.firstOrNull { it.id == id }
}
