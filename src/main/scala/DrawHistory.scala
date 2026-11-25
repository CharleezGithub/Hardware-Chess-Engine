import chisel3._
import chisel3.util._

// The game occupies slots 0..halfMoves. Search appends one slot per ply, so
// exploring a sibling can overwrite its predecessor without touching the game.
class DrawHistory(maxDepth: Int) extends Module {
    val slots = 101 + maxDepth
    val io = IO(new Bundle {
        val record = Input(Bool())
        val index = Input(UInt(log2Ceil(slots).W))
        val halfMoves = Input(UInt(7.W))
        val board = Input(Vec(8, Vec(8, UInt(4.W))))
        val castling = Input(UInt(4.W))
        val epAdjacent = Input(Bool())
        val epOnly = Output(Bool())
        val moveValid = Input(Bool())
        val moveFinished = Input(Bool())
        val done = Output(Bool())
        val draw = Output(Bool())
    })

    // A legal en passant capture exists only immediately after a pawn move.
    // This first position in a reversible sequence cannot recur with that
    // right. Exclude it, but count a double push when en passant was illegal.
    val position = Cat(io.castling, io.board.asUInt)
    val positions = SyncReadMem(slots, UInt(261.W))
    val idle :: probe :: releaseProbe :: read :: compare :: Nil = Enum(5)
    val state = RegInit(idle)
    val distance = Reg(UInt(7.W))
    val seenOnce = Reg(Bool())
    val prior = positions.read(io.index - distance, state === read)
    val matches = prior === Cat(false.B, position)
    io.epOnly := state === probe
    io.done := false.B
    io.draw := false.B

    val write = (state === idle && io.record && !io.epAdjacent) ||
        (state === probe && (io.moveValid || io.moveFinished))
    when(write) {
        positions.write(io.index, Cat(state === probe && io.moveValid, position))
        when(state === probe) {
            state := releaseProbe // Drop the generator request before normal play resumes.
        }.elsewhen(io.halfMoves >= 100.U) {
            io.done := true.B
            io.draw := true.B
            state := idle
        }.elsewhen(io.halfMoves >= 8.U) {
            // The same side can return to a position after at least four plies.
            // Checking only even distances also compares the side to move.
            distance := 4.U
            seenOnce := false.B
            state := read
        }.otherwise {
            io.done := true.B
            state := idle
        }
    }.elsewhen(state === idle && io.record) {
        state := probe
    }.elsewhen(state === releaseProbe) {
        io.done := true.B
        state := idle
    }.elsewhen(state === read) {
        state := compare
    }.elsewhen(state === compare) {
        when((seenOnce && matches) || distance + 2.U > io.halfMoves) {
            io.draw := seenOnce && matches
            io.done := true.B
            state := idle
        }.otherwise {
            seenOnce := seenOnce || matches
            distance := distance + 2.U
            state := read
        }
    }
}
