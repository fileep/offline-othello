package app.offlineothello.game

/** The eight ways a move can flip discs, as steps in files and ranks. */
private val DIRECTIONS = listOf(-1 to -1, 0 to -1, 1 to -1, -1 to 0, 1 to 0, -1 to 1, 0 to 1, 1 to 1)

/** In how many of the eight directions the side to move would flip discs by playing [square]. */
fun Position.flipDirections(square: Int): Int {
    if (square !in 0 until Squares.COUNT || discAt(square) != null) return 0
    val mover = sideToMove
    return DIRECTIONS.count { (fileStep, rankStep) ->
        var file = Squares.file(square) + fileStep
        var rank = Squares.rank(square) + rankStep
        var passed = 0
        while (file in 0..7 && rank in 0..7 && discAt(Squares.of(file, rank)) == mover.opposite) {
            passed++
            file += fileStep
            rank += rankStep
        }
        passed > 0 && file in 0..7 && rank in 0..7 && discAt(Squares.of(file, rank)) == mover
    }
}

/**
 * A move that flips discs in all eight directions. The most discs one move can flip, 19, takes all
 * eight too, so this covers that as well.
 */
fun Position.isSuperMove(square: Int): Boolean = flipDirections(square) == SUPER_MOVE_DIRECTIONS

private const val SUPER_MOVE_DIRECTIONS = 8
