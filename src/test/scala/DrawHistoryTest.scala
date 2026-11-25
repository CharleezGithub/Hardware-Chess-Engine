import chisel3._
import chiseltest._
import org.scalatest.flatspec.AnyFlatSpec

class DrawHistoryTest extends AnyFlatSpec with ChiselScalatestTester {
    "Repetition" should "distinguish lost castling rights and legally usable en passant" in {
        test(new DrawHistory(6)) { dut =>
            for (square <- dut.io.board.flatten) square.poke(0.U)
            // Return to the first board every four plies. All intervening boards are unique.
            def record(ply: Int, castling: Int = 0, epAdjacent: Boolean = false,
                       epLegal: Boolean = false): Boolean = {
                dut.io.record.poke(true.B)
                dut.io.index.poke(ply.U)
                dut.io.halfMoves.poke(ply.U)
                dut.io.board(0)(0).poke((if (ply % 4 == 0) 0 else ply).U)
                dut.io.castling.poke(castling.U)
                dut.io.epAdjacent.poke(epAdjacent.B)
                dut.io.moveValid.poke(false.B)
                dut.io.moveFinished.poke(false.B)
                if (epAdjacent) {
                    dut.clock.step()
                    dut.io.epOnly.expect(true.B)
                    dut.io.moveValid.poke(epLegal.B)
                    dut.io.moveFinished.poke((!epLegal).B)
                    dut.clock.step()
                    dut.io.epOnly.expect(false.B)
                }
                while (!dut.io.done.peek().litToBoolean) dut.clock.step()
                val draw = dut.io.draw.peek().litToBoolean
                dut.clock.step()
                draw
            }

            for ((right, adjacent, legal, firstDraw) <- Seq(
                (0, false, false, 8), (8, false, false, 12),
                (0, true, true, 12), (0, true, false, 8))) {
                assert(!record(0, right, adjacent, legal))
                for (ply <- 1 to firstDraw) {
                    assert(record(ply) == (ply == firstDraw), s"Unexpected draw at ply $ply")
                }
            }
        }
    }
}
