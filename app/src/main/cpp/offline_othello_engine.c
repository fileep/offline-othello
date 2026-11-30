/*
 * JNI bridge between Offline Othello and the Edax search engine.
 *
 * Copyright (C) Offline Othello contributors. GPL-3.0, like the Edax source it links
 * against (see edax/LICENSE).
 *
 * Unity build of the parts of Edax a search needs, the same way edax/all.c
 * gathers the whole program. The opening book, protocols and command line are
 * left out.
 */

#include "edax/options.c"
#include "edax/util.c"
#include "edax/stats.c"
#include "edax/bit.c"
#include "edax/board.c"
#include "edax/move.c"
#include "edax/eval.c"
#include "edax/hash.c"
#include "edax/ybwc.c"
#include "edax/search.c"
#include "edax/endgame.c"
#include "edax/midgame.c"
#include "edax/root.c"

#include <jni.h>
#include <pthread.h>
#include <sched.h>
#include <stdbool.h>
#include <stdlib.h>
#include <sys/stat.h>

/* Only referenced by the command line option parser. */
void usage(void) {}

/* Defined by the protocol front ends left out above. Zeroed means never open. */
Log engine_log;
Log xboard_log;

/* Size of the packed weights Edax reads, from the header layout in eval_open. */
#define EVAL_HEADER_BYTES 28
#define EVAL_PACKED_WEIGHTS 114364

#define NO_MOVE_FOUND (-1)
#define MAX_RANKED_MOVES 60
#define REVIEW_VALUES 3

/* Layout of the report array read by SearchStatus.fromReport. */
enum {
	REPORT_STATE,
	REPORT_DEPTH,
	REPORT_SELECTIVITY,
	REPORT_SCORE,
	REPORT_MOVE,
	REPORT_NODES,
	REPORT_TIME_MS,
	REPORT_EMPTIES,
	REPORT_THREADS,
	REPORT_HASH_BITS,
	REPORT_TARGET_DEPTH,
	REPORT_TARGET_SELECTIVITY,
	REPORT_LINE_LENGTH,
	REPORT_LINE
};
#define MAX_REPORT_LINE 60
#define REPORT_VALUES (REPORT_LINE + MAX_REPORT_LINE)
#define REPORT_RUNNING 1
#define REPORT_FINISHED 2
/* Finished, but stopped part way through an iteration, so its deepest result is not proven. */
#define REPORT_CUT_SHORT 3

static Search *search_state = NULL;
static int search_threads = 0;
static int search_hash_bits = 0;
static bool tables_ready = false;

/* Guards search_state and the report against nativeStop or nativeReport arriving while a search ends. */
static pthread_mutex_t stop_lock = PTHREAD_MUTEX_INITIALIZER;
static bool search_running = false;

/* Set by nativeMoveNow until the next request: no further searches, answer with what is known. */
static bool move_now = false;

/*
 * A node budget, when given, replaces the clock. With options.nps set, Edax's search_clock reports
 * nodes searched divided by nps instead of the time, so its usual per-move time checks stop the
 * search once the budget is spent, keeping the best move found just as a time-out does. At one
 * node per virtual millisecond the budget is the move time Edax is given.
 */
#define NODES_PER_VIRTUAL_MS 1.0

static void set_effort(Search *search, long long time_ms, long long nodes)
{
	if (nodes > 0) {
		options.nps = NODES_PER_VIRTUAL_MS;
		search_set_move_time(search, nodes);
	} else {
		options.nps = 0;
		search_set_move_time(search, time_ms);
	}
}

static bool moving_now(void)
{
	bool now;

	pthread_mutex_lock(&stop_lock);
	now = move_now;
	pthread_mutex_unlock(&stop_lock);
	return now;
}

/*
 * A request can run several searches, but after the first the move list is
 * restricted, so the first search's answer is the one reported.
 */
static jlong held_report[REPORT_VALUES];
static bool report_held = false;
static bool held_cut_short = false;
static bool run_active = false;
static unsigned long long finished_nodes = 0;
static long long request_started = 0;
static int request_empties = 0;

/*
 * task_free only joins workers it sees running and signals them without the
 * lock, so a worker still starting could outlive its mutex or miss the signal.
 * Stopping them here first leaves task_free nothing to race with.
 */
static void stop_workers(Search *search)
{
	TaskStack *stack = search->tasks;
	int i;

	for (i = 1; i < stack->n; ++i) {
		Task *task = stack->task + i;

		while (!task->loop) sched_yield();
		lock(task);
		task->loop = false;
		condition_signal(task);
		unlock(task);
		thread_join(task->thread);
	}
}

static void destroy_search(void)
{
	if (search_state != NULL) {
		stop_workers(search_state);
		search_free(search_state);
		mm_free(search_state);
		search_state = NULL;
	}
}

/*
 * search_set_task_number leaves search->task pointing into the freed task
 * array, so a change of thread count or hash size gets a fresh Search instead.
 */
static bool prepare_search(int threads, int hash_bits)
{
	if (search_state != NULL && threads == search_threads && hash_bits == search_hash_bits) {
		return true;
	}
	destroy_search();

	options.n_task = threads;
	options.hash_table_size = hash_bits;
	search_state = (Search *) mm_malloc(sizeof (Search));
	if (search_state == NULL) return false;
	search_init(search_state);
	search_state->options.verbosity = 0;
	search_threads = threads;
	search_hash_bits = hash_bits;
	return true;
}

static bool limits_valid(int level, int threads, int hash_bits)
{
	return level >= 0 && level <= 60 && threads >= 1 && threads < MAX_THREADS && hash_bits >= 10 && hash_bits <= 26;
}

static void read_result(Search *search, jlong *report)
{
	Result *result = search->result;
	int i, length;

	spin_lock(result);
	report[REPORT_DEPTH] = result->depth;
	report[REPORT_SELECTIVITY] = selectivity_table[result->selectivity].percent;
	report[REPORT_SCORE] = result->score;
	report[REPORT_MOVE] = result->move;
	length = MIN(result->pv.n_moves, MAX_REPORT_LINE);
	report[REPORT_LINE_LENGTH] = length;
	for (i = 0; i < length; ++i) report[REPORT_LINE + i] = result->pv.move[i];
	spin_unlock(result);

	report[REPORT_EMPTIES] = request_empties;
	report[REPORT_THREADS] = search_threads;
	report[REPORT_HASH_BITS] = search_hash_bits;
	report[REPORT_TARGET_DEPTH] = search->options.depth;
	report[REPORT_TARGET_SELECTIVITY] = selectivity_table[search->options.selectivity].percent;
}

/* Call with stop_lock held and a search_state that is still alive. */
static void fill_report(Search *search, jlong *report, int state)
{
	if (!report_held) read_result(search, report);
	else if (report != held_report) memcpy(report, held_report, sizeof held_report);
	report[REPORT_STATE] = state;
	report[REPORT_NODES] = (jlong) (finished_nodes + (run_active ? search_count_nodes(search) : 0));
	report[REPORT_TIME_MS] = real_clock() - request_started;
}

static void begin_request(Search *search)
{
	Result *result = search->result;

	pthread_mutex_lock(&stop_lock);
	search_running = true;
	move_now = false;
	report_held = false;
	held_cut_short = false;
	run_active = false;
	finished_nodes = 0;
	request_started = real_clock();
	request_empties = search->eval.n_empties;

	spin_lock(result);
	result->depth = -1;
	result->selectivity = 0;
	result->move = NOMOVE;
	result->pv.n_moves = 0;
	spin_unlock(result);
	pthread_mutex_unlock(&stop_lock);
}

static void run_search(Search *search)
{
	pthread_mutex_lock(&stop_lock);
	run_active = true;
	pthread_mutex_unlock(&stop_lock);

	search_run(search);

	pthread_mutex_lock(&stop_lock);
	run_active = false;
	finished_nodes += search_count_nodes(search);
	if (!report_held) {
		read_result(search, held_report);
		/* Edax stops cleanly between iterations; a time-out lands inside one, after its first moves. */
		held_cut_short = search->stop == STOP_TIMEOUT;
		report_held = true;
	}
	pthread_mutex_unlock(&stop_lock);
}

static void end_request(Search *search)
{
	pthread_mutex_lock(&stop_lock);
	if (report_held) fill_report(search, held_report, held_cut_short ? REPORT_CUT_SHORT : REPORT_FINISHED);
	search_running = false;
	pthread_mutex_unlock(&stop_lock);
}

/* eval_open exits the process on a bad file, so reject one before it gets there. */
static bool eval_file_usable(const char *path)
{
	struct stat info;
	const long long needed = EVAL_HEADER_BYTES + 2LL * EVAL_N_2PLY * EVAL_PACKED_WEIGHTS * (long long) sizeof (short);

	return stat(path, &info) == 0 && S_ISREG(info.st_mode) && (long long) info.st_size >= needed;
}

JNIEXPORT jboolean JNICALL
Java_app_offlineothello_engine_EdaxNative_nativeInit(JNIEnv *env, jobject thiz, jstring eval_path)
{
	const char *path;
	bool usable;

	(void) thiz;
	path = (*env)->GetStringUTFChars(env, eval_path, NULL);
	if (path == NULL) return JNI_FALSE;

	usable = eval_file_usable(path);
	if (usable) {
		if (!tables_ready) {
			options.verbosity = 0;
			options.noise = 60;
			options.cpu_affinity = false;
			bit_init();
			edge_stability_init();
			statistics_init();
			search_global_init();
			tables_ready = true;
		}
		eval_open(path);
	}
	(*env)->ReleaseStringUTFChars(env, eval_path, path);
	return usable ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_app_offlineothello_engine_EdaxNative_nativeSearch(JNIEnv *env, jobject thiz, jlong player, jlong opponent,
	jint level, jlong time_ms, jlong nodes, jint threads, jint hash_bits)
{
	Board board;
	Search *search;
	int move;
	unsigned long long legal;

	(void) env;
	(void) thiz;
	if (!limits_valid(level, threads, hash_bits)) return NO_MOVE_FOUND;

	board.player = (unsigned long long) player;
	board.opponent = (unsigned long long) opponent;
	legal = get_moves(board.player, board.opponent);
	if (legal == 0) return NO_MOVE_FOUND;

	if (!prepare_search(threads, hash_bits)) return NO_MOVE_FOUND;
	search = search_state;

	search_set_board(search, &board, BLACK);
	search_set_level(search, level, search->eval.n_empties);
	set_effort(search, time_ms, nodes);
	begin_request(search);
	run_search(search);
	end_request(search);

	if (search->stop == STOP_ON_DEMAND) return NO_MOVE_FOUND;

	move = search->result->move;
	if (move >= 0 && move < 64 && (legal & (1ULL << move)) != 0) return move;

	/* Told to move before it had a move, the caller falls back on its own choice. */
	if (moving_now()) return NO_MOVE_FOUND;

	/* A time cap can expire before the first iteration records a move. */
	return first_bit(legal);
}

/*
 * Writes square and score pairs to out, best first, until a move falls more than
 * max_loss discs behind the best or out is full. This is how Edax's own hint
 * command ranks moves: search, exclude the answer, search again.
 */
JNIEXPORT jint JNICALL
Java_app_offlineothello_engine_EdaxNative_nativeRankMoves(JNIEnv *env, jobject thiz, jlong player, jlong opponent,
	jint level, jlong time_ms, jlong nodes, jint threads, jint hash_bits, jint max_loss, jintArray out)
{
	jint ranked[2 * MAX_RANKED_MOVES];
	Board board;
	Search *search;
	unsigned long long legal;
	long long deadline;
	int capacity;
	int count = 0;
	int first_depth = -1;
	int first_selectivity = -1;
	bool stopped = false;

	(void) thiz;
	if (!limits_valid(level, threads, hash_bits) || max_loss < 0) return NO_MOVE_FOUND;

	capacity = MIN((*env)->GetArrayLength(env, out) / 2, MAX_RANKED_MOVES);
	board.player = (unsigned long long) player;
	board.opponent = (unsigned long long) opponent;
	legal = get_moves(board.player, board.opponent);
	if (legal == 0 || capacity < 1) return NO_MOVE_FOUND;

	if (!prepare_search(threads, hash_bits)) return NO_MOVE_FOUND;
	search = search_state;

	search_set_board(search, &board, BLACK);
	search_set_level(search, level, search->eval.n_empties);
	deadline = real_clock() + time_ms;

	begin_request(search);
	while (count < capacity && search->movelist.n_moves > 0 && !moving_now()) {
		/* finished_nodes only changes on this thread, between searches. */
		const long long left = nodes > 0 ? nodes - (long long) finished_nodes : deadline - real_clock();
		int move, score;

		if (count > 0 && left <= 0) break;
		set_effort(search, left > 0 ? left : 1, nodes > 0 ? (left > 0 ? left : 1) : 0);
		search->result->move = NOMOVE;
		run_search(search);
		if (search->stop == STOP_ON_DEMAND) {
			stopped = true;
			break;
		}

		move = search->result->move;
		score = search->result->score;
		if (move < 0 || move >= 64 || (legal & (1ULL << move)) == 0) break;
		/*
		 * A search cut short is not comparable with the ones before it: stopped inside an iteration,
		 * it reports that iteration's depth with a score that is only a bound, and an endgame solve
		 * can stop between iterations at full depth but lower confidence.
		 */
		if (count > 0 && (search->stop == STOP_TIMEOUT || search->result->depth < first_depth
			|| search->result->selectivity < first_selectivity)) break;
		if (count > 0 && ranked[1] - score > max_loss) break;
		if (count == 0) {
			first_depth = search->result->depth;
			first_selectivity = search->result->selectivity;
		}
		ranked[2 * count] = move;
		ranked[2 * count + 1] = score;
		++count;
		movelist_exclude(&search->movelist, move);
	}
	end_request(search);

	if (stopped) return NO_MOVE_FOUND;
	if (count == 0) {
		/* A time cap can expire before the first iteration records a move. */
		ranked[0] = first_bit(legal);
		ranked[1] = 0;
		count = 1;
	}
	(*env)->SetIntArrayRegion(env, out, 0, 2 * count, ranked);
	return count;
}

/*
 * Writes the best square, its score and the score of the given square to out,
 * both scored at the same depth. A second search with every other move excluded
 * gives the score of the given square when it is not the best.
 */
JNIEXPORT jint JNICALL
Java_app_offlineothello_engine_EdaxNative_nativeReviewMove(JNIEnv *env, jobject thiz, jlong player, jlong opponent,
	jint level, jlong time_ms, jlong nodes, jint threads, jint hash_bits, jint square, jintArray out)
{
	jint review[REVIEW_VALUES];
	Board board;
	Search *search;
	Move *move;
	unsigned long long legal;
	long long deadline;
	bool complete;

	(void) thiz;
	if (!limits_valid(level, threads, hash_bits) || square < 0 || square >= 64) return NO_MOVE_FOUND;
	if ((*env)->GetArrayLength(env, out) < REVIEW_VALUES) return NO_MOVE_FOUND;

	board.player = (unsigned long long) player;
	board.opponent = (unsigned long long) opponent;
	legal = get_moves(board.player, board.opponent);
	if ((legal & (1ULL << square)) == 0) return NO_MOVE_FOUND;

	if (!prepare_search(threads, hash_bits)) return NO_MOVE_FOUND;
	search = search_state;
	deadline = real_clock() + time_ms;

	search_set_board(search, &board, BLACK);
	search_set_level(search, level, search->eval.n_empties);
	set_effort(search, time_ms / 2, nodes / 2);
	begin_request(search);
	run_search(search);
	review[0] = search->result->move;
	review[1] = review[2] = search->result->score;
	complete = search->stop != STOP_ON_DEMAND && review[0] >= 0 && review[0] < 64 && (legal & (1ULL << review[0])) != 0;

	/* Told to move now, there is no time left to score the given square. */
	if (complete && review[0] != square && moving_now()) complete = false;

	if (complete && review[0] != square) {
		const long long left = nodes > 0 ? nodes - (long long) finished_nodes : deadline - real_clock();

		search_set_board(search, &board, BLACK);
		search_set_level(search, level, search->eval.n_empties);
		foreach_move(move, search->movelist) {
			if (move->x != square) movelist_exclude(&search->movelist, move->x);
		}
		set_effort(search, left > 0 ? left : 1, nodes > 0 ? (left > 0 ? left : 1) : 0);
		search->result->move = NOMOVE;
		run_search(search);
		review[2] = search->result->score;
		complete = search->stop != STOP_ON_DEMAND && search->result->move == square;
	}
	end_request(search);

	if (!complete) return NO_MOVE_FOUND;
	(*env)->SetIntArrayRegion(env, out, 0, REVIEW_VALUES, review);
	return REVIEW_VALUES;
}

/* Copies what the running or latest search has found to out. Returns false before there is anything to report. */
JNIEXPORT jboolean JNICALL
Java_app_offlineothello_engine_EdaxNative_nativeReport(JNIEnv *env, jobject thiz, jlongArray out)
{
	jlong report[REPORT_VALUES];
	bool known = true;

	(void) thiz;
	if ((*env)->GetArrayLength(env, out) < REPORT_VALUES) return JNI_FALSE;

	pthread_mutex_lock(&stop_lock);
	if (search_running && search_state != NULL) fill_report(search_state, report, REPORT_RUNNING);
	else if (report_held) memcpy(report, held_report, sizeof held_report);
	else known = false;
	pthread_mutex_unlock(&stop_lock);

	if (known) (*env)->SetLongArrayRegion(env, out, 0, REPORT_VALUES, report);
	return known ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_app_offlineothello_engine_EdaxNative_nativeStop(JNIEnv *env, jobject thiz)
{
	(void) env;
	(void) thiz;
	pthread_mutex_lock(&stop_lock);
	if (search_running && search_state != NULL) {
		search_stop_all(search_state, STOP_ON_DEMAND);
	}
	pthread_mutex_unlock(&stop_lock);
}

/*
 * Ends the running request as a time-out would, so its search still answers with the best move
 * found so far, and any further searches the request would have run are skipped.
 */
JNIEXPORT void JNICALL
Java_app_offlineothello_engine_EdaxNative_nativeMoveNow(JNIEnv *env, jobject thiz)
{
	(void) env;
	(void) thiz;
	pthread_mutex_lock(&stop_lock);
	if (search_running && search_state != NULL) {
		move_now = true;
		search_stop_all(search_state, STOP_TIMEOUT);
	}
	pthread_mutex_unlock(&stop_lock);
}

JNIEXPORT void JNICALL
Java_app_offlineothello_engine_EdaxNative_nativeRelease(JNIEnv *env, jobject thiz)
{
	(void) env;
	(void) thiz;
	destroy_search();
	search_threads = 0;
	search_hash_bits = 0;
	if (EVAL_LOADED) {
		eval_close();
		EVAL_LOADED = 0;
	}
}
