"""Generate native UART test and interactive benches for the exact Top RTL."""
from pathlib import Path

COMMON = r'''
`timescale 1ns/1ps
module uart_test;
  reg clock = 0;
  always #5 clock = ~clock;
  reg reset = 1, rx = 1;
  wire tx;
  wire [15:0] led;
  reg [4:0] buttons = 0;
  reg [7:0] response [0:32];
  reg [7:0] saved [0:31];
  integer n;
  Top dut(.clock(clock), .reset(reset), .io_rx(rx), .io_tx(tx), .io_led(led), .io_buttons(buttons));
  task tick; begin @(posedge clock); #1; end endtask
  task send_byte(input [7:0] value);
    integer bit_number;
    begin
      @(negedge clock); rx = 0;
      repeat(10) @(negedge clock);
      for(bit_number = 0; bit_number < 8; bit_number = bit_number + 1) begin
        rx = value[bit_number];
        repeat(10) @(negedge clock);
      end
      rx = 1;
      repeat(10) @(negedge clock);
    end
  endtask
  task receive_byte(output [7:0] value);
    integer bit_number;
    begin
      @(negedge tx);
      repeat(15) tick;
      for(bit_number = 0; bit_number < 8; bit_number = bit_number + 1) begin
        value[bit_number] = tx;
        repeat(10) tick;
      end
      if(tx !== 1) $fatal(1, "UART stop bit missing");
    end
  endtask
  task exchange_raw(input [7:0] header, command, from_square, to_square, check);
    integer index;
    begin
      fork
        begin
          send_byte(header); send_byte(command); send_byte(from_square);
          send_byte(to_square); send_byte(check);
        end
        begin
          for(index = 0; index < 33; index = index + 1) receive_byte(response[index]);
        end
      join
    end
  endtask
  task exchange(input [7:0] command, from_square, to_square, corrupt);
    begin exchange_raw(8'hFF, command, from_square, to_square,
      command ^ from_square ^ to_square ^ corrupt); end
  endtask
  function [3:0] piece(input integer square);
    begin
      if(square % 2 == 0) piece = response[square / 2] >> 4;
      else piece = response[square / 2] & 15;
    end
  endfunction
  task expect_status(input [7:0] status);
    begin if(response[32] !== status) $fatal(1, "Status %0d, expected %0d", response[32], status); end
  endtask
  task save_board;
    begin for(n = 0; n < 32; n = n + 1) saved[n] = response[n]; end
  endtask
  task unchanged;
    begin for(n = 0; n < 32; n = n + 1)
      if(saved[n] !== response[n]) $fatal(1, "Rejected move changed board"); end
  endtask
'''


def fixture(pieces):
    # Simulation-only setup of endgames. Normal play is tested from hardware reset.
    return "\n@(negedge clock);\n" + "\n".join(
        f"dut.game.board_{n // 8}_{n % 8} = 16'd{pieces.get(n, 0)};" for n in range(64))


def generate():
    checks = r'''
  initial begin #500000000; $fatal(1, "UART/game test timed out"); end
  initial begin
    repeat(4) tick;
    @(negedge clock); reset = 0;
    exchange(1, 0, 0, 0); expect_status(0);
    if(piece(4) != 12 || piece(60) != 6) $fatal(1, "Initial kings missing");
    for(n = 8; n < 16; n = n + 1) if(piece(n) != 7) $fatal(1, "Initial black pawns missing");
    for(n = 48; n < 56; n = n + 1) if(piece(n) != 1) $fatal(1, "Initial white pawns missing");
    if(piece(0) != 10 || piece(1) != 9 || piece(2) != 8 || piece(3) != 11 ||
       piece(56) != 4 || piece(57) != 3 || piece(58) != 2 || piece(59) != 5)
      $fatal(1, "Full starting position missing");
    save_board;
    exchange(3, 58, 23, 0); expect_status(5); unchanged; // Blocked bishop.
    exchange(3, 56, 40, 0); expect_status(5); unchanged; // Blocked rook.
    exchange(3, 57, 42, 0); expect_status(0); // Knight jumps b1-c3.
    if(piece(57) != 0 || piece(42) != 3) $fatal(1, "Knight move not applied");
    exchange(1, 0, 0, 0); save_board;
    exchange(3, 60, 44, 0); expect_status(5); unchanged; // King two squares.
    exchange(3, 12, 20, 0); expect_status(5); unchanged; // Wrong color.
    exchange(3, 60, 51, 0); expect_status(5); unchanged; // Friendly capture.
    exchange(3, 255, 0, 0); expect_status(5); unchanged;
    exchange(3, 52, 100, 0); expect_status(5); unchanged; // Knight flag on e2e4.
    exchange(3, 52, 36, 1); expect_status(6); unchanged; // Bad checksum.
    exchange(99, 0, 0, 0); expect_status(6); unchanged;
    // A truncated packet times out and the next header resynchronizes.
    send_byte(8'hFF); send_byte(3); repeat(100020) tick;
    exchange(2, 0, 0, 0); expect_status(0); unchanged;
    exchange(3, 52, 36, 0); expect_status(0); // e2e4 + engine reply.
    if(piece(52) != 0 || piece(36) != 1) $fatal(1, "Human move not applied");
    save_board;
    exchange(3, 52, 36, 0); expect_status(5); unchanged;
    exchange(3, 54, 38, 0); expect_status(0); // g2g4 + another reply.
    if(piece(54) != 0 || piece(38) != 1) $fatal(1, "Second turn failed");
    $display("PASS UART frames, recovery, illegal moves and consecutive engine turns");
    exchange(1, 0, 0, 0);
'''
    checks += fixture({63: 6, 7: 12, 8: 1}) + r'''
    exchange(3, 8, 0, 0); expect_status(0);
    if(piece(0) != 5 || piece(8) != 0) $fatal(1, "Human promotion failed");
    exchange(1, 0, 0, 0);
'''
    checks += fixture({63: 6, 7: 12, 48: 7}) + r'''
    exchange(3, 63, 62, 0); expect_status(0);
    if(piece(56) != 11 || piece(48) != 0) $fatal(1, "Engine promotion failed");
    $display("PASS human and engine promotion over UART");
    exchange(1, 0, 0, 0);
'''
    checks += fixture({4: 4, 8: 1, 10: 12, 12: 6, 45: 2}) + r'''
    exchange(3, 8, 64, 0); expect_status(2); // a7a8n#
    if(piece(0) != 3) $fatal(1, "Knight promotion lost over UART");
    exchange(1, 0, 0, 0);
'''
    checks += fixture({60: 10, 48: 7, 41: 6, 52: 12, 21: 8}) + r'''
    exchange(3, 41, 50, 0); expect_status(3); // Kc2 a1=N#
    if(piece(56) != 9) $fatal(1, "Engine failed to commit knight promotion");
    exchange(1, 0, 0, 0);
'''
    checks += fixture({0: 12, 17: 5, 18: 6}) + r'''
    dut.game.halfMoves = 99; // Qb7# on the hundredth half-move.
    exchange(3, 17, 9, 0); expect_status(2);
    save_board;
    exchange(3, 9, 17, 0); expect_status(2); unchanged;
    exchange(1, 0, 0, 0);
'''
    checks += fixture({56: 6, 42: 11, 50: 12}) + r'''
    exchange(3, 56, 48, 0); expect_status(3);
    exchange(1, 0, 0, 0);
'''
    checks += fixture({0: 12, 25: 5, 18: 6}) + r'''
    exchange(3, 25, 17, 0); expect_status(4);
    exchange(1, 0, 0, 0);
'''
    checks += fixture({63: 6, 7: 12}) + r'''
    exchange(3, 63, 62, 0); expect_status(4);
    exchange(1, 0, 0, 0); expect_status(0);
    if(piece(52) != 1 || piece(12) != 7) $fatal(1, "New game failed");
    $display("PASS both winners, stalemate, bare kings and new game");
    exchange(1, 1, 0, 0); expect_status(1); // Human Black; White has already moved.
    if(piece(57) == 3 && piece(62) == 3 && response[24] == 8'h11 &&
       response[25] == 8'h11 && response[26] == 8'h11 && response[27] == 8'h11)
      $fatal(1,"Engine did not open for White");
    save_board;
    exchange(3, 60, 52, 0); expect_status(5); unchanged;
    exchange(3, 12, 28, 0); expect_status(1);
    exchange(2, 0, 0, 0); expect_status(1);
    exchange(1, 0, 0, 0); expect_status(0);
'''
    checks += fixture({60: 6, 63: 4, 0: 12}) + r'''
    exchange(3, 60, 62, 0); expect_status(0); // e1g1 also moves the rook.
    if(piece(62)!=6 || piece(61)!=4 || piece(63)!=0 || piece(60)!=0 ||
       dut.game.history_castling[3:2]!=0) $fatal(1,"Castle not committed");
    exchange(1, 0, 0, 0);
'''
    checks += fixture({60: 6, 63: 4, 0: 12}) + r'''
    exchange(3, 63, 62, 0); expect_status(0);
    exchange(3, 62, 63, 0); expect_status(0);
    exchange(3, 60, 62, 0); expect_status(5); // Returning the rook never restores its right.
    exchange(1, 0, 0, 0);
'''
    checks += fixture({60: 6, 7: 12, 50: 1, 33: 7}) + r'''
    exchange(3, 50, 34, 0); expect_status(0); // c2c4, engine b4xc3 en passant.
    if(piece(34)!=0 || piece(33)!=0 || piece(42)!=7 || dut.game.history_epTarget!=0)
      $fatal(1,"Engine en passant not committed");
    exchange(1, 0, 0, 0);
    exchange(4, 63, 4, 0); expect_status(0);
    if(dut.game.history_castling!=0) $fatal(1,"Edited board retained castling history");
    $display("PASS side selection, castling, en passant, and history reset");
'''
    checks += fixture({7: 12, 13: 6, 37: 2, 56: 3}) + r'''
    exchange(4, 56, 3, 0); // Seed the edited position with White to play.
    // Black's only legal reply alternates Kh7/Kh8.
    exchange(3, 56, 41, 0); expect_status(0);
    exchange(3, 41, 56, 0); expect_status(0);
    exchange(3, 56, 41, 0); expect_status(0);
    exchange(3, 41, 56, 0); expect_status(4);
    if(piece(7)!=12 || piece(56)!=3) $fatal(1, "Threefold occurred on the wrong ply");
    exchange(2, 0, 0, 0); expect_status(4);
    exchange(1, 0, 0, 0);
'''
    checks += fixture({7: 12, 13: 6, 37: 2, 56: 3}) + r'''
    dut.game.halfMoves = 99;
    exchange(3, 56, 41, 0); expect_status(4);
    if(piece(7)!=12 || piece(41)!=3) $fatal(1, "Engine played past fifty moves");
    exchange(1, 0, 0, 0);
'''
    checks += fixture({60: 6, 7: 12, 50: 1}) + r'''
    dut.game.halfMoves = 99;
    exchange(3, 50, 42, 0); expect_status(0);
    if(dut.game.halfMoves!=1) $fatal(1, "Pawn move did not reset half-move clock");
    $display("PASS threefold, fifty moves, pawn reset and mate precedence");
    $display("ALL UART GAME CHECKS PASSED");
    $finish;
  end
endmodule
'''
    interactive = r'''
  integer count, header, command, from_square, to_square, checksum;
  initial begin
    repeat(4) tick;
    @(negedge clock); reset = 0;
    forever begin
      count = $fscanf(32'h80000000, "%h %h %h %h %h", header, command, from_square, to_square, checksum);
      if(count != 5) $finish;
      exchange_raw(header, command, from_square, to_square, checksum);
      $write("FRAME ");
      for(n = 0; n < 33; n = n + 1) $write("%02x", response[n]);
      $write("\n");
      $fflush(32'h80000001);
    end
  end
endmodule
'''
    Path("generated/sim/uart_test.sv").write_text(COMMON + checks)
    Path("generated/sim/interactive.sv").write_text(COMMON + interactive)


if __name__ == "__main__":
    generate()
