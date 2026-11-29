# Hardware chess engine

An FPGA chess engine written in Chisel. You play White from the standard
starting position. Black uses alpha-beta minimax at depth 6 on the Basys 3
and depth 4 in local RTL simulation.

The engine enforces king safety, detects checkmate, stalemate, and bare-king
draws, and promotes pawns to queens. Castling, en passant, underpromotion,
repetition, and the fifty-move rule are unsupported.

The following is the purpose of all the modules in src:
| File name            | Purpose                                                                                                                         |
| -------------------- | ------------------------------------------------------------------------------------------------------------------------------- |
| Board.scala          | Stores the current board state and sends the updated board to the chess UI once a move has been generated.                      |
| Top.scala            | Defines the desired search depth and connects all hardware modules.                                                             |
| Eval.scala           | Evaluates the board state whenever the Minimax module needs to determine the strength of a generated position.                  |
| MoveGenerator.scala  | Holds a bit array of all possible moves, checks their legality, and returns valid moves to the Minimax module.                  |
| Minimax.scala        | Implements the core hardware pipeline, evaluates the branches of the search tree, and prunes branches using alpha-beta pruning. |
| GameController.scala | Contains the game state machine, handles initialization, and controls the overall flow of the game.                             |

## Play locally against the actual RTL

Install Java, sbt, Python 3.9+, and Icarus Verilog (`iverilog` and `vvp`).
Run from the repository root.

```bash
python -m pip install -r requirements.txt
python scripts/test_mvp.py
python UART.py --simulate --timeout 600
```

The test runner builds the interactive Verilog simulation. Enter moves like
`e2e4` or use `board`, `new`, and `quit`.

## Play with a visual board

After local setup, launch the Tkinter board. On Linux, install your
distribution's Tkinter package (for example, `python3-tk` on Debian or Ubuntu).

```bash
python chess_gui.py --timeout 600
```

Click a piece and its destination or drag it. Right-click for game and board
controls. To use a programmed FPGA, close the serial CLI and run
`python chess_gui.py --port COM3` with your board's port.

## Play on Basys 3
To compile the chisel project of a given depth run:

```bash
sbt "run --max-depth 6 --target-dir generated/fpga"
```

After local setup generates `generated/fpga/Top.v`, run these commands from
the repository root with Vivado on your PATH and the board connected.

```bash
vivado -mode batch -source fpga/build.tcl
vivado -mode batch -source fpga/program.tcl
python UART.py --port COM3
```
Or use the visual board instead of the terminal, `chess_gui.py`:
```bash
python chess_gui.py --port COM3 --timeout 600
```
Find your port with `python -m serial.tools.list_ports` and replace `COM3`.
The board uses 115200 baud, 8N1. The build creates `build/fpga/chess.bit`
if setup and hold timing pass.

[`BasysTop.sv`](fpga/BasysTop.sv) derives a 32 MHz engine clock from the
100 MHz oscillator. Switch 15 resets the hardware. Use `new` in the CLI to
start a new game.

## Verification

`python scripts/test_mvp.py` checks legal moves against a software oracle,
compares pruned and unpruned minimax, and tests UART framing and recovery,
game outcomes, and the Python clients. GUI tests require a graphical display.
Use `--skip-compile` only when the generated RTL matches the Scala sources.

## Code and interfaces

- [`Top.scala`](src/main/scala/Top.scala) connects the game controller to UART.
- [`GameController.scala`](src/main/scala/GameController.scala) stores the board
  and shares one [`MoveGenerator`](src/main/scala/MoveGenerator.scala) between
  move validation, game-over detection, and [`minimax`](src/main/scala/minimax.scala).

Squares are numbered left to right, rank by rank, from `a8 = 0` to `h1 = 63`.
A move is `(from << 6) | to`. Piece IDs are `0` for empty, `1–6` for White, and
`7–12` for Black, ordered pawn, bishop, knight, rook, queen, king.

Send one UART request at a time and wait for its reply. The receiver discards
a partial packet after 100 ms without another byte. A legal move returns the
board after Black's reply or the final board if the game ended first.

```text
Request (5 bytes)  FF command from to checksum
  command          01 new game, 02 read board, 03 move, 04 set square
  set square       from = square index, to = piece ID
  checksum         command XOR from XOR to

Reply (33 bytes)   board[32] status, no header or checksum
  board byte       earlier square in high nibble
  status           00 White to move, 02 White wins, 03 Black wins, 04 draw,
                   05 illegal move, 06 invalid command/checksum
```

## Estimated rating of the chess engine

To asses the possible rating we chose to make it play four games against rated bots on chess.com, while it is not exact enough to make a definitive statement about our rating, it works well as a qualiufied estimation. As seen on the table under it won every single match up until the 2000 rated bot, where it continuously drew against the opposing bot, we use this information as a basis of our claim that our engine should play like someone rated around 2000 ELO. 


| Opponent Elo rating | Wins (out of 4 games) |
| ------------------- | --------------------- |
| 100                 | 4/4                   |
| 200                 | 4/4                   |
| 300                 | 4/4                   |
| 400                 | 4/4                   |
| 500                 | 4/4                   |
| 600                 | 4/4                   |
| 700                 | 4/4                   |
| 800                 | 4/4                   |
| 900                 | 4/4                   |
| 1000                | 4/4                   |
| 1100                | 4/4                   |
| 1200                | 4/4                   |
| 1300                | 4/4                   |
| 1400                | 4/4                   |
| 1500                | 4/4                   |
| 1600                | 4/4                   |
| 1700                | 4/4                   |
| 1800                | 4/4                   |
| 2000                | Draws                 |


## Chess engine results in different depth

The on-board FPGA build utilization is determined by Vivado, and the listed values provide a performance overview when generating a more complex search tree for the chess engine. Execution time is measured using the Python `time` module, starting right before packaging the move for UART transmission and stopping when `UART.py` receives the response frame. All time measurements are taken with a target clock of **32 MHz** ($T_{\text{clk}} = 31.25\text{ ns}$).

The maximum operating frequency ($F_{\max}$) is calculated from the target clock period and Worst Negative Slack (WNS):

$$F_{\max} = \frac{1}{T_{\text{clk}} - \text{WNS}} = \frac{1000}{31.25 - \text{WNS}}\text{ MHz}$$

**Available FPGA Resources:** 20,800 LUTs | 41,600 FFs | 106 I/O | 32 BUFG | 5 MMCM

| Search Depth | LUTs (Used / %) | Flip-Flops (Used / %) | I/O | BUFG | MMCM | WNS (ns) | $F_{\max}$ (MHz) | Response Time / Notes |
| :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| **1** | 10,796 (51.90%) | 1,446 (3.48%) | 21 (19.81%) | 2 (6.25%) | 1 (20%) | 1.838 | 34.00 | 0.004 – 0.016 s per move |
| **2** | 11,285 (54.25%) | 1,595 (3.83%) | 21 (19.81%) | 2 (6.25%) | 1 (20%) | 0.985 | 33.04 | 0.006 – 0.016 s per move |
| **3** | 11,052 (53.13%) | 1,749 (4.20%) | 21 (19.81%) | 2 (6.25%) | 1 (20%) | 1.069 | 33.13 | 0.005 – 0.021 s per move |
| **4** | 11,014 (52.95%) | 1,906 (4.58%) | 21 (19.81%) | 2 (6.25%) | 1 (20%) | 0.733 | 32.77 | 0.02 – 0.041 s per move |
| **5** | 10,859 (52.21%) | 2,070 (4.98%) | 21 (19.81%) | 2 (6.25%) | 1 (20%) | 1.078 | 33.14 | 0.061 – 1.318 s per move |
| **6** | 11,210 (53.89%) | 2,229 (5.36%) | 21 (19.81%) | 2 (6.25%) | 1 (20%) | 1.664 | 33.80 | 0.568 – 8.071 s per move |
| **7** | 11,719 (56.34%) | 2,382 (5.73%) | 21 (19.81%) | 2 (6.25%) | 1 (20%) | 1.565 | 33.69 | 5.025 – 55.117 s per move |
| **8** | 11,046 (53.11%) | 2,537 (6.10%) | 21 (19.81%) | 2 (6.25%) | 1 (20%) | 1.026 | 33.09 | 62.748 – 737.251 s per move |
| **9** | 12,038 (57.88%) | 2,687 (6.46%) | 21 (19.81%) | 2 (6.25%) | 1 (20%) | 1.297 | 33.39 | 408.026 – 5945.780 s per move |

The time estimations are based on a sequence of several moves rather than a single measurement. Opening moves are significantly faster because major pieces like the rook and queen are blocked, resulting in a much narrower search tree at the beginning of the game. Because the branching factor widens as pieces develop, a min–max time range is reported across the following fixed move sequence:

1. Pawn `d2` to `d4`
2. Queen `d1` to `d3`
3. Bishop `c1` to `f4`
4. Knight `b1` to `a3`
5. Pawn `g2` to `g3`
6. Bishop `f1` to `h3`

## Analysis & Optimal Depth Selection
![Move Response Time vs. Search Depth](pictures/1_response_time_log.png)

According to [ChessWorld](https://www.chessworld.net/how-many-moves-are-in-an-average-chess-game.asp), in an average game of chess each player performs 40 moves, where each player is given a clock counting down from 10 minutes. Meaning each player has a total of 10 minutes allocated of thinking, or 15 seconds on average per move to think. Therefore a chess engine of higher depth, for example 9, may be able to compute higher quality moves, but lose on time after a few moves. Therefore the response time is a very relevant measurement for the chess engine's performance, and needs to be within a reasonable range that does not result in the engine losing in a time out, but still can compute good quality.
At a depth of 7, computation time can last up to nearly 1 minute, while at a depth of 6 it shouldn't exceed 10 seconds. Therefore the most optimal depth of our chess engine is 6.
### Area
| LUT Scaling | Flip-Flop Scaling |
| :---: | :---: |
| ![LUT Count](pictures/4_lut_count.png) | ![Flip-Flop Count](pictures/5_ff_count.png) | 

![prcntUsage](pictures/3_fpga_utilization_pct.png)

As can be seen in the above graphs, the Flip Flop and LUT usage proposes no real bottleneck for our chess engine generator. This is mainly due to the hardware we generate based on depth only consisting of registers, which is also why LUT usage remains roughly the same (~52-58%). The registers generated are enough to calculate one of the search trees main branch, these same registers are then used to calculate another branch. This allows linear register growth based on the tree depth, as can be observed in the search depth analysis table our chess hardware generator grows about 156 Flip Flops per depth level. 
### $F_{max}$
![Fmax](pictures/6_fmax.png)

Across the 9 different builds displayed in the search depth analysis, the max frequency stays within the $32.8\text{ - }34 \text{ MHz}$ leaving only $0.7\text{ - }1.8 \text{ ns}$ of slack. Since our current chess engine generator design cannot run at a higher frequency than $34 \text{ MHz}$, we would have to optimize our current design to possibly increase the board frequency. The current given critical path, from Vivado, is:



| Source (`From`) | Destination (`To`) | Slack (ns) | Total Delay (ns) | Logic Delay (ns) | Net Delay (ns) |
| :---: | :--- | :--- | :---: | :---: | :---: |
| `game/search/workingBoard_0_7_reg/C` | `game/search/returnedScore_reg/D` | 1.664 | 29.519 | 12.084 | 17.435 |

This critical path is where the evaluator reads all the 64 squares in parallel, and sums their scores combinatorially in a single clock cycle. If we pipeline the evaluation process, we may be able to increase the clock frequency, but we would have to increase it by a factor of 4, before considering a higher depth more optimal.

## Use of Ai 
Generative Ai has been used for this project, mainly as code helper and advisor.
### Python/GUI code assistance
For example the `UART.py` was initially coded completely by hand and would let the user play chess with the FPGA board through the terminal. But `UART.py` did include a lot of spelling errors in the print statement, and the code was nearly unreadable, so AI was used to check for spelling errors and increasing the readability of the code, while the core logic of the python script remained the same. After this script was implemented, we wanted to be able to play chess with a graphical user interface (GUI) instead of the terminal, but since making a GUI is not the main emphasis of the project, we used generative AI to make the `chess_gui.py` script, by using the `UART.py`.
### UART protocol design advice
As previously mentioned, generative AI was used as an advisor, as an example is the Uart Receive logic. It was designed to receive a command and a chess move, in a from-to format. The initial commands only included reset board, get board and move, but we also wanted to be able to load in a board state through the UART, in which we cant load in an entire board with the from-to UART receiver format used. Instead of rewriting the entire UART receiver protocol, we asked generative AI how to implement this with our current design, and it suggested implementing a simple set piece command, where we then can call set piece for each chess square, to load in an entire chess board with the UART.
