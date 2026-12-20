package com.razcorp.posetest.games

import com.razcorp.posetest.Game
import com.razcorp.posetest.GamePack

/**
 * The games module. Everything in this package can be updated WITHOUT reinstalling the app.
 * Bump MODULE_VERSION whenever anything in this package changes, then push - the build publishes it.
 */
class Catalog : GamePack {
    companion object { const val MODULE_VERSION = 12 }
    override val version: Int get() = MODULE_VERSION
    override fun create(): List<Game> = listOf(
        BubbleGame(), FruitGame(), DodgeGame(), FitnessGame(true), WorkoutGame(), BalloonGame(),
        MemoryGame(), MoleGame(), CatchGame(), QuizGame(), PoseGame(), MusicGame(),
        SuperKeeperGame(), BodyPongGame(), RedLightGame(), TugOfWarGame(), MathRushGame(), ConstellationGame(), BeatPunchGame())
}
