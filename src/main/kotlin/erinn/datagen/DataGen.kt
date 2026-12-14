package party.elias.erinn.datagen

import party.elias.erinn.Board
import party.elias.erinn.Color
import party.elias.erinn.Engine
import party.elias.erinn.Engine.Companion.MAX_SEARCH_PLY
import party.elias.erinn.Limits
import java.io.BufferedOutputStream
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.Volatile
import kotlin.concurrent.thread
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

object DataGen {

    private fun genSelfPlayGame(engine: Engine, searchNodes: Long, outputQueue: LinkedBlockingQueue<ByteArray>): Int {

        val position = engine.position

        val game = GameRecord(position)
        var result: GameRecord.Result

        while (true) {
            // test if game is draw
            if (position.isDrawByRepetition() || position.halfMoves >= 100 || position.isDrawByInsufficientMaterial()) {
                result = GameRecord.Result.DRAW
                break
            }

            val searchResult = engine.iterDeep(Limits(48, softNodes = searchNodes))

            val inCheck = position.isColorInCheck(position.turn)

            // search only returns null move when no moves are possible, so stalemate or checkmate
            if (searchResult.move.isNull()) {
                result = if (inCheck) (GameRecord.Result.inCheckmate(position.turn)) else GameRecord.Result.DRAW
                break
            }

            // store move
            game.putMove(position, searchResult.move, if (position.turn == Color.WHITE) searchResult.score else -searchResult.score)

            // make move
            position.doMove(searchResult.move, MAX_SEARCH_PLY)
        }

        outputQueue.put(game.end(result).toBinary())

        return game.positionCount
    }

    private fun genSelfPlayGames(engine: Engine, seed: Int, searchNodes: Long, games: Int, outputQueue: LinkedBlockingQueue<ByteArray>) {
        val rng = Random(seed)

        for (i in 0..<games) {
            engine.tt.clear()
            engine.position = Board.startPos()
            // amount of random moves played is 4 to 10 but heavily skewed to the higher end
            engine.makeRandomMoves(rng, 10, 11)

            totalGeneratedPositions.addAndGet(genSelfPlayGame(engine, searchNodes, outputQueue).toLong())
            totalGeneratedGames.incrementAndGet()

            if (stop) break
        }
    }

    private val POISON_PILL = ByteArray(0)
    private var totalGeneratedPositions = AtomicLong(0L)
    private var totalGeneratedGames = AtomicLong(0L)

    @Volatile
    private var stop: Boolean = false

    fun generate(seed: Int, searchNodes: Long, games: Int, file: File, threadCount: Int) {

        stop = false
        totalGeneratedPositions.set(0L)
        totalGeneratedGames.set(0L)

        val outputQueue = LinkedBlockingQueue<ByteArray>(threadCount * 8)

        val writerThread = thread(name = "Datagen-Writer") {
            var lastInfoPrint = TimeSource.Monotonic.markNow()

            BufferedOutputStream(file.outputStream(), 128 * 1024).use { out ->
                while (true) {
                    val gameData = outputQueue.take()
                    if (gameData === POISON_PILL) break
                    out.write(gameData)

                    val currentTimeStamp = TimeSource.Monotonic.markNow()
                    if (currentTimeStamp - lastInfoPrint >= 10.seconds) {
                        lastInfoPrint = currentTimeStamp

                        println("generated ${totalGeneratedGames.get()} games ${totalGeneratedPositions.get()} positions")
                    }
                }
                out.flush()

                println("generated ${totalGeneratedGames.get()} games ${totalGeneratedPositions.get()} positions")
            }
        }

        Executors.newFixedThreadPool(threadCount).use { pool ->
            for (i in 0..<threadCount) {
                pool.submit {
                    val engine = Engine(printInfo = false)
                    engine.setHashTableSize(64)
                    genSelfPlayGames(engine, seed, searchNodes, games / threadCount, outputQueue)
                }
            }
        }

        outputQueue.put(POISON_PILL)
        writerThread.join()

    }

    fun stop() {
        stop = true
    }

}