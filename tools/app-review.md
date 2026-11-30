# App review: suggested changes

Written on 15 November 2026 by a review session, for the main session to act on. Nothing in the app was changed.

**What was reviewed.** The working tree as it stood at about 23:45, uncommitted changes included. Line numbers refer to that state.

**How.**
- Read the UI and view-model code (`ui/`, `game/`, `data/`).
- Looked at about 70 of the renders in `app/build/screens`.
- Ran 22 extra renders and 6 behaviour checks in a scratch copy of the project (Robolectric, fake engine), covering settings combinations the project's own renders skip.
- Surveyed what chess, Othello and Go apps offer in their review modes.

**Not checked.** Anything on a phone, the real engine's timing, the camera, animations in motion, TalkBack.

## 1. Bugs

Items 1 and 3 to 8 were reproduced in the scratch copy. Item 2 is what the project's own test asserts today. Items 9 to 11 are read from the code or seen in an existing render.

1. **Cards under the board lose their buttons below the bottom bar.** The area under the board scrolls, but nothing shows that it does. Undo and Hint are disabled while a card is up, so the game looks frozen.

   | Screen | Size and settings | What is hidden |
   |---|---|---|
   | Learning mode mistake card | 360×640, defaults, after "Show better" | All three buttons |
   | Learning mode mistake card | 320×568, defaults | Buttons clipped, then hidden after "Show better" |
   | Learning mode mistake card | 412×800 with Engine diagnostics, the evaluation bar and a clock on | Everything after the first two lines |
   | Result card | 320×568, defaults | Buttons half hidden |
   | Result card on an analysis board | 412×800 | Half of "Save game", all of Play again and Main menu |
   | Game review | 360×640 | Second summary line cut; Previous/Next mistake and Explore below the fold |
   | Game review | 320×568 | The move headline and verdict as well |

   The room under the board is fixed in `GameScreen.kt:89-96` and `148-208`. Options: show a card as an overlay anchored above the action bar, or scroll it into view when it appears; hide the analysis controls and the diagnostics panel while a card is up; give the reserved evaluation-bar band to the card when the bar is off.

2. **A game lost on time counts in "Hardcore wins by level" even when it was not hardcore.** `timeUp()` calls `statsStore.record` directly (`AppViewModel.kt:614-618`), while `resign()` and `recordResult()` go through `recordLevel`, which checks `hardcoreWholeGame`. `TimedGameTest.runningOutOfTimeLosesAndCountsLikeAResignation` asserts the current behaviour and needs changing with it.

3. **Restart after turning hardcore on mid-game never counts.** `restart()` (`AppViewModel.kt:544-571`) keeps `hardcore = true` but leaves `hardcoreWholeGame = false`, so the next game, hardcore from its first move, stays out of the table. Set `hardcoreWholeGame = it.hardcore` there.

4. **A hardcore game is recorded at whatever level it ended on.** Played at level 1 until three squares were left, then switched to 30: the result landed under level 30 and nothing under level 1. Either lock the level in hardcore or clear `hardcoreWholeGame` in `changeDifficulty` (`AppViewModel.kt:692-704`).

5. **"Saved to Past games" sticks on an analysis board.** After Save game, Play again and a second finished game, the card still says saved and the second game cannot be kept. `restart()` and `undo()` do not reset `analysisSaved`.

6. **Undo after a game has ended, then Resign, files the game twice in Past games.** `resign()` archives without looking at `resultRecorded` (`AppViewModel.kt:583-587`). More generally, Undo stays enabled after a counted game ends: the replayed ending can say "You win!" while the statistics and Past games keep the first result. Suggest disabling Undo once a counted game is over and keeping it on analysis boards.

7. **Review: "Legal moves" and "Move scores" together put a dot behind every number.** The game screen masks the dots (`GameScreen.kt:134`); the review passes every legal move (`ReviewScreen.kt:202`) and then draws the scores on top (`:209`).

8. **Play again never re-rolls a Random colour.** `restart()` keeps `human`. Twelve presses with Play as Random gave White every time.

9. **Back on the Restart or Resign confirmation closes the whole game menu**, not just the question. The main menu and Statistics add a `BackHandler` for their confirmations; the game menu does not (`GameScreen.kt:100-102`, `927-950`).

10. **At the largest text size the "Game review" title is cut mid-letter** (`devices/large-text-review.png`). It is already at its 10sp floor, so shorten it to "Review" or let it end in an ellipsis.

11. **The Reset statistics question undersells what it does.** It says wins, losses and draws; it also clears the Lifetime card, and it leaves puzzles alone (`MenuScreens.kt:1020-1022`).

## 2. Back and navigation

Back does the expected thing on the main menu, the sub-screens, the game (closes the menu, else leaves with the game saved), the review, puzzles, the tutorial and the photo flow. The exceptions:

1. **Analysis board opened from Game Analysis.** Back and "Return to main menu" both go to the main menu, skipping the set-up board, and the moves played are dropped without a word (`exitToMenu`, `AppViewModel.kt:710-727`). Suggest Back returns to the set-up board, which still holds its position, with "Main menu" kept in the menu.
2. **"Return to main menu" in a game does not say the game is kept.** A first-time player cannot tell whether it costs them the game. Suggest "Save and exit" in a game, and "Close analysis" on an analysis board, where the moves really are discarded.
3. **A past day's puzzle.** Back leaves Puzzles altogether rather than returning to the Past days list it was opened from.

## 3. Labels and first use

1. **"Game Analysis" opens a board editor.** Three names are in play: Game Analysis (the menu entry and the editor's title), Analysis (the board), and Game review. Suggest "Analysis board" on the menu, "Set up a position" as the editor's title, "Analyse this position" on its button, and "Review" kept for finished games.
2. **Engine, Computer opponent, Against the engine.** Pick one; "Computer" is the plainer word.
3. **Two players.** The switch sits in the Difficulty heading, greys the card, and the button still says "New game". Suggest an opponent choice at the top of the card (Computer / Two players) and a button that says what it starts.
4. **Per-game options are scattered.** Hardcore is on the start card, in Settings and in the game menu. Timed games is in Settings and the game menu but not on the start card. Suggest level, colour, hardcore and timed all on the start card, and no Game section in Settings.
5. **Training in Settings and Assists in the game menu** are the same switches under two names.
6. **The review's rings have no legend.** Gold is the best move and red the move played, which only the verdict text reveals.
7. **"Explore from here"** would read more plainly as "Play on from here".
8. **Past days opens with "Solved 0 of 316 days"** for a new player.

## 4. Game review and analysis

### Layout

The review board is far smaller than the game board, because `ReviewScreen.kt:92-96` and `183-184` keep 546dp for everything else.

| Screen | Board in a game | Board in the review |
|---|---|---|
| Phone, 412×800 | 372dp wide | 238dp wide (64% of that) |
| Tablet, landscape | 68% of the height | 30% of the height |

Suggested shape: a full-width board; the verdict in one line right under it; Previous and Next mistake folded into the transport row; the two accuracy lines shown once (a summary row or the menu) rather than under every move; side-by-side panes in landscape.

### What other apps give a learner that this one does not

| Feature | Who has it | Here now | Suggestion |
|---|---|---|---|
| A reason in words | Chess.com, Reversiology, FlipSight | Numbers only: "Mistake, loses 7. Best was E2 (+4)" | One line from cheap facts: moves left to the opponent after each choice, a corner handed over, a square beside an empty corner. `PuzzleTheme` lessons and `PuzzleGrade` rules already hold most of the wording |
| Find the better move yourself | Chess.com Retry, Lichess, Reversiology, Reversatile | "Best move" only hides the ring; the board cannot be tapped | At each mistake, let a tap be a guess, say whether it is best, then reveal |
| More label tiers | Chess.com, KaTrain | Best, Good, Mistake (6+), Blunder (10+), so a 5-disc loss reads "Good, loses 5" | Add Inaccuracy for 2 to 5, and flag a move that turns a won endgame into a draw or loss |
| Mistakes marked on the graph | Reversiology, AI Sensei | A plain line | A dot per mistake, tappable |
| Opening names | Egaroucid, KifuBox, Reversiology, WZebra | None | Show the name in the review and on the analysis board |
| Teaching overlays | Reversiology (danger squares, stable discs, frontier), Egaroucid (stable discs) | None, though the tutorial teaches "options beat discs" | An optional count of each side's moves; stable discs |
| Bring in a game from elsewhere | Reversatile, KifuBox, Egaroucid | Copy moves out only; a photo gives a position, not a game | "Paste moves" on the set-up board, opening straight into the review |
| Review a hand-entered game | n/a | A finished analysis board has no Review button unless the computer was on (`GameScreen.kt:585`) | Show Review there too |
| Kept analysis and trends | Chess.com Insights, KifuBox, Saio | Every open re-analyses the game; Past games rows show no accuracy | Store the result with the game, show accuracy in the list, and add discs lost per move by phase to Statistics |

Already here and worth keeping as they are: the graph with tap and drag, next and previous mistake, playing on from any position, values on every legal square, the best-move switch, copying the moves, replay speeds, favourites, and a board that never moves. Two complaints about other apps to keep avoiding: a summary screen in front of the moves, and limits on free reviews.

### Smaller points

- The final position's headline gives the score but not who won, the level or the date.
- The analysis board's result card has no Review button for a game played by hand (see the table).

## 5. Things to remove or tuck away

1. **Engine diagnostics.** Move it out of Training into an Advanced section at the bottom of Settings, or drop it. Its reserved panel is also what pushes the cards off screen in bug 1.
2. **Rotate and mirror buttons** on the analysis board. Move them into the game menu.
3. **The level slider and the Timed game switch in the game menu.** Changing level mid-game is what causes bug 4, and starting a clock mid-game is an odd thing to want. Without them and the minutes field the menu drops from eleven controls to eight.
4. **The minutes text field.** Offer a few presets (1, 3, 5, 10, 20) with a custom entry.
5. **"Export all games"** sits above the list as the most prominent thing on Past games. Move it to the bottom.

## 6. Legibility

1. **Score chips.** In dark mode the black disc is dark on a dark chip and reads as an empty ring; in light mode the white disc has the same problem (`DiscIcon`, `Board.kt:462-480`). Put the disc on a small board-coloured tile, or give it a heavier rim.
2. **Review board.** Its size makes the move scores small; see section 4.
3. **Dots behind scores** in the review; see bug 7.

The board themes, large text and light mode otherwise read well in every render looked at.

## 7. Other gaps

1. **Starting level.** The default is 10, which `Difficulty.kt:136-138` places near a 1,300 tournament rating. Someone fresh from the rules tutorial will be beaten badly. Suggest the tutorial's last step asks how much they have played and sets the level, and offers Learning mode there.
2. **The by-level record covers hardcore games only**, so a player who never uses hardcore sees "None yet" for good. Suggest recording every counted game by level and marking the hardcore ones.
3. **A past game cannot be deleted.**
4. **Nothing suggests moving up or down a level** after a run of wins or losses.

## Sources for the comparison

- Chess.com move classification: https://support.chess.com/en/articles/8572705-how-are-moves-classified-what-is-a-blunder-or-brilliant-etc
- Egaroucid usage: https://www.egaroucid.nyanyan.dev/en/usage/
- Reversiology: https://killedbyapixel.github.io/Reversiology
- Reversatile: https://github.com/oers/reversatile
- KaTrain: https://github.com/sanderland/katrain
- AI Sensei: https://www.ai-sensei.com/faq
