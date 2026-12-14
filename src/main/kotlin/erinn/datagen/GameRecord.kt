package party.elias.erinn.datagen

import party.elias.erinn.Bitboard
import party.elias.erinn.Bitboards
import party.elias.erinn.Board
import party.elias.erinn.Color
import party.elias.erinn.Move
import party.elias.erinn.PieceArray
import party.elias.erinn.Score

class GameRecord(startPos: Board) {
    private val occupancy: Bitboard = startPos.occupiedBB
    private val startingPieces: PieceArray = PieceArray()
    private val startingColor: Color = startPos.turn
    private var result: Result = Result.DRAW
    // it's okay that the moves are getting boxed here, as we're not in the search and time is not critical when doing datagen
    private val moves: ArrayList<Move> = ArrayList()
    private val evals: ArrayList<Score> = ArrayList()
    private val checks: ArrayList<Boolean> = ArrayList()

    // this is the rest of the game, if the game is more than 255 moves and it gets split in multiple records
    private var tail: GameRecord? = null

    val positionCount: Int get() = moves.size + (tail?.positionCount ?: 0)

    init {
        startPos.pieces.array.copyInto(startingPieces.array)
    }

    fun putMove(board: Board, move: Move, eval: Score): GameRecord {
        if (moves.size >= 255) {
            tail = (tail ?: GameRecord(board)).putMove(board, move, eval)
        } else {
            moves.add(move)
            evals.add(eval)
            checks.add(board.isColorInCheck(board.turn))
        }

        return this
    }

    fun end(result: Result): GameRecord {
        this.result = result

        tail?.end(result)

        return this
    }

    /**
     * ErinnFormat
     *
     * - positions are stored as binary game records
     * - marker 'EnF' marks the beginning of a game record, useful for seeking, etc.
     * - all fields are big endian
     *
     * Game record format:
     * "EnF" (3 bytes)
     * move count (1 byte)
     * flags: side to move [bit 0], game result [bits 6-7] (1 byte)
     * occupancy bitboard: big endian (8 bytes)
     * pieces: the pieces on the board, 32 pieces, 4 bits per piece, high nibble first, locations of the pieces given by the occupancy bitboard (16 bytes)
     * moves (1-255 elements):
     * - move: source square [bits 0-5], target square [bits 6-11], promotion piece type [bits 12-14], check flag [bit 15] (2 byte)
     * - eval: 16 bit centipawn value, big endian (2 byte)
     */
    fun toBinary(): ByteArray {
        val tailBinary = tail?.toBinary()

        val binary = ByteArray(3 + 1 + 1 + 8 + 16 + (4 * moves.size) + (tailBinary?.size ?: 0))
        var bi = 0

        binary[bi++] = 'E'.code.toByte()
        binary[bi++] = 'n'.code.toByte()
        binary[bi++] = 'F'.code.toByte()

        assert(moves.size <= 255)
        binary[bi++] = (moves.size and 0xFF).toByte()

        // flags
        binary[bi++] = ((startingColor.idx or (result.v shl 6)) and 0xFF).toByte()

        for (i in 0..7) {
            binary[bi++] = ((occupancy ushr (56 - i * 8)) and 0xFFL).toByte()
        }

        var pieceIndex = 0
        Bitboards.forAllSquares(occupancy) { square ->
            val byteValue = binary[bi + pieceIndex / 2].toInt() and 0xFF
            val pieceInt = PIECE_ERINN_TO_NORMAL[startingPieces[square.idx].asInt() and 0xF]
            binary[bi + pieceIndex / 2] = ((byteValue or (if (pieceIndex % 2 == 0) pieceInt shl 4 else pieceInt)) and 0xFF).toByte()
            pieceIndex++
        }
        bi += 16

        for (i in moves.indices) {
            val moveInt = (moves[i].src.asInt()
                    or (moves[i].dst.asInt() shl 6)
                    or (PIECE_TYPE_ERINN_TO_NORMAL[moves[i].promotion.asInt()] shl 12)
                    or (if (checks[i]) 1 shl 15 else 0))
            binary[bi++] = ((moveInt ushr 8) and 0xFF).toByte()
            binary[bi++] = (moveInt and 0xFF).toByte()

            binary[bi++] = ((evals[i] ushr 8) and 0xFF).toByte()
            binary[bi++] = (evals[i] and 0xFF).toByte()
        }

        tailBinary?.copyInto(binary, bi)

        return binary
    }

    companion object {
        val PIECE_TYPE_ERINN_TO_NORMAL = intArrayOf(0, 2, 1, 3, 4, 5, 6, 7)
        val PIECE_ERINN_TO_NORMAL = intArrayOf(0, 2, 1, 3, 4, 5, 6, 7, 8, 10, 9, 11, 12, 13, 14, 15)
    }

    enum class Result(val v: Int) {
        BLACK(0),
        DRAW(1),
        WHITE(2);

        companion object {
            fun fromInt(int: Int): Result {
                return when (int) {
                    0 -> BLACK
                    1 -> DRAW
                    2 -> WHITE
                    else -> throw IllegalArgumentException()
                }
            }

            fun inCheckmate(color: Color): Result = if (color == Color.WHITE) BLACK else WHITE
        }
    }
}