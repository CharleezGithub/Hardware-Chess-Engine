
import chisel3._
import chisel3.util._

// samling af info der skal bruges mellem hver branch
class SearchReg extends Bundle {
    val history = new MoveHistory
    val halfMoves = UInt(7.W)
    val nextMove = UInt(13.W)
    val activeMove = UInt(12.W)
    val bestMove = UInt(12.W)
    val knight = Bool()
    val tryKnightNext = Bool()
    val bestKnight = Bool()
    val bestScore = SInt(32.W)
    val isMaximizing = Bool()

    // info til at gå tilbage i træet
    val playedMove = UInt(12.W)
    val movedPiece = UInt(4.W)
    val capturedPiece = UInt(4.W)

    val hasMove = Bool()
    val hasScored = Bool()

    // Alpha beta pruning
    val alpha = SInt(32.W) // Lower bound by white's max scores
    val beta = SInt(32.W) // Upper bound by black's min scores
    val initialAlpha = SInt(32.W)
    val initialBeta = SInt(32.W)

}

class minimax(maxDepth: Int, enablePruning: Boolean = true, optimized: Boolean = true) extends Module {
    if (maxDepth < 1) {
        throw new IllegalArgumentException("maxDepth must be at least 1")
    }

    val io = IO(new Bundle {
        // Inputs
        val board = Input(Vec(8, Vec(8, UInt(4.W))))
        val history = Input(new MoveHistory)
        val moveHistory = Output(new MoveHistory)
        val halfMoves = Input(UInt(7.W))
        val nodeHalfMoves = Output(UInt(7.W))
        val ply = Output(UInt(log2Ceil(maxDepth + 1).W))
        val recordPosition = Output(Bool())
        val historyDone = Input(Bool())
        val drawn = Input(Bool())
        val start = Input(Bool())
        val isWhiteTurn = Input(Bool())

        // Input fra MoveGenerator
        val moveValid = Input(Bool())
        val moveFinished = Input(Bool())
        val generatedMove = Input(UInt(12.W))
        val nextCursor = Input(UInt(13.W))
        val inCheck = Input(Bool())
        val knightFirst = Input(Bool())
        val allowKnightAfter = Input(Bool())
        val pawnReply = Input(Bool())
        val listing = Output(Bool())
        val cutoff = Output(Bool())
        val cutoffMove = Output(UInt(13.W))

        // Output til MoveGenerator
        val moveRequest = Output(Bool())
        val moveBoard = Output(Vec(8, Vec(8, UInt(4.W))))
        val moveCursor = Output(UInt(13.W))
        val moveWhiteTurn = Output(Bool())

        // Outputs
        val bestMove = Output(UInt(12.W))
        val bestKnight = Output(Bool())
        val bestScore = Output(SInt(32.W))
        val busy = Output(Bool())
        val done = Output(Bool())
        val hasLegalMove = Output(Bool())
        val rootInCheck = Output(Bool())
    })

    // Registers

    // reg for at gemme info mellem hver depth branch
    val searchReg = Reg(Vec(maxDepth + 1, new SearchReg))

    // nuværende depth reg
    val currentDepth = RegInit(0.U(log2Ceil(maxDepth + 1).W))

    // gemmer hvilken spiller der starter
    val whiteTurnReg = RegInit(true.B)

    // board der ændres under søgningen
    val workingBoard = Reg(Vec(8, Vec(8, UInt(4.W))))

    // gemmer det bedste resultat
    val bestMoveReg = RegInit(0.U(12.W))
    val bestScoreReg = RegInit(0.S(32.W))

    // score der returneres fra en branch
    val returnedScore = RegInit(0.S(32.W))
    val rootCheckReg = RegInit(false.B)

    val maxScore = 1000000.S(32.W)
    val minScore = (-1000000).S(32.W)
    val mateScore = 100000.S(32.W)

    // evaluator
    val evaluator = Module(new MatrixBuffer8x8())
    evaluator.io.boardState := workingBoard

    // hvem har tur ved nuværende depth
    val currentWhiteTurn = Mux(
        currentDepth(0),
        !whiteTurnReg,
        whiteTurnReg
    )

    // MoveGenerator
    io.moveHistory := searchReg(currentDepth).history
    io.nodeHalfMoves := searchReg(currentDepth).halfMoves
    io.ply := currentDepth
    io.moveBoard := workingBoard
    io.moveCursor := searchReg(currentDepth).nextMove
    io.moveWhiteTurn := currentWhiteTurn

    // fsm for at komme rundt i depths
    val sIdle :: sInit :: sGetMove :: sMakeMove :: sRecord :: sProbe :: sEvaluate :: sBacktrack :: sUpdate :: sDone :: Nil = Enum(10)

    val state = RegInit(sIdle)

    // The generator scans while we wait and holds its answer until we leave.
    io.moveRequest := state === sGetMove || state === sEvaluate
    io.recordPosition := state === sRecord
    val drawn = RegInit(false.B)
    io.listing := optimized.B && state === sGetMove
    io.cutoff := false.B
    io.cutoffMove := Cat(searchReg(currentDepth).knight, searchReg(currentDepth).activeMove)

    val node = searchReg(currentDepth)
    val remaining = maxDepth.U - currentDepth
    // Inside this window neither a third occurrence nor 100 reversible plies
    // is possible. Outside it the search must consult its actual move history.
    val cacheable = currentDepth =/= 0.U && remaining =/= 0.U && (node.halfMoves +& remaining) < 8.U
    val cache = if (optimized && enablePruning) Some(Module(new PositionCache(maxDepth))) else None
    val fromCache = RegInit(false.B)
    cache.foreach { c =>
        c.io.board := workingBoard
        c.io.history := node.history
        c.io.white := currentWhiteTurn
        c.io.remaining := remaining
        c.io.probe := state === sRecord && io.historyDone && !io.drawn && cacheable
        c.io.store := state === sBacktrack && cacheable && !fromCache
        c.io.alpha := node.initialAlpha
        c.io.beta := node.initialBeta
        c.io.score := returnedScore
    }

    switch(state) {

        is(sIdle) {
            when(io.start) {
                // gem start position og spiller
                whiteTurnReg := io.isWhiteTurn
                workingBoard := io.board
                searchReg(0).history := io.history
                searchReg(0).halfMoves := io.halfMoves
                state := sInit
            }
        }

        is(sInit) {
            // start søgningen fra depth 0
            currentDepth := 0.U

            bestMoveReg := 0.U
            bestScoreReg := 0.S
            returnedScore := 0.S
            rootCheckReg := false.B

            // initialiser root
            searchReg(0).nextMove := 0.U
            searchReg(0).activeMove := 0.U
            searchReg(0).bestMove := 0.U
            searchReg(0).bestKnight := false.B
            searchReg(0).isMaximizing := whiteTurnReg
            searchReg(0).alpha := minScore
            searchReg(0).beta := maxScore

            searchReg(0).hasMove := false.B
            searchReg(0).hasScored := false.B

            // white maximerer og black minimerer
            when(whiteTurnReg) {
                searchReg(0).bestScore := minScore
            }.otherwise {
                searchReg(0).bestScore := maxScore
            }

            state := sGetMove
        }

        is(sGetMove) {
            // hent næste lovlige move fra MoveGenerator
            when(io.moveValid) {
                // gem move vi skal undersøge
                searchReg(currentDepth).activeMove :=
                    io.generatedMove

                // gem hvor MoveGenerator skal fortsætte
                searchReg(currentDepth).nextMove :=
                    io.nextCursor

                searchReg(currentDepth).hasMove := true.B
                searchReg(currentDepth).knight := optimized.B && io.knightFirst
                searchReg(currentDepth).tryKnightNext := !optimized.B || io.allowKnightAfter

                state := sMakeMove

            }.elsewhen(io.moveFinished) {
                // ingen flere moves ved denne depth

                when(currentDepth === 0.U) {
                    rootCheckReg := io.inCheck
                    // hele søgningen er færdig
                    when(searchReg(0).hasScored) {
                        bestMoveReg := searchReg(0).bestMove
                        bestScoreReg := searchReg(0).bestScore
                    }.otherwise {
                        // ingen lovlige moves fra start position
                        bestMoveReg := 0.U

                        when(io.inCheck) {
                            bestScoreReg := Mux(
                                whiteTurnReg,
                                -mateScore,
                                mateScore
                            )
                        }.otherwise {
                            bestScoreReg := 0.S
                        }
                    }

                    state := sDone

                }.otherwise {
                    // returner bedste score fra denne depth
                    when(searchReg(currentDepth).hasScored) {
                        returnedScore :=
                            searchReg(currentDepth).bestScore

                    }.otherwise {
                        // ingen lovlige moves = mat eller pat
                        when(io.inCheck) {
                            returnedScore := Mux(
                                currentWhiteTurn,
                                -mateScore + currentDepth.zext,
                                mateScore - currentDepth.zext
                            )
                        }.otherwise {
                            returnedScore := 0.S
                        }
                    }

                    state := sBacktrack
                }
            }
        }

        is(sMakeMove) {
            // find start og slut position
            val move = searchReg(currentDepth).activeMove

            val fromSquare = move(11, 6)
            val toSquare = move(5, 0)

            val fromRow = fromSquare(5, 3)
            val fromCol = fromSquare(2, 0)

            val toRow = toSquare(5, 3)
            val toCol = toSquare(2, 0)

            // næste depth
            val nextDepth = currentDepth + 1.U

            // gem info til at undo move
            searchReg(nextDepth).playedMove := move

            searchReg(nextDepth).movedPiece :=
                workingBoard(fromRow)(fromCol)

            searchReg(nextDepth).capturedPiece :=
                workingBoard(toRow)(toCol)

            searchReg(nextDepth).alpha := searchReg(currentDepth).alpha
            searchReg(nextDepth).beta := searchReg(currentDepth).beta
            searchReg(nextDepth).initialAlpha := searchReg(currentDepth).alpha
            searchReg(nextDepth).initialBeta := searchReg(currentDepth).beta

            val action = new ChessMove(fromSquare, toSquare, workingBoard(fromRow)(fromCol),
                workingBoard(toRow)(toCol))
            val parent = searchReg(currentDepth)
            parent.tryKnightNext := parent.tryKnightNext && action.promotes && !parent.knight
            action.play(workingBoard, parent.knight)
            searchReg(nextDepth).history := action.nextHistory(searchReg(currentDepth).history)
            searchReg(nextDepth).halfMoves := action.nextHalfMoves(parent.halfMoves)

            // initialiser næste depth
            searchReg(nextDepth).nextMove := 0.U
            searchReg(nextDepth).activeMove := 0.U
            searchReg(nextDepth).bestMove := 0.U

            searchReg(nextDepth).isMaximizing :=
                !searchReg(currentDepth).isMaximizing

            searchReg(nextDepth).hasMove := false.B
            searchReg(nextDepth).hasScored := false.B

            when(searchReg(currentDepth).isMaximizing) {
                searchReg(nextDepth).bestScore := maxScore
            }.otherwise {
                searchReg(nextDepth).bestScore := minScore
            }

            currentDepth := nextDepth

            state := sRecord
        }

        is(sRecord) {
            when(io.historyDone) {
                drawn := io.drawn
                fromCache := false.B
                state := Mux(io.drawn || currentDepth === maxDepth.U, sEvaluate, sGetMove)
                when(!io.drawn && cacheable && cache.map(_.io.ready).getOrElse(false.B)) { state := sProbe }
            }
        }

        is(sProbe) {
            when(cache.map(_.io.hit).getOrElse(false.B)) {
                returnedScore := cache.map(_.io.result).getOrElse(0.S)
                fromCache := true.B
                state := sBacktrack
            }.otherwise { state := sGetMove }
        }

        is(sEvaluate) {
            // Even at the depth limit, check for mate/stalemate before using
            // the static score. Finding one legal move is enough here.
            when(io.moveValid || (optimized.B && io.pawnReply)) {
                returnedScore := Mux(drawn, 0.S, evaluator.io.score)
                state := sBacktrack
            }.elsewhen(io.moveFinished) {
                returnedScore := Mux(io.inCheck,
                    Mux(currentWhiteTurn, -mateScore + currentDepth.zext,
                        mateScore - currentDepth.zext), 0.S)
                state := sBacktrack
            }
        }

        is(sBacktrack) {
            val child = searchReg(currentDepth)
            val action = new ChessMove(child.playedMove(11, 6), child.playedMove(5, 0),
                child.movedPiece, child.capturedPiece)
            action.undo(workingBoard)

            currentDepth := currentDepth - 1.U

            state := sUpdate
        }

        is(sUpdate) {
            fromCache := false.B
            val node = searchReg(currentDepth)

            val betterScore = Mux(
                node.isMaximizing,
                returnedScore > node.bestScore,
                returnedScore < node.bestScore
            )

            val replaceBest = !node.hasScored || betterScore

            val updatedBestScore = Mux(
                replaceBest,
                returnedScore,
                node.bestScore
            )

            val updatedBestMove = Mux(
                replaceBest,
                node.activeMove,
                node.bestMove
            )

            val newAlpha = Mux(
                node.isMaximizing && updatedBestScore > node.alpha,
                updatedBestScore,
                node.alpha
            )

            val newBeta = Mux(
                !node.isMaximizing && updatedBestScore < node.beta,
                updatedBestScore,
                node.beta
            )

            node.bestScore := updatedBestScore
            node.bestMove := updatedBestMove
            when(replaceBest) { node.bestKnight := node.knight }
            node.hasScored := true.B
            node.alpha := newAlpha
            node.beta := newBeta

            // Compile-time switch lets regression tests compare against a
            // complete minimax search without changing the engine interface.
            when(enablePruning.B && newAlpha >= newBeta) {
                io.cutoff := true.B
                // Remaining moves cannot improve an ancestor's choice.
                when(currentDepth === 0.U) {
                    bestMoveReg := updatedBestMove
                    bestScoreReg := updatedBestScore
                    rootCheckReg := io.inCheck
                    state := sDone
                }.otherwise {
                    returnedScore := updatedBestScore
                    state := sBacktrack
                }
            }.elsewhen(node.tryKnightNext) {
                node.knight := true.B
                state := sMakeMove
            }.otherwise {
                state := sGetMove
            }
        }


        is(sDone) {
            // søgningen er færdig
            when(!io.start) {
                state := sIdle
            }
        }
    }

    // IO connections
    io.bestMove := bestMoveReg
    io.bestKnight := searchReg(0).bestKnight
    io.bestScore := bestScoreReg

    io.busy := state =/= sIdle && state =/= sDone
    io.done := state === sDone
    io.hasLegalMove := state === sDone && searchReg(0).hasMove
    io.rootInCheck := rootCheckReg
}
