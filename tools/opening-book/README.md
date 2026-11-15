# Opening book

`app/src/main/assets/book.dat` is made from the opening book of
[Egaroucid](https://github.com/Nyanyan/Egaroucid) by Takuto Yamana, licensed under GPL-3.0 like this app.

Source file: `bin/resources/book.egbk3` at tag `v7.8.4`,
<https://raw.githubusercontent.com/Nyanyan/Egaroucid/v7.8.4/bin/resources/book.egbk3>
(32,558,064 bytes, SHA-256 `5eb91a80d427e5824c4e5ee1cf75ad551c41e30af8167ce6ef0a63f6cbc79a2c`, 1,302,322 positions).

## What the conversion keeps

- Positions from the first 29 moves of a game (at most 32 discs on the board), stored once for all eight rotations and
  reflections.
- For each, the moves within 2 discs of the best, scored as the final disc margin for the side to move. A move's score
  is minus the book value of the position it leads to (the same sign after a pass), which is how Egaroucid scores its
  own book moves. Positions for which none of the moves are in the book are left out.
- Not kept: the levels, line counts and leaf moves (Egaroucid's best move outside the book, which it does not play from
  the book either).

The result has 527,607 positions and 734,778 moves in 7.8 MB. Every stored position's book value equals the score of its
best move, and the start position scores 0 with all four first moves at 0.

Size against coverage (`--stats` prints this):

| Moves covered | Positions | Size    |
|---------------|-----------|---------|
| 24            | 121,877   | 1.8 MB  |
| 26            | 221,059   | 3.3 MB  |
| 27            | 295,929   | 4.4 MB  |
| 28            | 394,181   | 5.8 MB  |
| 29            | 527,607   | 7.8 MB  |
| 30            | 700,764   | 10.4 MB |
| 32            | 938,500   | 13.9 MB |

## Rebuilding

Needs Python 3 and NumPy. Download the file above, then from the project root:

```bash
python -I tools/opening-book/convert_book.py path/to/book.egbk3 app/src/main/assets/book.dat
```

`--plies N` and `--loss D` change the coverage and the margin; `--stats` prints the table above and checks the key
hash for collisions over every book position and every position one move from it. The output is deterministic: the same
input and options always give the same bytes.

## book.dat

Little-endian. A 16-byte header: `FFBK`, version 1 (u8), moves covered (u8), loss margin (u8), a zero byte, position count
`n` (u32), move count `m` (u32). Then:

- `n` keys (i64), sorted as signed numbers;
- `n + 1` move offsets (u32), so position `i` has moves `offset[i]` to `offset[i + 1] - 1`;
- `m` moves of 2 bytes: square (u8, `rank * 8 + file` with a1 = 0) and score (i8), best first.

A key is a 64-bit hash of the position's canonical form: the image under `Bitboards.transform` with the smallest
(player, opponent) pair compared as signed longs, which is also how `AssetOpeningBook` finds it. Squares are stored in
that canonical orientation. Only the hash is stored, so the app treats a stored move that is illegal in the position it
asked about as a collision. None occur among the 15.8 million positions the converter checks.

## Egaroucid's book.egbk3

Little-endian. A 14-byte header: the bytes `DICUORAGE` ("EGAROUCID" reversed), version 3 (u8), record count (u32).
Then 25-byte records: player (u64), opponent (u64), value (i8, disc margin for the side to move), level (i8), line count
(u32), leaf value (i8), leaf move (i8), leaf level (i8). Egaroucid numbers squares from h8, so its a1 is the most
significant bit and each bitboard is bit-reversed for this app. Each position appears once, in one orientation of its
eight, with the side to move as the player. When a side has to pass, the book holds the position after the pass.
