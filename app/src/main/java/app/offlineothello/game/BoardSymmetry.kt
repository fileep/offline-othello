package app.offlineothello.game

/**
 * The two ways the analysis board can be turned, as it is shown with a1 at the top left. The rules
 * look the same from every side, so a turned game is still a legal game.
 */
enum class BoardSymmetry(private val symmetry: Int) {
    /** A quarter turn clockwise: a1 goes to h1, and h1 to h8. */
    ROTATE(6),

    /** A mirror from left to right: a1 goes to h1, and every disc keeps its rank. */
    MIRROR(1);

    fun bits(bits: Long): Long = Bitboards.transform(bits, symmetry)

    fun square(square: Int): Int = if (square == Squares.PASS) square else bits(Squares.bit(square)).countTrailingZeroBits()

    fun position(position: Position): Position = Position(bits(position.black), bits(position.white), position.sideToMove)

    /** The game from its start, every move turned with it, so undo steps back through turned positions. */
    fun game(game: Game): Game = Game(
        start = position(game.start),
        history = game.history.map { ply ->
            Ply(ply.mover, square(ply.square), bits(ply.flips), position(ply.before), position(ply.after))
        },
    )
}
