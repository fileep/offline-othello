/* Host-side test build: the real offline_othello_engine.c plus a tiny C library. */
#include "offline_othello_engine.c"

extern double js_pow(double, double);
extern double js_log(double);
extern double js_exp(double);
extern double js_now_ms(void);
extern void js_exit(int) __attribute__((noreturn));
extern void js_print(const char *);

FILE *stdin = (FILE *) 1, *stdout = (FILE *) 2, *stderr = (FILE *) 3;
int errno;

/* Heap: bump allocator with an exact-size free list, enough for release cycles. */
extern unsigned char __heap_base;
typedef struct Block { size_t size; struct Block *next; } Block;
static unsigned char *heap_top = NULL;
static Block *free_list = NULL;
#define PAGE 65536u

__attribute__((export_name("heap_used"))) unsigned heap_used(void) { return heap_top ? (unsigned) (heap_top - &__heap_base) : 0; }

void *malloc(size_t n)
{
	Block *b, **link;
	unsigned char *p;
	n = (n + 15) & ~(size_t) 15;
	for (link = &free_list; (b = *link) != NULL; link = &b->next) {
		if (b->size == n) { *link = b->next; return (unsigned char *) b + 16; }
	}
	if (heap_top == NULL) heap_top = (unsigned char *) (((size_t) &__heap_base + 15) & ~(size_t) 15);
	p = heap_top;
	heap_top += n + 16;
	if ((size_t) heap_top > __builtin_wasm_memory_size(0) * PAGE) {
		size_t need = ((size_t) heap_top - __builtin_wasm_memory_size(0) * PAGE + PAGE - 1) / PAGE;
		if (__builtin_wasm_memory_grow(0, need) == (size_t) -1) { heap_top = p; return NULL; }
	}
	((Block *) p)->size = n;
	return p + 16;
}
void free(void *q)
{
	if (q) { Block *b = (Block *) ((unsigned char *) q - 16); b->next = free_list; free_list = b; }
}
void *memset(void *d, int c, size_t n) { return __builtin_memset(d, c, n); }
void *memcpy(void *d, const void *s, size_t n) { return __builtin_memcpy(d, s, n); }
void *memmove(void *d, const void *s, size_t n) { return __builtin_memmove(d, s, n); }
void *calloc(size_t a, size_t b) { void *p = malloc(a * b); if (p) memset(p, 0, a * b); return p; }
void *realloc(void *q, size_t n) { void *p = malloc(n); if (p && q) memcpy(p, q, n); free(q); return p; }
size_t strlen(const char *s) { size_t n = 0; while (s[n]) n++; return n; }
int strcmp(const char *a, const char *b) { while (*a && *a == *b) { a++; b++; } return (unsigned char) *a - (unsigned char) *b; }

/* One in-memory file: the eval weights. */
static unsigned char *file_data;
static size_t file_size, file_pos;
__attribute__((export_name("file_alloc"))) void *file_alloc(unsigned n) { file_data = malloc(n); file_size = n; return file_data; }
FILE *fopen(const char *p, const char *m) { (void) p; (void) m; file_pos = 0; return (FILE *) 9; }
int fclose(FILE *f) { (void) f; return 0; }
size_t fread(void *d, size_t s, size_t n, FILE *f)
{
	size_t bytes = s * n; (void) f;
	if (bytes > file_size - file_pos) { n = (file_size - file_pos) / s; bytes = s * n; }
	memcpy(d, file_data + file_pos, bytes); file_pos += bytes; return n;
}
int stat(const char *p, struct stat *i) { (void) p; i->st_mode = S_IFREG; i->st_size = (long long) file_size; return 0; }

int fprintf(FILE *f, const char *fmt, ...) { if (f == stderr) js_print(fmt); return 0; }
int printf(const char *fmt, ...) { (void) fmt; return 0; }
int vfprintf(FILE *f, const char *fmt, va_list a) { (void) a; if (f == stderr) js_print(fmt); return 0; }
int fflush(FILE *f) { (void) f; return 0; }
int fputs(const char *s, FILE *f) { (void) s; (void) f; return 0; }
int fputc(int c, FILE *f) { (void) f; return c; }
int putc(int c, FILE *f) { (void) f; return c; }
int puts(const char *s) { (void) s; return 0; }
int putchar(int c) { return c; }
void exit(int code) { js_exit(code); }
void abort(void) { js_exit(134); }

double pow(double a, double b) { return js_pow(a, b); }
double log(double a) { return js_log(a); }
double exp(double a) { return js_exp(a); }
double sqrt(double a) { return __builtin_sqrt(a); }
double floor(double a) { return __builtin_floor(a); }
double ceil(double a) { return __builtin_ceil(a); }
double fabs(double a) { return __builtin_fabs(a); }

int clock_gettime(int id, struct timespec *t) { double ms = js_now_ms(); (void) id; t->tv_sec = (time_t) (ms / 1000.0); t->tv_nsec = (long) ((ms - 1000.0 * (double) t->tv_sec) * 1e6); return 0; }
int gettimeofday(struct timeval *t, struct timezone *z) { double ms = js_now_ms(); (void) z; t->tv_sec = (time_t) (ms / 1000.0); t->tv_usec = (long) ((ms - 1000.0 * (double) t->tv_sec) * 1e3); return 0; }
time_t time(time_t *t) { time_t now = (time_t) (js_now_ms() / 1000.0); if (t) *t = now; return now; }
clock_t clock(void) { return (clock_t) js_now_ms(); }
int getrusage(int w, struct rusage *r) { double ms = js_now_ms(); (void) w; r->ru_utime.tv_sec = (time_t) (ms / 1000.0); r->ru_utime.tv_usec = 0; r->ru_stime.tv_sec = 0; r->ru_stime.tv_usec = 0; return 0; }

int pthread_mutex_init(pthread_mutex_t *m, const pthread_mutexattr_t *a) { (void) m; (void) a; return 0; }
int pthread_mutex_destroy(pthread_mutex_t *m) { (void) m; return 0; }
int pthread_mutex_lock(pthread_mutex_t *m) { (void) m; return 0; }
int pthread_mutex_unlock(pthread_mutex_t *m) { (void) m; return 0; }
int pthread_cond_init(pthread_cond_t *c, const pthread_condattr_t *a) { (void) c; (void) a; return 0; }
int pthread_cond_destroy(pthread_cond_t *c) { (void) c; return 0; }

static const char *get_utf(JNIEnv *e, jstring s, jboolean *c) { (void) e; (void) c; return (const char *) s; }
static void release_utf(JNIEnv *e, jstring s, const char *c) { (void) e; (void) s; (void) c; }
static jint engine_out_values[128];
static jlong engine_report_values[REPORT_VALUES];
static int out_length = 16;
static jsize array_length(JNIEnv *e, jintArray a) { (void) e; return (void *) a == (void *) engine_report_values ? REPORT_VALUES : out_length; }
static void set_region(JNIEnv *e, jintArray a, jsize s, jsize n, const jint *v) { (void) e; memcpy(a + s, v, (size_t) n * sizeof (jint)); }
static void set_long_region(JNIEnv *e, jlongArray a, jsize s, jsize n, const jlong *v) { (void) e; memcpy(a + s, v, (size_t) n * sizeof (jlong)); }
static const struct JNINativeInterface iface = { get_utf, release_utf, array_length, set_region, set_long_region };
static JNIEnv env = &iface;

__attribute__((export_name("engine_set_out_length"))) void engine_set_out_length(int n) { out_length = n; }
__attribute__((export_name("engine_report_read"))) int engine_report_read(void) { return Java_app_offlineothello_engine_EdaxNative_nativeReport(&env, NULL, engine_report_values); }
__attribute__((export_name("engine_report"))) double engine_report(int i) { return (double) engine_report_values[i]; }
__attribute__((export_name("engine_out"))) int engine_out(int i) { return engine_out_values[i]; }
__attribute__((export_name("engine_review"))) int engine_review(long long player, long long opponent, int level, long long time_ms, long long nodes, int threads, int hash_bits, int square)
{
	return Java_app_offlineothello_engine_EdaxNative_nativeReviewMove(&env, NULL, player, opponent, level, time_ms, nodes, threads, hash_bits, square, engine_out_values);
}
__attribute__((export_name("engine_rank"))) int engine_rank(long long player, long long opponent, int level, long long time_ms, long long nodes, int threads, int hash_bits, int max_loss)
{
	return Java_app_offlineothello_engine_EdaxNative_nativeRankMoves(&env, NULL, player, opponent, level, time_ms, nodes, threads, hash_bits, max_loss, engine_out_values);
}

__attribute__((export_name("engine_init"))) int engine_init(void)
{
	return Java_app_offlineothello_engine_EdaxNative_nativeInit(&env, NULL, (jstring) "eval.dat");
}
__attribute__((export_name("engine_search"))) int engine_search(long long player, long long opponent, int level, long long time_ms, long long nodes, int threads, int hash_bits)
{
	return Java_app_offlineothello_engine_EdaxNative_nativeSearch(&env, NULL, player, opponent, level, time_ms, nodes, threads, hash_bits);
}
__attribute__((export_name("engine_score"))) int engine_score(void) { return search_state ? search_state->result->score : 9999; }
__attribute__((export_name("engine_depth"))) int engine_depth(void) { return search_state ? search_state->result->depth : -1; }
__attribute__((export_name("engine_stop"))) void engine_stop(void) { Java_app_offlineothello_engine_EdaxNative_nativeStop(&env, NULL); }
__attribute__((export_name("engine_move_now"))) void engine_move_now(void) { Java_app_offlineothello_engine_EdaxNative_nativeMoveNow(&env, NULL); }
__attribute__((export_name("engine_release"))) void engine_release(void) { Java_app_offlineothello_engine_EdaxNative_nativeRelease(&env, NULL); }
