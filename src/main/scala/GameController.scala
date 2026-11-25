import chisel3._
import chisel3.util._

object ChessPosition {
    // a8 = 0, h1 = 63.
    val initial: Seq[Seq[Int]] = Seq.tabulate(8, 8) { (row, col) =>
        if (row == 1) 7 else if (row == 6) 1
        else if (row == 0) Seq(10, 9, 8, 11, 12, 8, 9, 10)(col)
        else if (row == 7) Seq(4, 3, 2, 5, 6, 2, 3, 4)(col) else 0
    }
}

// Commands: 1 = new game, 2 = get board, 3 = move, 4 = set piece (for loading in new board).
// Replies: 0 = white to move, 1 = black to move, 2 = white wins, 3 = black wins,
//          4 = draw, 5 = illegal move, 6 = bad command/frame.
class GameController(maxDepth: Int = 2) extends Module {
    val io = IO(new Bundle {
        val commandValid = Input(Bool())
        val commandReady = Output(Bool())
        val command = Input(UInt(8.W))
        val from = Input(UInt(8.W))
        val to = Input(UInt(8.W))
        val responseValid = Output(Bool())
        val responseReady = Input(Bool())
        val responseStatus = Output(UInt(8.W))
        val board = Output(Vec(8, Vec(8, UInt(4.W))))
        val status = Output(UInt(3.W))
        val busy = Output(Bool())
    })
    val initialBoard = VecInit(ChessPosition.initial.map(row => VecInit(row.map(_.U(4.W)))))
    val board = RegInit(initialBoard)
    val history = RegInit(MoveHistory.initial)
    val humanWhite = RegInit(true.B)
    val humanTurnStatus = Mux(humanWhite, 0.U, 1.U)
    val gameStatus = RegInit(0.U(3.W))
    val replyStatus = RegInit(0.U(8.W))
    val humanMove = RegInit(0.U(12.W))
    val humanKnight = RegInit(false.B)
    val whiteToMove = RegInit(true.B)
    val halfMoves = RegInit(0.U(7.W))
    val drawn = RegInit(false.B)
    val sIdle :: sSeed :: sValidate :: sPlayHuman :: sRecord :: sCheckTurn :: sStartEngine :: sThink :: sPlayEngine :: sReply :: Nil = Enum(10)
    val state = RegInit(sSeed)
    val afterSeed = RegInit(sIdle)
    val search = Module(new minimax(maxDepth))
    val generator = Module(new MoveGenerator(maxDepth))
    generator.connectSearch(search)
    val draws = Module(new DrawHistory(maxDepth))
    search.io.board := board
    search.io.isWhiteTurn := whiteToMove
    search.io.halfMoves := halfMoves
    search.io.history := history
    search.io.start := state === sStartEngine

    // Share one generator between search, validation and game-over detection.
    val searching = state === sStartEngine || state === sThink
    generator.io.request := draws.io.epOnly || Mux(searching, search.io.moveRequest,
        state === sValidate || state === sCheckTurn)
    generator.io.epOnly := draws.io.epOnly
    generator.io.board := Mux(searching, search.io.moveBoard, board)
    generator.io.whiteTurn := Mux(searching, search.io.moveWhiteTurn, whiteToMove)
    generator.io.history := Mux(searching, search.io.moveHistory, history)
    generator.io.cursor := Mux(searching, search.io.moveCursor,
        Mux(state === sValidate, humanMove.pad(13), 0.U))
    search.io.generatedMove := generator.io.generatedMove
    search.io.nextCursor := generator.io.nextCursor
    search.io.moveValid := generator.io.moveValid
    search.io.moveFinished := generator.io.moveFinished
    search.io.inCheck := generator.io.inCheck

    draws.io.record := state === sSeed || state === sRecord || (searching && search.io.recordPosition)
    draws.io.index := Mux(searching, halfMoves +& search.io.ply, halfMoves)
    draws.io.halfMoves := Mux(searching, search.io.nodeHalfMoves, halfMoves)
    draws.io.board := generator.io.board
    draws.io.castling := generator.io.history.castling
    draws.io.epAdjacent := generator.io.epAdjacent
    draws.io.moveValid := generator.io.moveValid
    draws.io.moveFinished := generator.io.moveFinished
    search.io.historyDone := draws.io.done
    search.io.drawn := draws.io.draw

    def play(move: UInt, knight: Bool): Unit = {
        val from = move(11, 6)
        val to = move(5, 0)
        val piece = board(from(5, 3))(from(2, 0))
        val action = new ChessMove(from, to, piece, board(to(5, 3))(to(2, 0)))
        action.play(board, knight)
        history := action.nextHistory(history)
        halfMoves := action.nextHalfMoves(halfMoves)
        whiteToMove := !whiteToMove
        state := sRecord
    }
    val bareKings = !(VecInit((0 until 64).map { square =>
        val piece = board(square / 8)(square % 8)
        piece =/= 0.U && piece =/= pieces.white_king && piece =/= pieces.black_king
    }).asUInt.orR)

    switch(state) {
        is(sIdle) {
            when(io.commandValid) {
                replyStatus := gameStatus
                state := sReply
                switch(io.command) {
                    is(1.U) {
                        when(io.from <= 1.U && io.to === 0.U) {
                            board := initialBoard
                            history := MoveHistory.initial
                            halfMoves := 0.U
                            whiteToMove := true.B
                            humanWhite := io.from === 0.U
                            gameStatus := io.from
                            replyStatus := io.from
                            state := sSeed
                            afterSeed := Mux(io.from === 1.U, sStartEngine, sReply)
                        }.otherwise { replyStatus := 6.U }
                    }
                    is(2.U) { replyStatus := gameStatus }
                    is(3.U) {
                        when(gameStatus === humanTurnStatus) {
                            val piece = board(io.from(5, 3))(io.from(2, 0))
                            val promotion = Mux(whiteToMove, piece === pieces.white_pawn && io.to(5, 3) === 0.U,
                                piece === pieces.black_pawn && io.to(5, 3) === 7.U)
                            when(io.from < 64.U && !io.to(7) && (!io.to(6) || promotion) &&
                                io.from(5, 0) =/= io.to(5, 0)) {
                                humanMove := Cat(io.from(5, 0), io.to(5, 0))
                                humanKnight := io.to(6)
                                state := sValidate
                            }.otherwise { replyStatus := 5.U }
                        }
                    }
                    is(4.U) { // Set piece command
                        when(io.from < 64.U && io.to <= 12.U) {
                            val row = io.from(5, 3)
                            val col = io.from(2, 0)
                            board(row)(col) := io.to(3, 0)
                            history := 0.U.asTypeOf(new MoveHistory) // An edited board has no known move history.
                            halfMoves := 0.U
                            whiteToMove := humanWhite
                            gameStatus := humanTurnStatus
                            replyStatus := humanTurnStatus
                            state := sSeed
                            afterSeed := sReply
                        }.otherwise { replyStatus := 5.U } // Illegal input

                    }
                }
                when(io.command > 4.U || io.command === 0.U) { // Catch bad commands >:(
                    replyStatus := 6.U
                }
            }
        }
        is(sValidate) {
            // Start at the submitted move; any different result means illegal.
            when(generator.io.moveValid || generator.io.moveFinished) {
                when(generator.io.moveValid && generator.io.generatedMove === humanMove) {
                    state := sPlayHuman
                }.otherwise { replyStatus := 5.U; state := sReply }
            }
        }
        is(sSeed) { when(draws.io.done) { state := afterSeed } }
        is(sPlayHuman) { play(humanMove, humanKnight) }
        is(sPlayEngine) { play(search.io.bestMove, search.io.bestKnight) }
        is(sRecord) {
            when(draws.io.done) {
                drawn := draws.io.draw || bareKings
                state := sCheckTurn
            }
        }
        is(sCheckTurn) {
            when(generator.io.moveFinished) {
                val winner = Mux(whiteToMove, 3.U, 2.U)
                val result = Mux(generator.io.inCheck, winner, 4.U)
                gameStatus := result; replyStatus := result; state := sReply
            }.elsewhen(generator.io.moveValid) {
                when(drawn) {
                    gameStatus := 4.U; replyStatus := 4.U; state := sReply
                }.elsewhen(whiteToMove === humanWhite) {
                    replyStatus := humanTurnStatus; state := sReply
                }.otherwise { state := sStartEngine }
            }
        }
        is(sStartEngine) { state := sThink }
        is(sThink) {
            when(search.io.done) {
                when(search.io.hasLegalMove) { state := sPlayEngine }
                    .otherwise {
                        val result = Mux(search.io.rootInCheck, Mux(humanWhite, 2.U, 3.U), 4.U)
                        gameStatus := result; replyStatus := result; state := sReply
                    }
            }
        }
        is(sReply) { when(io.responseReady) { state := sIdle } }
    }
    io.commandReady := state === sIdle
    io.responseValid := state === sReply
    io.responseStatus := replyStatus
    io.status := gameStatus
    io.busy := state =/= sIdle
    for (row <- 0 until 8; col <- 0 until 8) io.board(row)(col) := board(row)(col)(3, 0)
}
