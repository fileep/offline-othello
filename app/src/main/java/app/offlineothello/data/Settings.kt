package app.offlineothello.data

import android.content.SharedPreferences
import app.offlineothello.game.Difficulties
import app.offlineothello.game.GameClock

/** In the order the Play as choice shows them, with Random between the two colors. */
enum class PlayAs(val label: String) {
    BLACK("Black"),
    RANDOM("Random"),
    WHITE("White"),
}

/** The settings slider's five stops, slowest first. [INSTANT] skips the animation entirely. */
enum class AnimationSpeed(val label: String, val flipMs: Int, val staggerMs: Int) {
    VERY_SLOW("Very slow", 660, 110),
    SLOW("Slow", 420, 72),
    NORMAL("Normal", 260, 45),
    FAST("Fast", 145, 24),
    INSTANT("Instant", 0, 0);

    val animates: Boolean get() = this != INSTANT
}

/** The colors of everything around the board. Dark is the default. */
enum class Appearance(val label: String) {
    DARK("Dark"),
    LIGHT("Light"),
}

/** In the order the theme picker shows them. Settings store a theme by name, so the order can change freely. */
enum class BoardTheme(val label: String) {
    DEEP_TIDE("Deep Tide"),
    CLASSIC_GREEN("Classic green"),
    WALNUT("Walnut"),
    DUSK("Dusk"),
    STARFIELD("Starfield"),
    NEON("Neon"),
    SKETCH("Sketch"),
    PIXEL("Pixel"),
    FRUIT("Fruit"),
}

data class Settings(
    val difficultyStop: Int = Difficulties.DEFAULT_STOP,
    /** Random by default, so a new player gets to move first half the time. */
    val playAs: PlayAs = PlayAs.RANDOM,
    val animationSpeed: AnimationSpeed = AnimationSpeed.NORMAL,
    val showLegalMoves: Boolean = true,
    val showLastMove: Boolean = true,
    val showCoordinates: Boolean = true,
    val haptics: Boolean = true,
    val boardTheme: BoardTheme = BoardTheme.DEEP_TIDE,
    val appearance: Appearance = Appearance.DARK,
    /** Decorates the discs on holidays, keeping black and white clear. */
    val holidayDiscs: Boolean = true,
    /** The Fruit board theme, hidden until unlocked by tapping the title seven times or beating level 15. Never locks again. */
    val fruitUnlocked: Boolean = false,
    /** The Neon board theme, hidden until the first win against the engine. Never locks again. */
    val neonUnlocked: Boolean = false,
    val learningMode: Boolean = false,
    /** New games against the engine start with no hints, scores, learning mode or undo. */
    val hardcore: Boolean = false,
    /** New game starts a game for two people on one phone instead of one against the engine. */
    val twoPlayer: Boolean = false,
    val showMoveScores: Boolean = false,
    val showDiagnostics: Boolean = false,
    val showEvalBar: Boolean = false,
    val sound: Boolean = true,
    val tutorialSeen: Boolean = false,
    /** New games against the engine and two-player games get a clock, and running out of time loses. */
    val timedGame: Boolean = false,
    /** Each player's time in a timed game in seconds, kept while timed games are off so turning them on again picks it up. */
    val timedSeconds: Int = GameClock.DEFAULT_SECONDS,
    // What a game review shows, set from its own menu and kept apart from the game's settings.
    val reviewMoveScores: Boolean = false,
    val reviewBestMove: Boolean = true,
    val reviewLegalMoves: Boolean = false,
    val reviewChart: Boolean = true,
)

/** Whether [theme] can be picked: Neon and Fruit wait to be unlocked, and the theme in use always can. */
fun Settings.canPick(theme: BoardTheme): Boolean = boardTheme == theme || when (theme) {
    BoardTheme.NEON -> neonUnlocked
    BoardTheme.FRUIT -> fruitUnlocked
    else -> true
}

class SettingsStore(private val prefs: SharedPreferences) {

    fun load(): Settings {
        val defaults = Settings()
        // Before the speed slider had an Instant stop, a separate switch turned the animation off.
        val animationOff = !prefs.getBoolean(KEY_FLIP, true)
        return Settings(
            difficultyStop = prefs.getInt(KEY_DIFFICULTY, defaults.difficultyStop)
                .coerceIn(Difficulties.MIN_STOP, Difficulties.MAX_STOP),
            playAs = enumOr(prefs.getString(KEY_PLAY_AS, null), defaults.playAs),
            animationSpeed = if (animationOff) {
                AnimationSpeed.INSTANT
            } else {
                enumOr(prefs.getString(KEY_SPEED, null), defaults.animationSpeed)
            },
            showLegalMoves = prefs.getBoolean(KEY_LEGAL, defaults.showLegalMoves),
            showLastMove = prefs.getBoolean(KEY_LAST, defaults.showLastMove),
            showCoordinates = prefs.getBoolean(KEY_COORDINATES, defaults.showCoordinates),
            haptics = prefs.getBoolean(KEY_HAPTICS, defaults.haptics),
            boardTheme = enumOr(prefs.getString(KEY_THEME, null), defaults.boardTheme),
            appearance = enumOr(prefs.getString(KEY_APPEARANCE, null), defaults.appearance),
            holidayDiscs = prefs.getBoolean(KEY_HOLIDAY_DISCS, defaults.holidayDiscs),
            fruitUnlocked = prefs.getBoolean(KEY_FRUIT_UNLOCKED, defaults.fruitUnlocked),
            neonUnlocked = prefs.getBoolean(KEY_NEON_UNLOCKED, defaults.neonUnlocked),
            learningMode = prefs.getBoolean(KEY_LEARNING, defaults.learningMode),
            hardcore = prefs.getBoolean(KEY_HARDCORE, defaults.hardcore),
            twoPlayer = prefs.getBoolean(KEY_TWO_PLAYER, defaults.twoPlayer),
            showMoveScores = prefs.getBoolean(KEY_MOVE_SCORES, defaults.showMoveScores),
            showDiagnostics = prefs.getBoolean(KEY_DIAGNOSTICS, defaults.showDiagnostics),
            showEvalBar = prefs.getBoolean(KEY_EVAL_BAR, defaults.showEvalBar),
            sound = prefs.getBoolean(KEY_SOUND, defaults.sound),
            tutorialSeen = prefs.getBoolean(KEY_TUTORIAL_SEEN, defaults.tutorialSeen),
            timedGame = prefs.getBoolean(KEY_TIMED, defaults.timedGame),
            timedSeconds = timedSecondsFrom(prefs, defaults.timedSeconds).coerceIn(GameClock.MIN_SECONDS, GameClock.MAX_SECONDS),
            reviewMoveScores = prefs.getBoolean(KEY_REVIEW_SCORES, defaults.reviewMoveScores),
            reviewBestMove = prefs.getBoolean(KEY_REVIEW_BEST, defaults.reviewBestMove),
            reviewLegalMoves = prefs.getBoolean(KEY_REVIEW_LEGAL, defaults.reviewLegalMoves),
            reviewChart = prefs.getBoolean(KEY_REVIEW_CHART, defaults.reviewChart),
        )
    }

    fun save(settings: Settings) {
        prefs.edit()
            .putInt(KEY_DIFFICULTY, settings.difficultyStop)
            .remove(KEY_DIFFICULTY_OF_100)
            .putString(KEY_PLAY_AS, settings.playAs.name)
            .remove(KEY_FLIP)
            .putString(KEY_SPEED, settings.animationSpeed.name)
            .putBoolean(KEY_LEGAL, settings.showLegalMoves)
            .putBoolean(KEY_LAST, settings.showLastMove)
            .putBoolean(KEY_COORDINATES, settings.showCoordinates)
            .putBoolean(KEY_HAPTICS, settings.haptics)
            .putString(KEY_THEME, settings.boardTheme.name)
            .putString(KEY_APPEARANCE, settings.appearance.name)
            .putBoolean(KEY_HOLIDAY_DISCS, settings.holidayDiscs)
            .putBoolean(KEY_FRUIT_UNLOCKED, settings.fruitUnlocked)
            .putBoolean(KEY_NEON_UNLOCKED, settings.neonUnlocked)
            .remove(KEY_BATTERY)
            .remove(KEY_MAX_THINK)
            .remove(KEY_THINK_ON_YOUR_TURN)
            .putBoolean(KEY_LEARNING, settings.learningMode)
            .putBoolean(KEY_HARDCORE, settings.hardcore)
            .putBoolean(KEY_TWO_PLAYER, settings.twoPlayer)
            .putBoolean(KEY_MOVE_SCORES, settings.showMoveScores)
            .putBoolean(KEY_DIAGNOSTICS, settings.showDiagnostics)
            .remove(KEY_POSITION_STATS)
            .putBoolean(KEY_EVAL_BAR, settings.showEvalBar)
            .putBoolean(KEY_SOUND, settings.sound)
            .putBoolean(KEY_TUTORIAL_SEEN, settings.tutorialSeen)
            .putBoolean(KEY_TIMED, settings.timedGame)
            .putInt(KEY_TIMED_SECONDS, settings.timedSeconds)
            .remove(KEY_TIMED_MINUTES)
            .putBoolean(KEY_REVIEW_SCORES, settings.reviewMoveScores)
            .putBoolean(KEY_REVIEW_BEST, settings.reviewBestMove)
            .putBoolean(KEY_REVIEW_LEGAL, settings.reviewLegalMoves)
            .putBoolean(KEY_REVIEW_CHART, settings.reviewChart)
            .apply()
    }

    /** The time in seconds, or as whole minutes from before a player could be given part of a minute. */
    private fun timedSecondsFrom(prefs: SharedPreferences, default: Int): Int = when {
        prefs.contains(KEY_TIMED_SECONDS) -> prefs.getInt(KEY_TIMED_SECONDS, default)
        prefs.contains(KEY_TIMED_MINUTES) -> prefs.getInt(KEY_TIMED_MINUTES, 0) * GameClock.SECONDS_PER_MINUTE
        else -> default
    }

    private inline fun <reified T : Enum<T>> enumOr(name: String?, default: T): T =
        enumValues<T>().firstOrNull { it.name == name } ?: default

    private companion object {
        const val KEY_DIFFICULTY = "settings_level"
        const val KEY_LEARNING = "settings_learning_mode"
        const val KEY_HARDCORE = "settings_hardcore"
        const val KEY_TWO_PLAYER = "settings_two_player"
        const val KEY_MOVE_SCORES = "settings_move_scores"
        const val KEY_DIAGNOSTICS = "settings_diagnostics"
        const val KEY_EVAL_BAR = "settings_eval_bar"
        const val KEY_SOUND = "settings_sound"
        const val KEY_TUTORIAL_SEEN = "settings_tutorial_seen"
        const val KEY_PLAY_AS = "settings_play_as"
        const val KEY_SPEED = "settings_animation_speed"
        const val KEY_LEGAL = "settings_show_legal"
        const val KEY_LAST = "settings_show_last"
        const val KEY_COORDINATES = "settings_show_coordinates"
        const val KEY_HAPTICS = "settings_haptics"
        const val KEY_THEME = "settings_board_theme"
        const val KEY_APPEARANCE = "settings_appearance"
        const val KEY_HOLIDAY_DISCS = "settings_holiday_discs"
        const val KEY_FRUIT_UNLOCKED = "settings_fruit_unlocked"
        const val KEY_NEON_UNLOCKED = "settings_neon_unlocked"
        const val KEY_TIMED = "settings_timed_game"
        const val KEY_TIMED_SECONDS = "settings_timed_seconds"
        const val KEY_REVIEW_SCORES = "settings_review_move_scores"
        const val KEY_REVIEW_BEST = "settings_review_best_move"
        const val KEY_REVIEW_LEGAL = "settings_review_legal_moves"
        const val KEY_REVIEW_CHART = "settings_review_chart"

        // Retired keys, read once for migration and then removed.
        const val KEY_FLIP = "settings_flip_animation"
        const val KEY_BATTERY = "settings_battery_saver"
        const val KEY_MAX_THINK = "settings_max_think_seconds"
        const val KEY_POSITION_STATS = "settings_position_stats"
        const val KEY_THINK_ON_YOUR_TURN = "settings_think_on_your_turn"
        const val KEY_TIMED_MINUTES = "settings_timed_minutes"

        // A level from 1 to 100, from before there were 30. Never read, since the same number is another level now.
        const val KEY_DIFFICULTY_OF_100 = "settings_difficulty"
    }
}
