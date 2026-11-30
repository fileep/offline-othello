# Level ladder

Where the 30 levels stand against simple reference programs, from `LevelLadderTest` (app/src/test) playing the app's
real engine built to WebAssembly (`tools/wasm-engine`). Measured on 2026-11-10 with the level table now in
`game/Difficulty.kt`.

## The reference players

- **Random mover**: any legal move.
- **Greedy**: flips the most discs.
- **Positional**: the classic table of square values (corners high, the squares beside them low), one move ahead.
- **Mobility**: its own moves minus the opponent's, plus corners, one move ahead.
- **Edax level N**: the app's engine at a fixed level, with no handicaps and no opening book.

## How it was played

Eight openings of four random moves, each played once with each color, so 16 games per pairing. Each level met the two
levels below it and every reference player up to Edax level 8, and the reference players met each other. Levels play
exactly as on the phone: their own handicaps, the opening book, and at most five ranked moves for variety and slips.
Ratings are Elo fitted to all games at once, with the random mover at 0.

A WebAssembly search runs about fifteen times slower than the Pixel's. So levels 19 to 22 met only Edax levels 6, 8 and
10 and the two levels below, over three openings (6 games), and levels 23 to 30 were not played: one game there takes
hours. They differ from 22 only in deeper search, more threads and a larger budget.

| Player | Elo | Random | Greedy | Positional | Mobility | E1 | E2 | E3 | E4 | E6 | E8 | E10 | vs 1 below |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Random mover | 0 |  | 72 | 19 | 6 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |  |
| Greedy | 69 | 28 |  | 6 | 22 | 13 | 0 | 0 | 0 | 0 | 0 | 0 |  |
| Mobility | 247 | 94 | 78 | 25 |  | 0 | 0 | 0 | 0 | 0 | 0 | 0 |  |
| Positional | 371 | 81 | 94 |  | 75 | 25 | 6 | 0 | 0 | 0 | 0 | 0 |  |
| Edax level 1 | 869 | 100 | 88 | 75 | 100 |  | 22 | 6 | 6 | 0 | 0 | 0 |  |
| Edax level 2 | 1138 | 100 | 100 | 94 | 100 | 78 |  | 31 | 3 | 6 | 0 | 0 |  |
| Edax level 3 | 1341 | 100 | 100 | 100 | 100 | 94 | 69 |  | 38 | 0 | 0 | 0 |  |
| Edax level 4 | 1550 | 100 | 100 | 100 | 100 | 94 | 97 | 63 |  | 13 | 0 | 0 |  |
| Edax level 6 | 1899 | 100 | 100 | 100 | 100 | 100 | 94 | 100 | 88 |  | 31 | 31 |  |
| Edax level 8 | 2072 | 100 | 100 | 100 | 100 | 100 | 100 | 100 | 100 | 69 |  | 13 |  |
| Edax level 10 | 2266 | 100 | 100 | 100 | 100 | 100 | 100 | 100 | 100 | 69 | 88 |  |  |
| 1 Drowsy | -88 | 44 | 34 | 13 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |  |  |
| 2 Novice | 16 | 50 | 47 | 19 | 19 | 0 | 0 | 0 | 0 | 0 | 0 |  | 72 |
| 3 Novice | 328 | 100 | 75 | 38 | 56 | 0 | 0 | 0 | 0 | 0 | 0 |  | 94 |
| 4 Apprentice | 389 | 94 | 75 | 50 | 81 | 6 | 0 | 0 | 0 | 0 | 0 |  | 75 |
| 5 Apprentice | 461 | 100 | 81 | 66 | 84 | 25 | 0 | 0 | 0 | 0 | 0 |  | 81 |
| 6 Casual | 676 | 100 | 94 | 91 | 100 | 25 | 0 | 0 | 0 | 0 | 0 |  | 94 |
| 7 Casual | 762 | 100 | 94 | 88 | 94 | 31 | 6 | 6 | 0 | 0 | 0 |  | 63 |
| 8 Intermediate | 858 | 100 | 100 | 100 | 100 | 38 | 13 | 0 | 0 | 0 | 0 |  | 69 |
| 9 Intermediate | 928 | 100 | 100 | 100 | 100 | 53 | 19 | 13 | 0 | 0 | 0 |  | 75 |
| 10 Intermediate | 1099 | 100 | 94 | 100 | 100 | 94 | 44 | 6 | 13 | 0 | 0 |  | 75 |
| 11 Intermediate | 1164 | 100 | 100 | 100 | 100 | 81 | 53 | 28 | 6 | 0 | 0 |  | 66 |
| 12 Skilled | 1198 | 100 | 100 | 100 | 100 | 88 | 63 | 34 | 0 | 0 | 0 |  | 53 |
| 13 Skilled | 1320 | 100 | 100 | 100 | 100 | 94 | 75 | 59 | 25 | 0 | 0 |  | 69 |
| 14 Skilled | 1387 | 100 | 100 | 100 | 100 | 94 | 84 | 47 | 19 | 9 | 0 |  | 81 |
| 15 Advanced | 1566 | 100 | 100 | 100 | 100 | 100 | 81 | 81 | 75 | 19 | 0 |  | 78 |
| 16 Advanced | 1642 | 100 | 100 | 100 | 100 | 94 | 84 | 88 | 50 | 34 | 6 |  | 88 |
| 17 Advanced | 1802 | 100 | 100 | 100 | 100 | 100 | 100 | 100 | 78 | 38 | 16 |  | 75 |
| 18 Expert | 2076 | 100 | 100 | 100 | 100 | 100 | 100 | 100 | 94 | 78 | 44 |  | 81 |
| 19 Expert | 2268 |  |  |  |  |  |  |  |  | 83 | 83 | 50 | 100 |
| 20 Expert | 2285 |  |  |  |  |  |  |  |  | 100 | 92 | 50 | 58 |
| 21 Master | 2288 |  |  |  |  |  |  |  |  | 100 | 75 | 33 | 58 |
| 22 Master | 2376 |  |  |  |  |  |  |  |  | 100 | 83 | 67 | 75 |

Scores are the row player's points per hundred games against each column, draws counting half. Ratings from 16 games
a pairing are good to about 50 Elo, and from the 6-game pairings of levels 19 to 22 to about 100.

## The old middle, for comparison

The middle tiers of the old scale of 100, played the same way, with their uncapped slips:

| Old level | Elo | Now | Elo now |
| --- | --- | --- | --- |
| 28 Casual | 677 | 6 Casual | 676 |
| 37 Intermediate | 1070 | 10 Intermediate | 1099 |
| 46 Skilled | 1676 | 13 Skilled | 1320 |
| 55 Advanced | 1958 | 16 Advanced | 1642 |

Casual and Intermediate are as strong as before but no longer give corners away. Skilled and Advanced are 300 to 350
Elo weaker. From level 6 up, a level's deliberate slips lose 2 discs up to its cap (6 at level 6, 3 from level 16), as a
search 6 to 8 deep sees it. A deeper judge rates them at about 4 discs on average at level 6 and 13, the worst near 14
(`LevelBalanceTest`).

## Running it

```bash
gradlew :app:testDebugUnitTest --tests "app.offlineothello.engine.LevelLadderTest" \
    -Pofflineothello.ladder=true -Pofflineothello.ladder.top=22 -Pofflineothello.ladder.costlyOpenings=3 -Pofflineothello.ladder.old=1
```

It took 36 minutes on five threads here. `offlineothello.ladder.bottom`, `top`, `openings`, `costly` and `workers` narrow
or widen it. The games and the table go to `app/build/ladder`. `LevelBalanceTest` keeps a two-minute version in the
normal test run: the tiers beat the ones below, and level 10 beats the positional player and loses to Edax level 4.
