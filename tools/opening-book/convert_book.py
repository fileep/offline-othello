"""Converts Egaroucid's opening book (book.egbk3) into Offline Othello's compact asset, book.dat.

    python -I convert_book.py BOOK.egbk3 OUTPUT.dat [--plies N] [--loss D]
    python -I convert_book.py BOOK.egbk3 --stats

The input is treated as untrusted data: every field is range-checked and nothing in it is executed.
The output depends only on the input and the options, so the same book always gives the same bytes.
Needs Python 3 and NumPy (made with Python 3.12 and NumPy 2.5). See README.md for both file formats.
"""

import argparse
import struct
import sys

import numpy as np

# Egaroucid's file: a 9-byte magic (its reader compares it with "DICUORAGE"), version 3, a u32 count.
EGBK3_MAGICS = (b"DICUORAGE", b"EGAROUCID")
EGBK3_VERSION = 3
EGBK3_HEADER = 14
EGBK3_RECORD = np.dtype([
    ("player", "<u8"), ("opponent", "<u8"), ("value", "i1"), ("level", "i1"), ("lines", "<u4"),
    ("leaf_value", "i1"), ("leaf_move", "i1"), ("leaf_level", "i1"),
])

# book.dat, little-endian: magic, version, plies covered, max loss, a zero byte, position count, move count.
OUT_MAGIC = b"FFBK"
OUT_VERSION = 1
OUT_HEADER = struct.Struct("<4sBBBxII")

MAX_SCORE = 64
UNKNOWN = -128  # no score for this move
STATS_PLIES = 40
CHUNK = 65536


def u64(value):
    return np.uint64(value)


NOT_FILE_A = u64(0xFEFEFEFEFEFEFEFE)
NOT_FILE_H = u64(0x7F7F7F7F7F7F7F7F)
START_BLACK = 0x0000000810000000
START_WHITE = 0x0000001008000000

# Egaroucid puts a1 in the most significant bit and Offline Othello in bit 0, so every bitboard is bit-reversed.
BIT_REVERSE = np.array([int(f"{b:08b}"[::-1], 2) for b in range(256)], dtype=np.uint8)


def from_egaroucid(boards):
    """Egaroucid bitboards (h8 = bit 0) as Offline Othello bitboards (a1 = bit 0)."""
    raw = np.ascontiguousarray(boards, dtype="<u8").view(np.uint8).reshape(-1, 8)
    return np.ascontiguousarray(BIT_REVERSE[raw[:, ::-1]]).view("<u8").reshape(-1).astype(np.uint64)


# ---- Board rules on arrays of bitboards, mirroring Bitboards in game/Position.kt ----

def step(bits, direction):
    if direction == 0:
        return (bits << u64(1)) & NOT_FILE_A
    if direction == 1:
        return (bits >> u64(1)) & NOT_FILE_H
    if direction == 2:
        return bits << u64(8)
    if direction == 3:
        return bits >> u64(8)
    if direction == 4:
        return (bits << u64(9)) & NOT_FILE_A
    if direction == 5:
        return (bits << u64(7)) & NOT_FILE_H
    if direction == 6:
        return (bits >> u64(7)) & NOT_FILE_A
    return (bits >> u64(9)) & NOT_FILE_H


def legal_moves(player, opponent):
    empty = ~(player | opponent)
    moves = np.zeros_like(player)
    for direction in range(8):
        line = step(player, direction) & opponent
        for _ in range(5):
            line |= step(line, direction) & opponent
        moves |= step(line, direction)
    return moves & empty


def flips(square, player, opponent):
    flipped = np.zeros_like(player)
    start = np.array([1 << square], dtype=np.uint64)
    for direction in range(8):
        line = np.zeros_like(player)
        alive = np.ones(player.shape, dtype=bool)
        cursor = step(start, direction)[0]
        while cursor:
            mine = (player & cursor) != 0
            theirs = (opponent & cursor) != 0
            flipped |= np.where(alive & mine, line, u64(0))
            alive &= theirs
            line |= np.where(alive, cursor, u64(0))
            cursor = step(np.array([cursor], dtype=np.uint64), direction)[0]
    return flipped


def popcount(bits):
    raw = np.ascontiguousarray(bits).view(np.uint8).reshape(-1, 8)
    return np.unpackbits(raw, axis=1).sum(axis=1, dtype=np.int64)


def mirror_files(x):
    x = ((x >> u64(1)) & u64(0x5555555555555555)) | ((x & u64(0x5555555555555555)) << u64(1))
    x = ((x >> u64(2)) & u64(0x3333333333333333)) | ((x & u64(0x3333333333333333)) << u64(2))
    return ((x >> u64(4)) & u64(0x0F0F0F0F0F0F0F0F)) | ((x & u64(0x0F0F0F0F0F0F0F0F)) << u64(4))


def reverse_bytes(x):
    return x.byteswap()


def transpose(x):
    t = u64(0x0F0F0F0F00000000) & (x ^ (x << u64(28)))
    x = x ^ (t ^ (t >> u64(28)))
    t = u64(0x3333000033330000) & (x ^ (x << u64(14)))
    x = x ^ (t ^ (t >> u64(14)))
    t = u64(0x5500550055005500) & (x ^ (x << u64(7)))
    return x ^ (t ^ (t >> u64(7)))


def images(x):
    """Bitboards.transform(x, s) for s in 0..7: bit 0 mirrors files, bit 1 reverses ranks, bit 2 transposes."""
    m = mirror_files(x)
    v = reverse_bytes(x)
    vm = reverse_bytes(m)
    return (x, m, v, vm, transpose(x), transpose(m), transpose(v), transpose(vm))


def canonical(player, opponent):
    """The smallest image of (player, opponent) compared as signed longs, the first symmetry on ties."""
    players = images(player)
    opponents = images(opponent)
    best = np.zeros(player.shape, dtype=np.int8)
    best_player = players[0].copy()
    best_opponent = opponents[0].copy()
    for symmetry in range(1, 8):
        p = players[symmetry].view(np.int64)
        o = opponents[symmetry].view(np.int64)
        bp = best_player.view(np.int64)
        better = (p < bp) | ((p == bp) & (o < best_opponent.view(np.int64)))
        best_player = np.where(better, players[symmetry], best_player)
        best_opponent = np.where(better, opponents[symmetry], best_opponent)
        best = np.where(better, np.int8(symmetry), best)
    return best_player, best_opponent, best


def mix(z):
    z = (z ^ (z >> u64(30))) * u64(0xBF58476D1CE4E5B9)
    z = (z ^ (z >> u64(27))) * u64(0x94D049BB133111EB)
    return z ^ (z >> u64(31))


def key_hash(player, opponent):
    """AssetOpeningBook.hash of a canonical (player, opponent) pair, as signed longs."""
    with np.errstate(over="ignore"):
        return mix(player ^ mix(opponent ^ u64(0x9E3779B97F4A7C15))).view(np.int64)


# ---- Reading the Egaroucid book ----

class Book:
    """Every valid record, in canonical form and sorted by key hash."""

    def __init__(self, path):
        with open(path, "rb") as handle:
            data = handle.read()
        if len(data) < EGBK3_HEADER or data[:9] not in EGBK3_MAGICS:
            sys.exit("error: not an Egaroucid book (bad magic)")
        if data[9] != EGBK3_VERSION:
            sys.exit(f"error: unsupported egbk version {data[9]}")
        (count,) = struct.unpack_from("<I", data, 10)
        if len(data) != EGBK3_HEADER + count * EGBK3_RECORD.itemsize:
            sys.exit(f"error: the header says {count} records, which does not match the file size")
        records = np.frombuffer(data, dtype=EGBK3_RECORD, count=count, offset=EGBK3_HEADER)

        player = from_egaroucid(records["player"])
        opponent = from_egaroucid(records["opponent"])
        value = records["value"].astype(np.int64)
        valid = ((player & opponent) == 0) & (np.abs(value) <= MAX_SCORE) & (popcount(player | opponent) >= 4)
        self.stats = {"records": count, "rejected": int(count - valid.sum())}
        player, opponent, value = player[valid], opponent[valid], value[valid]
        level = records["level"][valid].astype(np.int64)

        # Leaf moves (the best move not in the book) are not used, as Egaroucid itself only plays registered
        # moves from its book, but checking that they are legal confirms the board orientation.
        leaf_cell = records["leaf_move"][valid].astype(np.int64)
        has_leaf = (leaf_cell >= 0) & (leaf_cell < 64)
        leaf_square = (63 - np.where(has_leaf, leaf_cell, 0)).astype(np.uint64)  # Egaroucid counts cells from h8
        on_legal = ((legal_moves(player, opponent) >> leaf_square) & u64(1)) != 0
        self.stats["leaf moves"] = int(has_leaf.sum())
        self.stats["illegal leaf moves"] = int((has_leaf & ~on_legal).sum())

        cp, co, symmetry = canonical(player, opponent)
        self.stats["stored in another orientation"] = int((symmetry != 0).sum())

        # Duplicates: keep the highest level, then the first record, as Egaroucid keeps the higher level.
        order = np.lexsort((np.arange(len(cp)), -level, co, cp))
        first = np.ones(len(order), dtype=bool)
        first[1:] = (cp[order][1:] != cp[order][:-1]) | (co[order][1:] != co[order][:-1])
        keep = order[first]
        self.stats["duplicates"] = int(len(order) - len(keep))

        hashes = key_hash(cp[keep], co[keep])
        by_hash = keep[np.argsort(hashes, kind="stable")]
        self.hash = key_hash(cp[by_hash], co[by_hash])
        self.stats["hash collisions"] = int((self.hash[1:] == self.hash[:-1]).sum())
        self.player = cp[by_hash]
        self.opponent = co[by_hash]
        self.value = value[by_hash]
        self.ply = popcount(self.player | self.opponent) - 4
        self.queried = None  # a list to collect every looked-up canonical position in

    def lookup(self, player, opponent):
        """The book value of each position for its side to move, or UNKNOWN."""
        cp, co, _ = canonical(player, opponent)
        if self.queried is not None:
            self.queried.append((cp, co))
        hashes = key_hash(cp, co)
        at = np.minimum(np.searchsorted(self.hash, hashes), len(self.hash) - 1)
        found = (self.hash[at] == hashes) & (self.player[at] == cp) & (self.opponent[at] == co)
        return np.where(found, self.value[at], UNKNOWN)


# ---- Scoring moves from the book ----

def final_margin(player, opponent):
    """Disc margin for player at the end of the game, empty squares going to the winner."""
    mine = popcount(player)
    theirs = popcount(opponent)
    empties = 64 - mine - theirs
    return np.where(mine > theirs, mine - theirs + empties, np.where(mine < theirs, mine - theirs - empties, 0))


def move_scores(book, rows):
    """An (n, 64) array: each move's score for the side to move, from the book value of its result, or UNKNOWN."""
    player, opponent = book.player[rows], book.opponent[rows]
    scores = np.full((len(rows), 64), UNKNOWN, dtype=np.int8)
    legal = legal_moves(player, opponent)
    for square in range(64):
        at = np.nonzero((legal >> u64(square)) & u64(1))[0]
        if len(at) == 0:
            continue
        p, o = player[at], opponent[at]
        flipped = flips(square, p, o)
        mover = p | flipped | u64(1 << square)
        other = o & ~flipped
        replies = legal_moves(other, mover) != 0
        passes = ~replies & (legal_moves(mover, other) != 0)
        result = final_margin(mover, other)
        if replies.any():
            value = book.lookup(other[replies], mover[replies])
            result[replies] = np.where(value == UNKNOWN, UNKNOWN, -value)
        if passes.any():
            # Egaroucid stores the board after a pass, so the same side is to move again.
            result[passes] = book.lookup(mover[passes], other[passes])
        scores[at, square] = result
    return scores


def score_positions(book, plies):
    """Rows of book positions before the ply limit, and their move scores."""
    rows = np.nonzero(book.ply < plies)[0]
    parts = [move_scores(book, rows[i:i + CHUNK]) for i in range(0, len(rows), CHUNK)]
    return rows, np.concatenate(parts) if parts else np.zeros((0, 64), dtype=np.int8)


def kept_moves(scores, loss):
    known = scores != UNKNOWN
    best = np.where(known, scores, np.int8(UNKNOWN)).max(axis=1).astype(np.int64)
    return known & (scores >= best[:, None] - loss), best


def write_dat(path, book, plies, loss):
    rows, scores = score_positions(book, plies)
    kept, best = kept_moves(scores, loss)
    stored = kept.any(axis=1)
    checks = {
        "positions before the limit": len(rows),
        "positions with no move in the book (left out)": int((~stored).sum()),
        "value is not the best move's score": int((stored & (best != book.value[rows])).sum()),
    }
    rows, scores, kept = rows[stored], scores[stored], kept[stored]

    # Each position's moves, best first, then by square.
    row_of, square_of = np.nonzero(kept)
    score_of = scores[row_of, square_of]
    order = np.lexsort((square_of, -score_of, row_of))
    moves = np.empty((len(order), 2), dtype=np.int8)
    moves[:, 0] = square_of[order]
    moves[:, 1] = score_of[order]
    starts = np.zeros(len(rows) + 1, dtype="<u4")
    starts[1:] = np.cumsum(kept.sum(axis=1))

    with open(path, "wb") as handle:
        handle.write(OUT_HEADER.pack(OUT_MAGIC, OUT_VERSION, plies, loss, len(rows), len(moves)))
        handle.write(book.hash[rows].astype("<i8").tobytes())
        handle.write(starts.tobytes())
        handle.write(moves.tobytes())
    size = OUT_HEADER.size + 12 * len(rows) + 4 + 2 * len(moves)
    print(f"wrote {path}: {len(rows)} positions, {len(moves)} moves, {size} bytes")
    print(f"checks: {checks}")
    counts = np.bincount(book.ply[rows], minlength=plies)
    print("positions by ply: " + " ".join(str(int(c)) for c in counts))


def print_stats(book, loss):
    """Asset size for each ply limit, to choose --plies, and a wider hash collision check."""
    book.queried = []
    rows, scores = score_positions(book, STATS_PLIES)
    players = np.concatenate([book.player] + [p for p, _ in book.queried])
    opponents = np.concatenate([book.opponent] + [o for _, o in book.queried])
    book.queried = None
    order = np.lexsort((opponents, players))
    players, opponents = players[order], opponents[order]
    distinct = np.ones(len(players), dtype=bool)
    distinct[1:] = (players[1:] != players[:-1]) | (opponents[1:] != opponents[:-1])
    hashes = np.sort(key_hash(players[distinct], opponents[distinct]))
    print(f"hash collisions among {int(distinct.sum())} distinct book positions and their children: "
          f"{int((hashes[1:] == hashes[:-1]).sum())}")
    kept, _best = kept_moves(scores, loss)
    stored = kept.any(axis=1)
    ply = book.ply[rows]
    positions = moves = 0
    print("plies  positions  stored    moves  asset size")
    for limit in range(STATS_PLIES):
        here = ply == limit
        positions += int((here & stored).sum())
        moves += int(kept[here].sum())
        size = OUT_HEADER.size + 12 * positions + 4 + 2 * moves
        print(f"{limit + 1:5d}  {int(here.sum()):9d}  {positions:6d}  {moves:7d}  {size / 1e6:6.2f} MB")


def check_start(book):
    black = np.array([START_BLACK], dtype=np.uint64)
    white = np.array([START_WHITE], dtype=np.uint64)
    print(f"start position value {int(book.lookup(black, white)[0])}")
    for square in [19, 26, 37, 44]:
        flipped = flips(square, black, white)
        child = book.lookup(white & ~flipped, black | flipped | u64(1 << square))
        print(f"  {'abcdefgh'[square & 7]}{(square >> 3) + 1}: child value {int(child[0])}")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("book", help="Egaroucid book.egbk3")
    parser.add_argument("output", nargs="?", help="where to write book.dat")
    parser.add_argument("--plies", type=int, default=29, help="the book answers the first N moves of a game")
    parser.add_argument("--loss", type=int, default=2, help="keep moves within this many discs of the best")
    parser.add_argument("--stats", action="store_true", help="print the size for each ply limit instead")
    args = parser.parse_args()
    if not 1 <= args.plies <= 60 or not 0 <= args.loss <= MAX_SCORE:
        sys.exit("error: --plies must be 1..60 and --loss 0..64")
    if not args.stats and args.output is None:
        sys.exit("error: give an output file or --stats")

    book = Book(args.book)
    print(f"read {len(book.hash)} positions: {book.stats}")
    if book.stats["hash collisions"]:
        sys.exit("error: two book positions share a hash")
    check_start(book)
    if args.stats:
        print_stats(book, args.loss)
    else:
        write_dat(args.output, book, args.plies, args.loss)


if __name__ == "__main__":
    main()
