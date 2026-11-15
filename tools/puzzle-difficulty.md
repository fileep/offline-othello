# Puzzle difficulty

What Easy, Medium and Hard mean for puzzles, and which kind of puzzle holds which positions. Decided on
2026-11-13, after two shipped Easy endgames turned out to go against what beginners are taught: one whose only
answer was a C-square beside an empty corner, and one where taking the corner on offer lost.

A puzzle's difficulty is the player who sees its answer: Easy for a beginner, Medium for a club player, Hard for
an expert. The engine's search depth and the rules of thumb the app checks (`Instinct` in
`engine/PuzzleGrade.kt`) are the evidence for who that is, not the definition. The rules are in `HumanScale`
in the same file, and `PuzzleLevel.accepts` in `engine/PuzzleMaker.kt` applies them, both to the shipped bank and
to the puzzles the phone builds.

## How players learn the game

The teaching material agrees on an order. These are the ideas a player has at each stage, and the ones they
have not met yet.

**Beginner.** Flips as many discs as possible, which is the first instinct of everyone who learns the rules and
the first one teachers warn against. Takes every corner on offer, because a corner disc can never be flipped. Is
then taught to keep off the X-squares (diagonally next to an empty corner) and the C-squares (on the edge next
to an empty corner), because they hand the corner over, and to like the edges. Beginners follow the corner
and square rules firmly, and the most-flips rule by instinct (BOF chapter 2, Wikibooks).

**Club player.** Learns that discs are not points until the end. Mobility, how many moves each side has, matters
more: a good move leaves the opponent few replies. Keeps a small frontier and avoids building walls, so plays
quiet moves that flip one disc on the inside, and accepts having fewer discs in the midgame, which is called
evaporation (BOF chapter 3). Starts on edge play: balanced and unbalanced edges, wedges, and gaining a tempo
on an edge (BOF chapter 5, VOG glossary). Knows a corner is not always worth taking at once.

**Expert.** Reads sequences ahead instead of judging one move. Counts parity, who gets the last move in each
empty region, which decides most endgames. Gives up a corner on purpose for tempo or parity, sets and avoids
Stoner traps, and finds tesuji, the tactical moves that break the general rules. Rose's book keeps these for
its advanced part II: parity in chapter 8, tesuji in chapters 9 and 10. The WOF article on how far players
look ahead puts the difference the same way: weaker players judge positions, stronger ones calculate.

## The scale

Each of the rules of thumb the app checks plays like one of these players:

| Rule of thumb | Who plays by it |
| --- | --- |
| Take a corner (`CORNER`) | Beginner, firmly |
| Best square, the textbook square values (`SQUARE_VALUES`) | Beginner, firmly |
| Flip the most (`MOST_FLIPS`) | Beginner, by instinct |
| Play safe: no corner handed over, nothing beside an empty corner (`SAFE`) | Beginner |
| Leave the fewest replies (`FEWEST_REPLIES`) | Club player: this is mobility |

A rule *finds* a puzzle when every move it likes wins, and *leads away* from it when none does. The depth is the
shallowest engine level that finds the answer; depth 4 is about where the app's levels reach a 1,800 rating
(`tools/level-calibration.md`).

- **Easy.** A glance finds it (depth 1), a beginner's rule finds it, neither of the firm beginner rules (corner,
  best square) leads away from it, and no winning move sits beside an empty corner or hands the opponent one.
  Nothing a beginner believes points strongly the wrong way.
- **Hard.** No rule of thumb finds it, at least one leads away from it, and only a deep look does (depth 4 or
  more). Before the endgame, where scores are estimates and clear winners are seldom deep, three or more rules
  leading away is enough.
- **Medium.** Everything between: what a club player sees through mobility, a quiet move or a short look ahead.
  An answer only the fewest-replies rule finds is at least Medium, and so is any C- or X-square answer, any
  corner gift, and any puzzle where taking the corner on offer loses.

The level's shape still applies on top: Easy may have up to three winning moves that stand out, Medium two and
Hard one, and harder levels need more moves that fail. A puzzle's rating, which moves the player's puzzle
rating, also counts 100 points more when every winning move goes against what a beginner is taught.

## Which kind holds what

**Endgame, Midgame and Opening** hold typical positions from normal play, each at the three tiers. A puzzle is
kept out of them when its winning moves share a theme that normal play hardly ever leads to: a wipeout, a
lockout, a forced pass, a corner denied, an unreachable corner, or an X-square. Standard technique stays: a
corner sacrifice, a C-square, parity, a wedge, a squeeze, a quiet move and a refused corner are things club
players and experts are taught, so they are regular puzzles. The tier rules keep the corner sacrifice, the
C-square and the refused corner out of Easy, as each goes against what a beginner is taught; parity, a wedge
or a quiet move can still be Easy when a beginner's rule finds the answer anyway.

**Unusual** holds only odd positions, at every tier. A puzzle is unusual when its winning moves share a theme
that breaks a rule of thumb or is a rare tactic, and

- the board is odd: 20 or more empty squares, the smaller side holding 30% of the discs or fewer, or 6 discs
  or fewer, or
- on an ordinary board, the theme is one normal play hardly ever leads to and every winning move goes against
  what a beginner is taught, like a forced pass played from a C-square.

When the answer is simply to take a corner, only a rare tactic on top makes it unusual: a corner that also takes
another corner away, or that leaves the opponent no move. A corner grab that happens to flip one disc is not.

An ordinary late endgame that merely has a corner sacrifice or a C-square in it is no unusual puzzle; it is an
endgame puzzle. The unusual levels differ in how hard the idea is to see, on the same scale: an Unusual Easy
puzzle is an odd board where a beginner's rule finds a rare idea, such as a corner that also takes another corner
away, or a lockout from the move that flips the most. The bank builder fills the unusual levels with odd boards
and rare tactics first.

**Daily** is unchanged: solved exactly, one winning move, no rule of thumb finds it and at least one leads away,
so it is Medium or Hard. Every daily already shipped still fits, so every day keeps its puzzle.

## Evidence from human games

How often tournament players find the best move, by what kind of move it is. The moves are the 51,524 judged in
`tools/level-calibration.md`: rated WTHOR games from 2024 and 2025, every move with 48 or fewer empty squares,
judged by the app's engine at level 16 (exact from 18 empty squares). Only positions with three or more legal
moves count. A move *finds* the best move when it loses at most one disc; the share in brackets lost six or
more. Ratings are WOF ratings.

First, every stage of the game, with each position's best move put on the scale above. This uses the rules of
thumb only: there is no depth probe, so Hard here means no rule of thumb picks the move, not that it is deep.

| Tier of the best move | below 1300 | 1300-1699 | 1700-2099 | 2100+ |
| --- | --- | --- | --- | --- |
| Easy | 59% (25%) | 71% (15%) | 78% (10%) | 84% (4%) |
| Medium | 48% (32%) | 62% (22%) | 76% (10%) | 83% (6%) |
| Hard | 42% (32%) | 51% (23%) | 64% (13%) | 75% (7%) |

By the kind of best move, in the endgame (20 or fewer empty squares). Each position counts once, under the
first of these that fits it, so "flips the most" means none of the kinds above it.

| Best move, endgame | below 1300 | 1300-1699 | 1700-2099 | 2100+ |
| --- | --- | --- | --- | --- |
| A corner | 69% (17%) | 81% (11%) | 83% (7%) | 88% (4%) |
| A C-square beside an empty corner | 53% (30%) | 55% (25%) | 66% (18%) | 75% (12%) |
| An X-square beside an empty corner | 29% (46%) | 40% (39%) | 54% (24%) | 66% (16%) |
| Elsewhere, with a corner on offer | 52% (27%) | 56% (23%) | 68% (15%) | 74% (11%) |
| Leaves the opponent no move | 57% (21%) | 83% (5%) | 91% (2%) | 94% (2%) |
| Flips the most | 62% (17%) | 68% (17%) | 79% (7%) | 77% (8%) |
| A quiet one-disc flip | 55% (23%) | 60% (25%) | 71% (15%) | 81% (9%) |

The bands hold 1,383, 3,680, 5,823 and 5,113 endgame positions. The forced passes are few: 14, 59, 234 and
110. A C- or X-square that leaves the opponent no move, at any stage, is rarer still: 7, 41, 81 and 22
positions, found 57%, 71%, 85% and 91% of the time.

What this says:

- The tiers are in the right order at every rating, and the gap is widest for the weakest players, who are who
  Easy is for.
- The X-square beside an empty corner is the move weak players miss most: under 1300, 29% find it in the
  endgame, fewer than find a Hard move (44%), and almost half lose six discs or more. The C-square is found about
  as often as a refused corner, half the time below 1700. Neither is Easy, even when a rule of thumb picks it.
- When a corner is on offer and the best move is elsewhere, players under 1700 miss it about half the time,
  against a corner found 69% to 81% of the time. Refusing a corner is not Easy.
- A quiet one-disc flip is found little more often than a Hard move by players under 1700: mobility and quiet
  moves are club ideas. But when a beginner's rule also picks the quiet move, because every other move hands
  over a corner or sits on a worse square, it is found 59%, 75%, 81% and 87% of the time in the endgame, close
  to other Easy answers. So a quiet move a beginner's rule finds can be Easy, and one only mobility finds is
  Medium.
- Leaving the opponent no move is found often from 1300 up, but such positions are rare in real games. The
  forced pass is unusual for being rare, not for being hard to see; when it comes from a C-square, as in the
  first puzzle below, the C-square is what makes it hard.

No published study of how often human players miss each kind of move was found; the chess work on average
centipawn loss is the nearest. The table above is from the app's own calibration data.

## The two puzzles that started this

- *Black to move, 8 empty squares, Black 18 against White 38.* A7 wins by 4: White then has no move, so Black
  plays twice. A7 is a C-square beside the empty A8, only the fewest-replies rule finds it, and the flip-the-most
  and best-square rules lead away. It was Endgame Easy. Now it is Medium on the scale, the forced pass keeps it
  out of the endgame kind, and the C-square forced pass makes it unusual: Unusual Medium.
- *White to move, Black 33 against White 18.* H5 wins by 8, G1 and H2 by 2; taking the corner at A8 loses by 10.
  Two of the three answers are C-squares beside the empty H1, only the fewest-replies rule finds the set, and
  the corner and best-square rules lead away. It was Endgame Easy. Now it is Medium on the scale, but a Medium
  puzzle may have only two winning moves, and an ordinary endgame with a refused corner is no unusual puzzle,
  so it has left the bank.

## Sources

- British Othello Federation, strategy guide, chapter 2, corners and stable discs:
  https://www.britishothello.org/strategy/2-corners-stable-discs
- British Othello Federation, strategy guide, chapter 3, frontiers and walls, quiet moves, the greedy beginner:
  https://www.britishothello.org/strategy/3-frontiers-and-walls
- British Othello Federation, strategy guide, chapter 5, basic edge play: balanced and unbalanced edges, wedges,
  tempo, giving up a corner for tempo: https://www.britishothello.org/strategy/5-basic-edge-play
- World Othello Federation, books to study, which links Brian Rose's free book (part I for beginners and
  intermediate players, part II on parity, tesuji and advanced endgames):
  https://worldothello.org/about/study-othello/books
- World Othello Federation news, on how many moves ahead players look:
  https://www.worldothello.org/news/448/how-many-moves-ahead-do-i-need-to-calculate-to-play-othello-well
- VOG club strategy glossary: parity, Stoner trap, quiet move, frontier, unbalanced edge, tempo:
  https://vogclub.com/en/s/reversi/strategy/13
- Wikibooks, Reversi strategy: corners, X- and C-squares, mobility, the minimum-disc strategy, parity in regions:
  https://en.wikibooks.org/wiki/Reversi/Strategy
- The app's own calibration: `tools/level-calibration.md`, and the WTHOR database of the Fédération Française
  d'Othello, with ratings from its `joueurs.txt`.
