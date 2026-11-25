"""Compare native RTL move enumeration with a small independent chess oracle."""
from pathlib import Path
import random


def color(piece):
    return 1 <= piece <= 6


def reaches(board, source, target, attack=False):
    piece = board[source]
    row, col = divmod(source, 8)
    tr, tc = divmod(target, 8)
    dr, dc = tr - row, tc - col
    if source == target or piece == 0:
        return False
    kind = piece if color(piece) else piece - 6
    if kind == 6:
        return max(abs(dr), abs(dc)) == 1
    if kind == 1:
        direction = -1 if color(piece) else 1
        if attack:
            return dr == direction and abs(dc) == 1
        if dc == 0 and board[target] == 0:
            return dr == direction or (row == (6 if color(piece) else 1) and
                dr == 2 * direction and board[source + direction * 8] == 0)
        return dr == direction and abs(dc) == 1 and board[target] != 0
    if kind == 3:
        return sorted((abs(dr), abs(dc))) == [1, 2]
    straight, diagonal = dr == 0 or dc == 0, abs(dr) == abs(dc)
    if (kind == 5 and (straight or diagonal) or
            kind == 4 and straight or kind == 2 and diagonal):
        rs, cs = (dr > 0) - (dr < 0), (dc > 0) - (dc < 0)
        return all(board[(row + step * rs) * 8 + col + step * cs] == 0
                   for step in range(1, max(abs(dr), abs(dc))))
    return False


def checked(board, white):
    king = board.index(6 if white else 12)
    return any(piece and color(piece) != white and reaches(board, source, king, True)
               for source, piece in enumerate(board))


def legal_moves(board, white):
    result = []
    for source, piece in enumerate(board):
        if not piece or color(piece) != white:
            continue
        for target, victim in enumerate(board):
            if victim and (color(victim) == white or victim in (6, 12)):
                continue
            if not reaches(board, source, target):
                continue
            trial = board.copy()
            trial[source], trial[target] = 0, piece
            if not checked(trial, white):
                result.append((source << 6) | target)
    return result


def generate():
    connections = [".clock(clock)", ".reset(reset)", ".io_request(request)",
        ".io_epOnly(ep_only)", ".io_history_epTarget(ep)", ".io_history_castling(rights)",
        ".io_whiteTurn(white)", ".io_cursor(cursor)", ".io_moveValid(valid)",
        ".io_moveFinished(finished)", ".io_generatedMove(move)",
        ".io_nextCursor(next_cursor)", ".io_inCheck(in_check)"]
    connections += [f".io_board_{n // 8}_{n % 8}(board[{n}])" for n in range(64)]
    text = r'''
`timescale 1ns/1ps
module move_test;
reg clock=0, reset=1, request=0, white=1, ep_only=0;
reg [5:0] ep=0;
reg [3:0] rights=0;
always #5 clock=~clock;
reg [3:0] board[0:63];
reg [12:0] cursor=0;
wire valid, finished, in_check;
wire [11:0] move;
wire [12:0] next_cursor;
integer n, cycles;
MoveGenerator dut(CONNECTIONS);
task tick; begin @(posedge clock); #1; end endtask
task ask;
begin
  @(negedge clock); request=1;
  cycles=0; tick;
  while (!valid && !finished && cycles<4200) begin tick; cycles=cycles+1; end
  if(cycles>=4200) $fatal(1,"Move generator timed out");
end
endtask
task release_request;
begin @(negedge clock); request=0; tick; end
endtask
initial begin
for(n=0;n<64;n=n+1) board[n]=0;
repeat(3) tick;
@(negedge clock); reset=0;
'''.replace("CONNECTIONS", ",\n".join(connections))
    fixtures = [{56: 6, 51: 1, 7: 12, 42: 7, 44: 7},
                {60: 6, 0: 12, 4: 11, 52: 1, 43: 7},
                {0: 12, 9: 5, 18: 6}, {0: 12, 17: 5, 18: 6},
                {63: 6, 7: 12, 8: 1, 1: 11}, {63: 6, 7: 12, 48: 7, 57: 5}]
    # Full opening, blocked sliders, pins, discovered checks, knight checks,
    # and edge squares. Mirror every fixture to cover both colors equally.
    opening = [10, 9, 8, 11, 12, 8, 9, 10] + [7] * 8 + [0] * 32 + [1] * 8 + [4, 3, 2, 5, 6, 2, 3, 4]
    assert len(legal_moves(opening, True)) == len(legal_moves(opening, False)) == 20

    # The controller can start at an arbitrary encoded move when validating a
    # human move. Check exact, between-move, source-boundary and end cursors.
    after_e4 = opening.copy()
    after_e4[52], after_e4[36] = 0, 1
    black_moves = legal_moves(after_e4, False)
    text += "\n".join(f"board[{n}]=4'd{piece};" for n, piece in enumerate(after_e4))
    text += "\nwhite=0;\n"
    for cursor in (0, 80, 81, 127, 511, 4095, 4096, 8191):
        text += f"release_request; cursor=13'd{cursor}; ask;\n"
        expected = next((move for move in black_moves if move >= cursor), None)
        if expected is None:
            text += f'if(valid || !finished || next_cursor!==4096) $fatal(1,"Expected end for cursor {cursor}");\n'
        else:
            text += f'''if(!valid || finished || move!==12'd{expected} || next_cursor!==13'd{expected + 1})
  $fatal(1,"Cursor {cursor} returned %0d, expected {expected}",move);
'''
        if cursor == 0:
            # The old scanner spent 64 clocks on the blocked a8 rook before
            # reaching the b8 knight. A whole square scan would be a regression.
            text += '''if(cycles>=64) $fatal(1,"First black reply after e4 took %0d scan clocks",cycles);
$display("PASS first black reply after e4 in %0d scan clocks",cycles);
'''
    fixtures += [dict(enumerate(opening)),
        {60: 6, 4: 12, 35: 4, 19: 1, 37: 7, 33: 7, 51: 1},
        {60: 6, 4: 12, 35: 2, 17: 1, 21: 7, 49: 7, 53: 1},
        {60: 6, 4: 12, 35: 3, 18: 1, 20: 7, 25: 7, 29: 1},
        {60: 6, 0: 12, 4: 10, 52: 4},
        {63: 6, 0: 12, 9: 8, 54: 2},
        {60: 6, 0: 12, 43: 9, 52: 4},
        {56: 6, 7: 12, 63: 3, 8: 9},
        {60: 6, 4: 12, 35: 3, 34: 1, 36: 1, 27: 1, 43: 1}]
    rng = random.Random(7301)
    for _ in range(24):
        cells = rng.sample(range(64), 12)
        # Nonadjacent kings; arbitrary supported pieces exercise blockers/pins.
        if max(abs(cells[0] // 8 - cells[1] // 8), abs(cells[0] % 8 - cells[1] % 8)) > 1:
            fixtures.append(dict(zip(cells, [6, 12, 1, 7, 2, 8, 3, 9, 4, 10, 5, 11])))
    fixtures += [{63 - n: (p + 6 if color(p) else p - 6) if p else 0
                  for n, p in occupied.items()} for occupied in fixtures.copy()]
    for case, occupied in enumerate(fixtures):
        board = [occupied.get(n, 0) for n in range(64)]
        for white in (True, False):
            text += "release_request;\n@(negedge clock);\n"
            text += "\n".join(f"board[{n}]=4'd{piece};" for n, piece in enumerate(board))
            text += f"\nwhite={int(white)}; cursor=0;\n"
            for expected in legal_moves(board, white):
                text += f'''ask;
if(!valid || finished || move!==12'd{expected} || next_cursor!==13'd{expected + 1})
  $fatal(1,"Enumeration mismatch case {case} side {white}: move=%0d expected={expected}",move);
if(in_check!==1'b{int(checked(board, white))}) $fatal(1,"Wrong check status");
tick;
if(move!==12'd{expected} || !valid) $fatal(1,"Result was not held");
release_request; cursor=13'd{expected + 1};
'''
            text += f'''ask;
if(!finished || valid || next_cursor!==4096) $fatal(1,"Enumeration did not finish");
if(in_check!==1'b{int(checked(board, white))}) $fatal(1,"Wrong terminal check status");
'''
    # Test an exact special move via the same inclusive cursor used by the controller.
    castle = {60: 6, 56: 4, 63: 4, 3: 12}
    ep_board = {60: 6, 0: 12, 28: 1, 27: 7}  # e5xd6 ep
    cases = [
        (castle, 60, 62, 15, 0, True), (castle, 60, 58, 15, 0, True),
        (castle, 60, 62, 4, 0, False), (castle, 60, 58, 8, 0, False),
        ({**castle, 57: 3}, 60, 58, 15, 0, False),  # blocked b-file
        ({**castle, 63: 0}, 60, 62, 15, 0, False),  # missing rook
        *[({**castle, attacker: 10}, 60, 62, 15, 0, False)
          for attacker in (4, 5, 6)],  # starting, crossing, destination square attacked
        (ep_board, 28, 19, 0, 19, True), (ep_board, 28, 19, 0, 0, False),
        ({**ep_board, 27: 0}, 28, 19, 0, 19, False),
        ({0: 12, 24: 6, 27: 7, 28: 1, 31: 10}, 28, 19, 0, 19, False),
    ]
    for board, source, dest, rights, ep, legal in cases:
        for white in (True, False):
            # Mirror ranks and swap colors to check the same rule for Black.
            mirror = 0 if white else 56
            text += "release_request;\nfor(n=0;n<64;n=n+1) board[n]=0;\n"
            for square, piece in board.items():
                value = piece if white or piece == 0 else (piece + 6 if piece <= 6 else piece - 6)
                text += f"board[{square ^ mirror}]={value};\n"
            side_rights = rights if white else ((rights >> 2) | (rights << 2)) & 15
            move = ((source ^ mirror) << 6) | (dest ^ mirror)
            text += f"white={int(white)}; rights={side_rights}; ep={(ep ^ mirror) if ep else 0}; cursor={move}; ask;\n"
            text += f'if ((valid && move=={move}) !== 1\'b{int(legal)}) $fatal(1,"Special move {move}, rights={side_rights}, ep={ep}");\n'
            if ep:
                text += f"release_request; ep_only=1; cursor=0; ask;\n"
                text += f'if (valid !== 1\'b{int(legal)} || (valid && move!={move})) $fatal(1,"Repetition en passant probe");\n'
                text += "release_request; ep_only=0;\n"
    text += '$display("PASS complete legal-move enumeration against independent oracle"); $finish; end\nendmodule\n'
    Path("generated/moves/move_test.sv").write_text(text)


if __name__ == "__main__":
    generate()
