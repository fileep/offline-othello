# Level calibration against human tournament games

What human rating each level plays like. One judge scores every move of rated tournament games and of the levels'
own games, and each level is then placed on the human curve of mean disc loss per move against World Othello
Federation (WOF) rating.

The first measurement, on 2026-11-11, found the old ladder too strong in the middle and beyond every human from
level 18. On 2026-11-12 the tiers in `game/Difficulty.kt` were moved so the levels climb evenly from beginner to
world-class, and the levels were measured again. The tables below are for the levels as they are now.

## Method

- **Judge.** The app's engine through `tools/wasm-engine/bridge.mjs`: `review` at Edax level 16 with a budget of
  4,000,000 nodes and a 2^20 hash. Half the budget goes to the best move, the rest to the played move. The time limit
  is only a one-hour safety net. The hash is emptied before each game, so scores do not depend on load or order. A
  move's loss is `bestScore - playedScore`, floored at 0. Plies 1 to 12 are skipped, so only moves with 48 or fewer
  empties count. A forced move counts as a loss of 0. Passes are not moves.
  - On 181 human moves, this judge differed from level 18 with 20 M nodes by 0.41 discs per move on average. Their
    means were 1.98 and 2.12.
  - With 18 or fewer empties it solves exactly: 21 positions with 16 or 18 empties gave the same result with a 25
    times larger budget. At 20 and 21 empties, 4 of 23 differed.
- **Humans.** WTHOR games with both players matched to a rating in `joueurs.txt`, each player at their latest
  rating.
  - 959 games from 2025, stratified so that each of seven bands has at least 200 sides. The bands are below 1300,
    then 200 points wide, up to 2300 and over.
  - 120 extra games with a player under 1000 or at 2450+ (103 from 2025, 17 from 2024).
  - In all: 1,079 games, 441 players, 51,524 scored moves.
  - Confidence intervals come from a bootstrap over players within each band.
- **Levels.** Self-play from the start position, each level against itself with different seeds for the two sides.
  `LevelTranscriptTest` plays it through the app's real picker:
  `MovePicker(PhoneRanking(WasmEngine), Random(seed), book)`, exactly as `Contenders.level` plays the ladder. That
  includes handicaps, the opening book and five ranked moves.
  - Levels 5 to 27: 60 games each, in two runs of 30 (seeds 5 and 6).
  - Levels 1 to 4: 30 games each (seed 3). Their settings did not change in the second pass of the retune.
  - Levels 28 and 29 have the same settings as the old levels 19 and 25, so their games from 2026-11-11 are reused:
    10 and 6 games. Level 30's 2 games are from then too, when it searched at Edax level 28 for up to 30 seconds a
    move. It now searches at level 30 for up to two minutes, so it is at least as strong as measured.
  - In all: 1,518 games and 72,757 scored moves, both sides counted.
- **Map.** The curve is a weighted least-squares fit of log(mean loss) as a quadratic in rating, through the nine
  band points. Each band is weighted by the inverse of its bootstrap variance. A level's rating is where the curve
  reaches its mean loss. The 95% range resamples the human players (refitting the curve) and the level's games
  together.

## Human bands

| Band | Players | Moves | Mean rating | Loss/move | 95% CI | Curve there | Moves losing 6+ |
| --- | --- | --- | --- | --- | --- | --- | --- |
| below 1000 | 52 | 3549 | 813 | 3.98 | 3.80-4.17 | 4.00 | 27.1% |
| 1000-1299 | 49 | 3016 | 1151 | 3.17 | 2.82-3.48 | 3.40 | 23.4% |
| 1300-1499 | 44 | 5709 | 1396 | 3.00 | 2.82-3.17 | 2.85 | 22.1% |
| 1500-1699 | 65 | 6809 | 1614 | 2.44 | 2.30-2.57 | 2.34 | 17.2% |
| 1700-1899 | 72 | 8344 | 1792 | 1.89 | 1.77-2.02 | 1.94 | 13.1% |
| 1900-2099 | 57 | 9079 | 2013 | 1.42 | 1.35-1.50 | 1.49 | 9.5% |
| 2100-2299 | 63 | 6852 | 2190 | 1.17 | 1.05-1.29 | 1.17 | 7.5% |
| 2300-2499 | 35 | 5934 | 2389 | 0.87 | 0.79-0.95 | 0.86 | 5.1% |
| 2500+ | 4 | 2232 | 2584 | 0.68 | 0.58-0.76 | 0.62 | 3.2% |

## Curve

Mean loss = exp(0.655 - 1.131 x - 0.394 x²), where x = (rating - 1800) / 1000. It falls more slowly at the bottom
and faster at the top: the loss halves over about 1,050 points near 1200 but over about 410 near 2500.

| Rating | 800 | 1000 | 1200 | 1400 | 1600 | 1800 | 2000 | 2200 | 2400 | 2600 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Loss/move | 4.02 | 3.70 | 3.29 | 2.84 | 2.38 | 1.93 | 1.51 | 1.15 | 0.85 | 0.61 |

## Levels

"Below 810" means a level loses more per move than the weakest band (mean rating 813), and "above 2580" that it loses
less than the strongest band (mean 2584). Neither end can be placed more precisely; the number in brackets is the
curve carried past the data. The last column is the same level number before the retune.

| Level | Name | Target | Games | Loss/move (95% CI) | Moves losing 6+ | Est. rating (95% range) | Before the retune |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | Drowsy | below 800 | 30 | 10.82 (9.90-11.84) | 64.1% | below 810 | below 810 |
| 2 | Novice | below 800 | 30 | 9.57 (8.73-10.44) | 57.8% | below 810 | below 810 |
| 3 | Novice | below 800 | 30 | 5.91 (5.33-6.55) | 40.1% | below 810 | below 810 |
| 4 | Apprentice | below 800 | 30 | 5.30 (4.86-5.77) | 34.4% | below 810 | below 810 |
| 5 | Apprentice | 850 | 60 | 3.97 (3.71-4.25) | 26.4% | 833 (477-1,001) | 1,174 |
| 6 | Apprentice | 950 | 60 | 4.08 (3.79-4.42) | 25.3% | below 810 (754) | 1,146 |
| 7 | Apprentice | 1,050 | 60 | 3.78 (3.51-4.08) | 25.7% | 952 (701-1,104) | 1,180 |
| 8 | Casual | 1,150 | 60 | 3.48 (3.23-3.75) | 25.0% | 1,111 (948-1,241) | 1,397 |
| 9 | Casual | 1,225 | 60 | 3.35 (3.14-3.57) | 23.8% | 1,175 (1,054-1,271) | 1,471 |
| 10 | Casual | 1,300 | 60 | 2.88 (2.70-3.08) | 19.9% | 1,384 (1,293-1,467) | 1,601 |
| 11 | Intermediate | 1,370 | 60 | 2.72 (2.54-2.89) | 20.1% | 1,453 (1,370-1,537) | 1,787 |
| 12 | Intermediate | 1,440 | 60 | 2.39 (2.22-2.56) | 16.2% | 1,595 (1,517-1,670) | 1,879 |
| 13 | Intermediate | 1,510 | 60 | 2.27 (2.11-2.44) | 15.6% | 1,647 (1,568-1,722) | 1,963 |
| 14 | Intermediate | 1,580 | 60 | 2.33 (2.18-2.50) | 15.8% | 1,620 (1,544-1,689) | 2,035 |
| 15 | Intermediate | 1,650 | 60 | 2.26 (2.12-2.42) | 15.8% | 1,650 (1,578-1,713) | 2,234 |
| 16 | Skilled | 1,720 | 60 | 1.83 (1.70-1.97) | 12.0% | 1,845 (1,774-1,908) | 2,309 |
| 17 | Skilled | 1,790 | 60 | 1.98 (1.84-2.12) | 12.9% | 1,774 (1,704-1,848) | 2,449 |
| 18 | Skilled | 1,860 | 60 | 1.78 (1.65-1.93) | 11.1% | 1,865 (1,797-1,934) | above 2580 |
| 19 | Advanced | 1,930 | 60 | 1.57 (1.48-1.68) | 8.3% | 1,969 (1,911-2,024) | above 2580 |
| 20 | Advanced | 2,000 | 60 | 1.50 (1.37-1.63) | 9.4% | 2,008 (1,938-2,076) | above 2580 |
| 21 | Advanced | 2,080 | 60 | 1.47 (1.38-1.57) | 8.4% | 2,020 (1,967-2,073) | above 2580 |
| 22 | Expert | 2,160 | 60 | 1.25 (1.15-1.35) | 7.0% | 2,142 (2,083-2,201) | above 2580 |
| 23 | Expert | 2,240 | 60 | 1.09 (1.01-1.18) | 5.6% | 2,237 (2,178-2,292) | above 2580 |
| 24 | Master | 2,320 | 60 | 0.90 (0.81-0.99) | 4.4% | 2,366 (2,295-2,434) | above 2580 |
| 25 | Master | 2,400 | 60 | 0.80 (0.72-0.88) | 3.7% | 2,440 (2,371-2,506) | above 2580 |
| 26 | Grandmaster | 2,500 | 60 | 0.72 (0.66-0.78) | 3.2% | 2,501 (2,447-2,557) | above 2580 |
| 27 | Grandmaster | 2,600 | 60 | 0.58 (0.52-0.63) | 2.4% | above 2580 (2,625) | above 2580 |
| 28 | Superhuman | beyond humans | 10 | 0.26 (0.17-0.40) | 0.4% | above 2580 | above 2580 |
| 29 | Superhuman | beyond humans | 6 | 0.14 (0.10-0.17) | 0.0% | above 2580 | above 2580 |
| 30 | Insane | beyond humans | 2 | 0.12 (0.08-0.15) | 0.0% | above 2580 | above 2580 |

What stands out:

- **On target.** From level 8 to 27 the ladder climbs from about 1,100 to about 2,600. 15 of those 20 levels are
  within 70 points of their target; levels 10 to 13 and 16 measure 80 to 155 points above theirs.
- **Flat patch.** Levels 12 to 15 all measure about 1,600 to 1,650. Level 17 measures below 16, but their ranges
  overlap.
- **Bottom.** Levels 5 to 7 sit around the weakest tournament band (813). There the human curve is so flat that a
  disc per move spans several hundred points, which is why level 6, with settings between 5 and 7, can land below
  both.
- **Error profile.** Each level's share of big mistakes (6+ discs) is close to that of humans at its estimated
  rating: 25.0% at level 8 against 23.4% at 1000 to 1299, and 12.9% at level 17 against 13.1% at 1700 to 1899.

## How the levels were set

The retune kept the tier mechanism: rows of handicaps at some stops, and the stops between blending their two
neighbours. The search level of a row can now be a fraction, the share of moves searched one level deeper.

1. **First pass.** Each target rating was turned into a target loss per move with the curve, and each row was given
   the settings of the old level that measured that loss on 2026-11-11, interpolating between old levels. For example
   the new Intermediate row at 14 took the old level 10's settings, and the new Skilled row at 17 the old level 11's.
   The top rows reuse the old Expert, Grandmaster and Insane rows as 28, 29 and 30.
2. **Deeper slips.** The first pass showed that the capped slips of levels 8 to 27 were bigger than their caps: ranked
   six to eight moves deep, 6.6% of them lost 10 or more discs as the judge sees it. They are now ranked ten deep (the
   rows' caps of 3 to 6 discs are unchanged), and a slip also no longer hands the opponent a corner at once when every
   move is next to an empty corner. Over the second pass, on 3,943 judged slips:

   | Slips at levels 8 to 27 | Mean loss | Lose 6+ | Lose 10+ |
   | --- | --- | --- | --- |
   | Ranked 6 to 8 deep (first pass) | 4.16 | 29.0% | 6.6% |
   | Ranked 10 deep (second pass) | 3.46 | 19.4% | 1.5% |

   Only 17 of 5,468 slips in those games let the opponent take a corner that another move would not have, and in each
   the only other moves were X-squares beside an empty corner.
3. **Second pass.** The rows were adjusted from the first pass: fewer random moves at 5 and 7, which measured below
   their targets; a shallower search for the Intermediate row (level 2.7 rather than 3), to break up a plateau at 12 to
   15; slightly more slips from Intermediate to Grandmaster, to make up for the smaller ones; and a shallower
   Grandmaster row (8.2 rather than 8.5), as level 27 measured about 2,700.

## Caveats

- **Same engine family.** The judge uses the same evaluation as the levels, so a level's choices agree with it more
  than an equally strong human's would. That flatters the levels by an amount this method cannot measure. On
  2026-11-11 the midgame-only mapping put levels in the middle 55 to 140 points lower. So the real ratings of the
  middle levels are probably somewhat below the table.
- **Noise.** With 60 games a level's estimate is good to about 70 to 100 points either way in the middle, and more
  at the bottom, where the curve is flat. Neighbouring levels 70 points apart cannot be told apart reliably.
- **Judge ceiling.** Levels 28 to 30 lose 0.1 to 0.3 discs per move, which is mostly the judge's own noise. This
  method cannot order them or say how far above 2580 they are.
- **Thin top.** The top band is 4 players, and the whole data set has only 10 players at 2450 or more, so ratings
  from 2,400 up rest on a curve fitted through few points.
- **Self-play book lines.** In self-play both sides follow the opening book, so book moves are part of the scored
  moves at levels 24 to 30. Against a human who leaves the book early, they would search sooner.
- **Ratings.** Ratings are each player's latest, not their rating when the game was played. The weakest players are
  few and may be improving fast.
- **Conditions.** Human games are played on a clock, and the errors made in time trouble count. The levels have no
  clock. The WebAssembly engine runs one thread on the phone's node budgets; the phone splits levels 29 and 30
  across 2 and 6 threads, and on battery saver uses at most 2.

## Reproducing

- **Self-play games.** Run `LevelTranscriptTest`:

  ```
  gradlew :app:testDebugUnitTest --tests "*LevelTranscriptTest" -Pofflineothello.transcripts=true \
      -Pofflineothello.transcripts.levels=5-27 -Pofflineothello.transcripts.games=30 -Pofflineothello.transcripts.seed=5 \
      -Pofflineothello.transcripts.out=<csv>
  ```

  It also takes `workers`. Each worker uses two Node processes. Do not run two of these Gradle test runs at once in
  the same project folder: they share the test-results folder, and the second to finish reports a failure even though
  its games were written.
- **Judging and analysis.** The scripts were kept outside the project with the data (`wthor.py`, `sample_humans.py`,
  `supplement.py`, `judge.py`, `analyse.py`, and `corner_gifts.py` for the corner counts). They are run with
  `python -I`; `judge.py` takes the level and node budget above as its defaults.
