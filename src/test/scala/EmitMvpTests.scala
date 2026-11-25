import chisel3.stage.ChiselStage

// One elaboration batch; all execution afterward uses native Icarus simulation.
object EmitMvpTests extends App {
    (new ChiselStage).emitVerilog(new Top(), Array("--target-dir", "generated/fpga"))
    (new ChiselStage).emitVerilog(new Top(1000000, 100000, maxDepth = 4), Array("--target-dir", "generated/sim"))
    // UART and GUI regressions exercise full games, using a short search per turn.
    (new ChiselStage).emitVerilog(new Top(1000000, 100000, maxDepth = 1), Array("--target-dir", "generated/sim_test"))
    (new ChiselStage).emitVerilog(new KingPawnSearchHarness(1), Array("--target-dir", "generated/search1"))
    (new ChiselStage).emitVerilog(new KingPawnSearchHarness(2), Array("--target-dir", "generated/search2"))
    (new ChiselStage).emitVerilog(new KingPawnSearchHarness(2, enablePruning = false), Array("--target-dir", "generated/search2_plain"))
    (new ChiselStage).emitVerilog(new MoveGenerator, Array("--target-dir", "generated/moves"))
}
