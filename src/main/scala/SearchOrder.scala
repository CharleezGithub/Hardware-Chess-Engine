import chisel3._
import chisel3.util._

object MoveStage {
  val all = 0.U(3.W)
  val firstHint = 1.U(3.W)
  val secondHint = 2.U(3.W)
  val capturePiece = 3.U(3.W)
  val pawnOrPromotion = 4.U(3.W)
  val improving = 5.U(3.W)
  val remaining = 6.U(3.W)
}

class MoveBookmark extends Bundle {
  val sources = UInt(64.W)
  val targets = UInt(64.W)
  val from = UInt(6.W)
  val stage = UInt(3.W)
}

class SearchMoveControl(depth: Int) extends Bundle {
  val list = Input(Bool())
  val start = Input(Bool())
  val ply = Input(UInt(log2Ceil(depth + 1).W))
  val cutoff = Input(Bool())
  val cutoffMove = Input(UInt(13.W)) // knight promotion bit followed by from/to
  val knightFirst = Output(Bool())
  val allowKnightAfter = Output(Bool())
  val pawnReply = Output(Bool())
}

// Work backwards from destinations to identify the pieces worth scanning.
// All shifts here are fixed wiring. A slider can propagate only through empties.
class SearchSourceFilter extends Module {
  val io = IO(new Bundle {
    val board = Input(Vec(8, Vec(8, UInt(4.W))))
    val white = Input(Bool())
    val stage = Input(UInt(3.W))
    val ep = Input(UInt(6.W))
    val sources = Output(UInt(64.W))
    val pawnReply = Output(Bool())
  })
  def mask(test: UInt => Bool): UInt = VecInit(io.board.flatten.map(test)).asUInt
  val empty = mask(_ === 0.U)
  val enemyPawn = mask(_ === Mux(io.white, 7.U, 1.U))
  val enemyPiece = mask(p => Mux(io.white, p >= 8.U && p <= 11.U, p >= 2.U && p <= 5.U))
  val ownKing = mask(_ === Mux(io.white, 6.U, 12.U))
  val quiet = io.stage === MoveStage.all || io.stage >= MoveStage.improving
  val small = io.stage === MoveStage.all || io.stage === MoveStage.pawnOrPromotion
  val large = io.stage === MoveStage.all || io.stage === MoveStage.capturePiece
  val captures = Mux(small, enemyPawn, 0.U) | Mux(large, enemyPiece, 0.U)
  val dest = captures | Mux(quiet, empty, 0.U)
  val ep = Mux(small && io.ep =/= 0.U, UIntToOH(io.ep, 64), 0.U)
  val pawnCaptures = captures | ep
  val kings = for (r <- 0 until 8; c <- 0 until 8) yield (r,c)
  val directions = for (r <- -1 to 1; c <- -1 to 1 if r != 0 || c != 0) yield (r,c)
  val knights = for (r <- -2 to 2; c <- -2 to 2 if r.abs + c.abs == 3) yield (r,c)
  def inside(r: Int, c: Int): Boolean = r >= 0 && r < 8 && c >= 0 && c < 8
  def at(bits: UInt, r: Int, c: Int): Bool = if (inside(r,c)) bits(8*r+c) else false.B
  def ray(r: Int, c: Int, dr: Int, dc: Int): Bool =
    if (!inside(r,c)) false.B else dest(8*r+c) || (empty(8*r+c) && ray(r+dr,c+dc,dr,dc))
  val freePawn = Wire(Vec(64, Bool()))
  io.sources := VecInit(kings.map { case (r,c) =>
    val p = io.board(r)(c)
    def own(kind: Int): Bool = p === Mux(io.white, kind.U, (kind+6).U)
    def adjacent(offsets: Seq[(Int,Int)]) =
      offsets.map { case (dr,dc) => at(dest,r+dr,c+dc) }.reduce(_ || _)
    def rays(diagonal: Boolean) = directions.filter { case (dr,dc) =>
      (dr != 0 && dc != 0) == diagonal
    }.map { case (dr,dc) => ray(r+dr,c+dc,dr,dc) }.reduce(_ || _)
    val push = Mux(io.white, at(empty,r-1,c), at(empty,r+1,c))
    def pawnTakes(dr: Int) = at(pawnCaptures,r+dr,c-1) || at(pawnCaptures,r+dr,c+1)
    val promotionRank = Mux(io.white, (r == 1).B, (r == 6).B)
    val pawn = own(1) && ((push && (quiet || (small && promotionRank))) ||
      Mux(io.white, pawnTakes(-1), pawnTakes(1)))
    val kingLines = kings.collect { case (kr,kc) if kr == r || kc == c ||
      (kr-r).abs == (kc-c).abs => ownKing(8*kr+kc) }.reduce(_ || _)
    freePawn(8*r+c) := own(1) && push && !kingLines
    pawn || ((own(2) || own(5)) && rays(true)) || ((own(4) || own(5)) && rays(false)) ||
      (own(3) && adjacent(knights)) || (own(6) && (quiet || adjacent(directions)))
  }).asUInt
  // One extra condition, checked by the caller: the side must be out of check.
  io.pawnReply := freePawn.asUInt.orR && ownKing.orR
}
