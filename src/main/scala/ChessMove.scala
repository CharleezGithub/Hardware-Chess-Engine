import chisel3._
import chisel3.util._

// Special moves available because of earlier play.
class MoveHistory extends Bundle {
    // Bits 0..3 belong to the original rooks on a8, h8, a1, h1.
    val castling = UInt(4.W)
    val epTarget = UInt(6.W) // Zero means none; en passant never lands on a8.
}

object MoveHistory {
    def initial: MoveHistory = {
        val history = Wire(new MoveHistory)
        history.castling := 15.U
        history.epTarget := 0.U
        history
    }
}

// Apply or undo an already legal move. captured is the original destination piece.
class ChessMove(val from: UInt, val to: UInt, val piece: UInt, val captured: UInt) {
    private val row = from(5, 3)
    private val col = from(2, 0)
    private val destRow = to(5, 3)
    private val destCol = to(2, 0)
    private val pawn = piece === pieces.white_pawn || piece === pieces.black_pawn
    private val king = piece === pieces.white_king || piece === pieces.black_king
    val castle = king && col === 4.U && (destCol === 2.U || destCol === 6.U)
    val enPassant = pawn && col =/= destCol && captured === 0.U
    val promotes = pawn && (destRow === 0.U || destRow === 7.U)

    def nextHalfMoves(previous: UInt): UInt = Mux(pawn || captured =/= 0.U, 0.U, previous + 1.U)

    def nextHistory(previous: MoveHistory): MoveHistory = {
        val next = Wire(new MoveHistory)
        val doublePush = pawn && ((row === 6.U && destRow === 4.U) ||
            (row === 1.U && destRow === 3.U))
        next.epTarget := Mux(doublePush, Cat(Mux(piece === pieces.white_pawn, 5.U(3.W), 2.U(3.W)), col), 0.U)
        next.castling := VecInit(Seq(0, 7, 56, 63).zipWithIndex.map { case (corner, bit) =>
            val ownKing = if (corner < 8) pieces.black_king else pieces.white_king
            previous.castling(bit) && piece =/= ownKing && from =/= corner.U && to =/= corner.U
        }).asUInt
        next
    }

    private def castleRook(board: Vec[Vec[UInt]], undo: Boolean): Unit = {
        for (rank <- Seq(0, 7); (corner, landing, kingFile) <- Seq((0, 3, 2), (7, 5, 6))) {
            when(castle && row === rank.U && destCol === kingFile.U) {
                board(rank)(if (undo) landing else corner) := 0.U
                board(rank)(if (undo) corner else landing) :=
                    (if (rank == 0) pieces.black_rook else pieces.white_rook)
            }
        }
    }

    def play(board: Vec[Vec[UInt]], knight: Bool = false.B): Unit = {
        board(row)(col) := 0.U
        val promoted = Mux(piece === pieces.white_pawn,
            Mux(knight, pieces.white_knight, pieces.white_queen),
            Mux(knight, pieces.black_knight, pieces.black_queen))
        board(destRow)(destCol) := Mux(promotes, promoted, piece)
        when(enPassant) { board(row)(destCol) := 0.U }
        castleRook(board, undo = false)
    }

    def undo(board: Vec[Vec[UInt]]): Unit = {
        board(row)(col) := piece
        board(destRow)(destCol) := captured
        when(enPassant) {
            board(row)(destCol) := Mux(piece === pieces.white_pawn, pieces.black_pawn, pieces.white_pawn)
        }
        castleRook(board, undo = true)
    }
}
