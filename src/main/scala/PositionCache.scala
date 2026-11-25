import chisel3._
import chisel3.util._

// Direct-mapped transposition table. The index only selects a slot; the
// complete position and remaining depth must match before a score is used.
class PositionCache(maxDepth: Int) extends Module {
  private val slots = 2048
  private val depthBits = log2Ceil(maxDepth + 1)
  val io = IO(new Bundle {
    val board = Input(Vec(8, Vec(8, UInt(4.W))))
    val history = Input(new MoveHistory)
    val white = Input(Bool())
    val remaining = Input(UInt(depthBits.W))
    val probe = Input(Bool())
    val store = Input(Bool())
    val alpha = Input(SInt(32.W))
    val beta = Input(SInt(32.W))
    val score = Input(SInt(32.W))
    val ready = Output(Bool())
    val hit = Output(Bool())
    val result = Output(SInt(32.W))
  })
  val key = Cat(io.history.asUInt, io.white, io.board.asUInt)
  private val keyWidth = key.getWidth
  class Entry extends Bundle {
    val key = UInt(keyWidth.W)
    val depth = UInt(depthBits.W)
    val score = SInt(18.W) // Evaluation and mate scores fit in this range.
    val bound = UInt(2.W) // Empty, exact, lower, upper
  }
  val ram = SyncReadMem(slots, new Entry)
  // A fixed binary hash mixes changes anywhere on the board into 11 bits.
  val random = new scala.util.Random(2026)
  val bits = key.asBools.map(b => Mux(b, random.nextInt(slots).U(11.W), 0.U(11.W)))
  val index = VecInit(bits).reduceTree(_ ^ _)
  val clearing = RegInit(true.B)
  val clearAddress = RegInit(0.U(11.W))
  io.ready := !clearing
  when(clearing) {
    clearAddress := clearAddress + 1.U
    when(clearAddress.andR) { clearing := false.B }
  }
  val entry = Wire(new Entry)
  entry.key := key
  entry.depth := io.remaining
  entry.score := io.score
  entry.bound := Mux(io.score <= io.alpha, 3.U, Mux(io.score >= io.beta, 2.U, 1.U))
  when(clearing || io.store) {
    ram.write(Mux(clearing, clearAddress, index), Mux(clearing, 0.U.asTypeOf(new Entry), entry))
  }
  val found = ram.read(index, io.probe && !clearing)
  io.result := found.score
  io.hit := found.depth === io.remaining && found.key === key &&
    (found.bound === 1.U || (found.bound === 2.U && found.score >= io.beta) ||
      (found.bound === 3.U && found.score <= io.alpha))
  // With a fixed search depth, equal remaining depth also means equal ply.
  // Mate scores therefore have the same distance from the root on a hit.
}
