import chisel3._
import chisel3.util._

// Legal moves and king safety for all six piece types.
// Square 0 is a8; white pawns move towards row 0, black towards row 7.
class MoveGenerator(searchDepth: Int = 0) extends Module {
    val io = IO(new Bundle {
        // Hold these inputs steady while request is high. Drop request after
        // accepting moveValid or moveFinished, before asking for another move.
        val request = Input(Bool())
        val board = Input(Vec(8, Vec(8, UInt(4.W))))
        val whiteTurn = Input(Bool())
        val history = Input(new MoveHistory)
        val epOnly = Input(Bool()) // Check whether an en passant right affects repetition.
        val epAdjacent = Output(Bool())
        val cursor = Input(UInt(13.W))
        val search = if (searchDepth > 0) Some(new SearchMoveControl(searchDepth)) else None

        val generatedMove = Output(UInt(12.W))
        val nextCursor = Output(UInt(13.W))
        val moveValid = Output(Bool())
        val moveFinished = Output(Bool())
        val inCheck = Output(Bool())
    })

    def connectSearch(engine: minimax): Unit = {
        val ctl = io.search.get
        ctl.list := engine.io.listing
        ctl.ply := engine.io.ply
        ctl.start := engine.io.start
        ctl.cutoff := engine.io.cutoff
        ctl.cutoffMove := engine.io.cutoffMove
        engine.io.knightFirst := ctl.knightFirst
        engine.io.allowKnightAfter := ctl.allowKnightAfter
        engine.io.pawnReply := ctl.pawnReply
    }

    val ownPawn = Mux(io.whiteTurn, pieces.white_pawn, pieces.black_pawn)
    val ownKing = Mux(io.whiteTurn, pieces.white_king, pieces.black_king)
    val ownBishop = Mux(io.whiteTurn, pieces.white_bishop, pieces.black_bishop)
    val ownKnight = Mux(io.whiteTurn, pieces.white_knight, pieces.black_knight)
    val ownRook = Mux(io.whiteTurn, pieces.white_rook, pieces.black_rook)
    val ownQueen = Mux(io.whiteTurn, pieces.white_queen, pieces.black_queen)
    val enemyPawn = Mux(io.whiteTurn, pieces.black_pawn, pieces.white_pawn)
    val enemyKing = Mux(io.whiteTurn, pieces.black_king, pieces.white_king)
    val enemyBishop = Mux(io.whiteTurn, pieces.black_bishop, pieces.white_bishop)
    val enemyKnight = Mux(io.whiteTurn, pieces.black_knight, pieces.white_knight)
    val enemyRook = Mux(io.whiteTurn, pieces.black_rook, pieces.white_rook)
    val enemyQueen = Mux(io.whiteTurn, pieces.black_queen, pieces.white_queen)

    // One bit per square: bit n is true if square n contains this piece.
    // Looking up a single bit is cheaper than selecting a full board entry.
    def squaresContaining(board: Vec[Vec[UInt]], piece: UInt): UInt = {
        VecInit((0 until 64).map { square =>
            board(square / 8)(square % 8) === piece
        }).asUInt
    }
    val emptySquares = squaresContaining(io.board, 0.U)

    val ownSquares = VecInit(io.board.flatten.map { p =>
        Mux(io.whiteTurn, p >= pieces.white_pawn && p <= pieces.white_king,
            p >= pieces.black_pawn && p <= pieces.black_king)
    }).asUInt
    val capturable = VecInit(io.board.flatten.map { p =>
        Mux(io.whiteTurn, p >= pieces.black_pawn && p < pieces.black_king,
            p >= pieces.white_pawn && p < pieces.white_king)
    }).asUInt

    // Return a bitboard shifted by a fixed chess displacement. Mask the
    // outer files before shifting so a step cannot wrap into another rank.
    def shift(squares: UInt, dr: Int, dc: Int): UInt = {
        val files = (0 until 64).filter { n =>
            val col = n % 8 + dc
            col >= 0 && col < 8
        }.foldLeft(BigInt(0))((mask, n) => mask.setBit(n))
        val clipped = squares & files.U(64.W)
        val distance = 8 * dr + dc
        if (distance > 0) (clipped << distance)(63, 0)
        else (clipped >> -distance).pad(64)
    }

    val fromSquare = RegInit(0.U(6.W))
    val fromRow = fromSquare(5, 3)
    val fromCol = fromSquare(2, 0)
    val movingPiece = io.board(fromRow)(fromCol)
    val source = UIntToOH(fromSquare, 64)

    val directions = Seq((-1, -1), (-1, 0), (-1, 1), (0, -1),
                         (0, 1), (1, -1), (1, 0), (1, 1))
    val knightOffsets = Seq((-2, -1), (-2, 1), (-1, -2), (-1, 2),
                            (1, -2), (1, 2), (2, -1), (2, 1))
    val kingTargets = directions.map { case (dr, dc) => shift(source, dr, dc) }.reduce(_ | _)
    val knightTargets = knightOffsets.map { case (dr, dc) => shift(source, dr, dc) }.reduce(_ | _)

    // Include the first occupied square on each ray, but propagate only
    // through empty squares. Friendly pieces and enemy kings are masked below.
    val sliderTargets = directions.map { case (dr, dc) =>
        val slider = if (dr == 0 || dc == 0) ownRook else ownBishop
        var frontier = Mux(movingPiece === ownQueen || movingPiece === slider, source, 0.U)
        (1 to 7).map { _ =>
            val next = shift(frontier, dr, dc)
            frontier = next & emptySquares
            next
        }.reduce(_ | _)
    }.reduce(_ | _)

    val pawnStep = Mux(io.whiteTurn, shift(source, -1, 0), shift(source, 1, 0))
    val singlePush = pawnStep & emptySquares
    val doublePush = Mux(io.whiteTurn, shift(singlePush, -1, 0), shift(singlePush, 1, 0)) & emptySquares
    val ep = io.history.epTarget
    val epRank = Mux(io.whiteTurn, 2.U, 5.U)
    val passedFile = UIntToOH(ep(2, 0), 8)
    val adjacentFiles = ((passedFile << 1) | (passedFile >> 1))(7, 0)
    val epSources = Cat(0.U(24.W), Mux(io.whiteTurn, 0.U(8.W), adjacentFiles),
        Mux(io.whiteTurn, adjacentFiles, 0.U(8.W)), 0.U(24.W)) & squaresContaining(io.board, ownPawn)
    io.epAdjacent := ep(5, 3) === epRank && epSources.orR
    val epAvailable = ep(5, 3) === epRank && io.board(fromRow)(ep(2, 0)) === enemyPawn
    val epSquare = Mux(epAvailable, UIntToOH(ep, 64) & emptySquares, 0.U)
    val pawnCaptures = (shift(pawnStep, 0, -1) | shift(pawnStep, 0, 1)) & (capturable | epSquare)
    val pawnTargets = singlePush | pawnCaptures |
        Mux(fromRow === Mux(io.whiteTurn, 6.U, 1.U), doublePush, 0.U)

    // The king must start on e1/e8. Each right is permanently lost when its
    // king or original rook moves, or when that rook is captured.
    val castleTargets = (for (rank <- Seq(0, 7); kingSide <- Seq(false, true)) yield {
        val corner = if (kingSide) 7 else 0
        val dest = if (kingSide) 6 else 2
        val path = if (kingSide) Seq(5, 6) else Seq(1, 2, 3)
        val bit = (if (rank == 7) 2 else 0) + (if (kingSide) 1 else 0)
        val clear = path.map(file => io.board(rank)(file) === 0.U).reduce(_ && _)
        val eligible = fromSquare === (rank * 8 + 4).U && io.whiteTurn === (rank == 7).B &&
            io.history.castling(bit) && io.board(rank)(corner) === ownRook && clear
        Mux(eligible, (BigInt(1) << (rank * 8 + dest)).U(64.W), 0.U)
    }).reduce(_ | _)

    val targets = (emptySquares | capturable) & (sliderTargets |
        Mux(movingPiece === ownKing, kingTargets | castleTargets, 0.U) |
        Mux(movingPiece === ownKnight, knightTargets, 0.U) |
        Mux(movingPiece === ownPawn, pawnTargets, 0.U))

    val remainingTargets = RegInit(0.U(64.W))
    val toSquare = PriorityEncoder(remainingTargets)
    val toRow = toSquare(5, 3)
    val toCol = toSquare(2, 0)

    // Look outwards from the king in eight directions. The first piece on a
    // ray can attack; pieces behind it cannot. Pawns and kings attack nearby.
    def kingAttacked(board: Vec[Vec[UInt]], square: UInt): Bool = {
        val empty = squaresContaining(board, 0.U)
        val queens = squaresContaining(board, enemyQueen)
        val rooks = squaresContaining(board, enemyRook)
        val bishops = squaresContaining(board, enemyBishop)
        val knights = squaresContaining(board, enemyKnight)
        val kings = squaresContaining(board, enemyKing)
        val pawns = squaresContaining(board, enemyPawn)
        val attacks = directions.flatMap { case (dr, dc) =>
            var clear = true.B
            (1 to 7).map { distance =>
                val row = square(5, 3).zext + (dr * distance).S(5.W)
                val col = square(2, 0).zext + (dc * distance).S(5.W)
                val inside = row >= 0.S && row < 8.S && col >= 0.S && col < 8.S
                val target = Cat(row.asUInt(2, 0), col.asUInt(2, 0))
                val pawnDirection = if (dr == 0 || dc == 0) false.B
                    else if (dr == -1) io.whiteTurn else !io.whiteTurn
                val nearbyAttack = if (distance == 1)
                    kings(target) || (pawns(target) && pawnDirection)
                    else false.B
                val slider = if (dr == 0 || dc == 0) rooks(target) else bishops(target)
                val attack = inside && clear && (queens(target) || slider || nearbyAttack)
                clear = clear && inside && empty(target)
                attack
            }
        }
        val knightAttacks = knightOffsets.map { case (dr, dc) =>
            val row = square(5, 3).zext + dr.S(5.W)
            val col = square(2, 0).zext + dc.S(5.W)
            val inside = row >= 0.S && row < 8.S && col >= 0.S && col < 8.S
            inside && knights(Cat(row.asUInt(2, 0), col.asUInt(2, 0)))
        }
        (attacks ++ knightAttacks).reduce(_ || _)
    }

    val kingSquares = squaresContaining(io.board, ownKing)
    val kingPresent = kingSquares.orR
    val kingSquare = PriorityEncoder(kingSquares)
    io.inCheck := kingPresent && kingAttacked(io.board, kingSquare)

    val sIdle :: sStage :: sSource :: sGenerate :: sTest :: sCastleEnd :: sValid :: sFinished :: Nil = Enum(8)
    val state = RegInit(sIdle)

    // Reuse the king-safety circuit for both steps of a castle. First test
    // the king on the crossing square; then test the final king and rook.
    val candidate = new ChessMove(fromSquare, toSquare, movingPiece, io.board(toRow)(toCol))
    val crossing = candidate.castle && state === sTest
    val trialTo = Mux(crossing, Cat(fromRow, Mux(toCol === 6.U, 5.U(3.W), 3.U(3.W))), toSquare)
    val trial = new ChessMove(fromSquare, trialTo, movingPiece, io.board(trialTo(5, 3))(trialTo(2, 0)))
    val afterMove = WireDefault(io.board)
    trial.play(afterMove)
    val kingAfterMove = Mux(movingPiece === ownKing, trialTo, kingSquare)
    val safe = kingPresent && !kingAttacked(afterMove, kingAfterMove) && !(crossing && io.inCheck)

    // The public cursor is still an inclusive lower bound on (from << 6 | to).
    // Selecting the lowest remaining bit retains the order used by minimax and
    // lets the controller validate a human move starting at that exact cursor.
    def atOrAbove(square: UInt): UInt = (~0.U(64.W) << square)(63, 0)

    val remainingSources = RegInit(0.U(64.W))
    val firstTarget = RegInit(0.U(6.W))
    val move = Cat(fromSquare, toSquare)
    val listing = io.search.map(_.list).getOrElse(false.B)
    val stage = RegInit(MoveStage.all)
    val probing = stage === MoveStage.firstHint || stage === MoveStage.secondHint
    val hints = WireDefault(VecInit(Seq.fill(2)(0.U(14.W)))) // valid, knight, from, to
    val bookmark = WireDefault(0.U.asTypeOf(new MoveBookmark))
    val filteredSources = WireDefault(ownSquares)
    val improvingTargets = WireDefault(0.U(64.W))
    io.search.foreach { ctl =>
        val saved = Mem(searchDepth + 1, new MoveBookmark)
        bookmark := saved(ctl.ply)
        when(listing && io.moveValid) {
            val next = Wire(new MoveBookmark)
            next.stage := stage
            next.from := fromSquare
            next.sources := remainingSources
            next.targets := remainingTargets & (remainingTargets - 1.U)
            saved.write(ctl.ply, next)
        }
        val recent = RegInit(VecInit(Seq.fill(searchDepth + 1)(VecInit(Seq.fill(2)(0.U(14.W))))))
        hints := recent(ctl.ply)
        when(ctl.start) {
            for (pair <- recent; hint <- pair) hint := 0.U
        }.elsewhen(ctl.cutoff && hints(0) =/= Cat(true.B, ctl.cutoffMove)) {
            recent(ctl.ply)(1) := hints(0)
            recent(ctl.ply)(0) := Cat(true.B, ctl.cutoffMove)
        }
        val filter = Module(new SearchSourceFilter)
        filter.io.board := io.board
        filter.io.white := io.whiteTurn
        filter.io.ep := io.history.epTarget
        filter.io.stage := stage
        filteredSources := filter.io.sources
        ctl.pawnReply := filter.io.pawnReply && !io.inCheck

        // Both colors use the evaluator's tables viewed from their own side.
        val canonicalFrom = Mux(io.whiteTurn, fromSquare, fromSquare ^ 56.U)
        val kind = Mux(io.whiteTurn, movingPiece, movingPiece - 6.U)
        val masks = PieceSquareTables.byPiece.flatMap { rows =>
            val values = rows.flatten
            values.map(v => values.zipWithIndex.foldLeft(BigInt(0)) { case (bits,(score,i)) =>
                if (score - v >= 15) bits.setBit(i) else bits
            }.U(64.W))
        }
        val mask = VecInit(masks)(Cat((kind - 1.U)(2,0), canonicalFrom))
        improvingTargets := Mux(io.whiteTurn, mask, Cat((0 until 8).map(r => mask(r*8+7,r*8))))
    }
    val hint = Mux(stage === MoveStage.secondHint, hints(1), hints(0))
    val isPromotion = candidate.promotes
    def tried(knight: Boolean) = listing && stage =/= MoveStage.all &&
        hints.map(_ === Cat(true.B, knight.B, move)).reduce(_ || _)
    val queenTried = tried(false)
    val knightTried = tried(true)
    val duplicate = !probing && queenTried && (!isPromotion || knightTried)
    io.search.foreach { ctl =>
        ctl.knightFirst := Mux(probing, hint(12), isPromotion && queenTried)
        ctl.allowKnightAfter := !probing && !queenTried && !knightTried
    }
    val enemyPawns = squaresContaining(io.board, enemyPawn)
    val pawnSpecial = Mux(movingPiece === ownPawn,
        epSquare | Mux(io.whiteTurn, "hff".U(64.W), "hff00000000000000".U(64.W)), 0.U)
    val highCaptures = capturable & ~enemyPawns
    val lowCaptures = (enemyPawns | pawnSpecial) & ~highCaptures
    val quietTargets = ~(highCaptures | lowCaptures)
    val stageMask = MuxLookup(stage, ~0.U(64.W))(Seq(
        MoveStage.firstHint -> UIntToOH(hint(5,0),64), MoveStage.secondHint -> UIntToOH(hint(5,0),64),
        MoveStage.capturePiece -> highCaptures, MoveStage.pawnOrPromotion -> lowCaptures,
        MoveStage.improving -> (quietTargets & improvingTargets),
        MoveStage.remaining -> (quietTargets & ~improvingTargets)))

    def advanceStage(): Unit = {
        when(stage === MoveStage.all || stage === MoveStage.remaining) { state := sFinished }
        .otherwise { stage := stage + 1.U; state := sStage }
    }
    when(!io.request) {
        state := sIdle
    }.otherwise {
        switch(state) {
            is(sIdle) {
                stage := MoveStage.all
                when(listing && io.cursor =/= 0.U) {
                    stage := bookmark.stage
                    fromSquare := bookmark.from
                    remainingSources := bookmark.sources
                    remainingTargets := bookmark.targets
                    state := Mux(bookmark.targets.orR, sTest, sSource)
                    when(bookmark.stage === MoveStage.firstHint || bookmark.stage === MoveStage.secondHint) {
                        stage := bookmark.stage + 1.U
                        state := sStage
                    }
                }.elsewhen(listing) {
                    stage := Mux(io.search.map(_.ply === 0.U).getOrElse(true.B), MoveStage.all, MoveStage.firstHint)
                    state := sStage
                }.otherwise {
                    remainingSources := Mux(io.epOnly, epSources, ownSquares & atOrAbove(io.cursor(11, 6)))
                    state := Mux(io.cursor(12), sFinished, sSource)
                }
            }
            is(sStage) {
                when(probing) {
                    fromSquare := hint(11,6)
                    firstTarget := 0.U
                    when(hint(13) && ownSquares(hint(11,6))) { state := sGenerate }
                    .otherwise { advanceStage() }
                }.otherwise {
                    remainingSources := filteredSources
                    state := sSource
                }
            }
            is(sSource) {
                val nextSource = PriorityEncoder(remainingSources)
                fromSquare := nextSource
                firstTarget := Mux(!listing && nextSource === io.cursor(11, 6), io.cursor(5, 0), 0.U)
                remainingSources := remainingSources & (remainingSources - 1.U)
                when(remainingSources.orR) { state := sGenerate }.otherwise { advanceStage() }
            }
            is(sGenerate) {
                val candidates = Mux(io.epOnly, pawnCaptures & epSquare, targets & atOrAbove(firstTarget) & stageMask)
                remainingTargets := candidates
                state := Mux(candidates.orR, sTest, sSource)
                when(probing && !candidates.orR) { advanceStage() }
            }
            is(sTest, sCastleEnd) {
                when(safe && !duplicate && !(probing && hint(12) && !isPromotion)) {
                    state := Mux(crossing, sCastleEnd, sValid)
                }.otherwise {
                    val rest = remainingTargets & (remainingTargets - 1.U)
                    remainingTargets := rest
                    state := Mux(rest.orR, sTest, sSource)
                    when(probing) { advanceStage() }
                }
            }
            // sValid and sFinished hold their result until request falls.
        }
    }
    io.generatedMove := move
    io.nextCursor := Mux(state === sFinished, 4096.U, move +& 1.U)
    io.moveValid := io.request && state === sValid
    io.moveFinished := io.request && state === sFinished
}
