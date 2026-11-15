/* Just enough of a C library to run Edax under WebAssembly for host-side testing. */
#ifndef MINILIBC_H
#define MINILIBC_H
#include <stddef.h>
#include <stdarg.h>
#include <stdbool.h>
#include <limits.h>
#include <stdint.h>

typedef struct FILE FILE;
extern FILE *stdin, *stdout, *stderr;
#define EOF (-1)
#define EXIT_FAILURE 1
#define EXIT_SUCCESS 0
#define RAND_MAX 2147483647
#define SEEK_SET 0
#define SEEK_END 2
FILE *fopen(const char *, const char *);
int fclose(FILE *);
size_t fread(void *, size_t, size_t, FILE *);
size_t fwrite(const void *, size_t, size_t, FILE *);
int fprintf(FILE *, const char *, ...);
int printf(const char *, ...);
int sprintf(char *, const char *, ...);
int snprintf(char *, size_t, const char *, ...);
int vfprintf(FILE *, const char *, va_list);
int vsnprintf(char *, size_t, const char *, va_list);
int vprintf(const char *, va_list);
int sscanf(const char *, const char *, ...);
int fscanf(FILE *, const char *, ...);
int fflush(FILE *);
int fputs(const char *, FILE *);
int fputc(int, FILE *);
int putc(int, FILE *);
int getc(FILE *);
int ungetc(int, FILE *);
int getchar(void);
int puts(const char *);
int putchar(int);
char *fgets(char *, int, FILE *);
int feof(FILE *);
int ferror(FILE *);
int fseek(FILE *, long, int);
long ftell(FILE *);
void rewind(FILE *);
int fileno(FILE *);
void perror(const char *);
int remove(const char *);
int rename(const char *, const char *);

void *malloc(size_t);
void free(void *);
void *calloc(size_t, size_t);
void *realloc(void *, size_t);
void exit(int) __attribute__((noreturn));
void abort(void) __attribute__((noreturn));
int atoi(const char *);
long atol(const char *);
long long atoll(const char *);
double atof(const char *);
long strtol(const char *, char **, int);
unsigned long strtoul(const char *, char **, int);
long long strtoll(const char *, char **, int);
unsigned long long strtoull(const char *, char **, int);
double strtod(const char *, char **);
void qsort(void *, size_t, size_t, int (*)(const void *, const void *));
int rand(void);
void srand(unsigned);
char *getenv(const char *);
int abs(int);
long labs(long);
long long llabs(long long);
int system(const char *);

void *memcpy(void *, const void *, size_t);
void *memmove(void *, const void *, size_t);
void *memset(void *, int, size_t);
int memcmp(const void *, const void *, size_t);
void *memchr(const void *, int, size_t);
size_t strlen(const char *);
int strcmp(const char *, const char *);
int strncmp(const char *, const char *, size_t);
int strcasecmp(const char *, const char *);
int strncasecmp(const char *, const char *, size_t);
char *strcpy(char *, const char *);
char *strncpy(char *, const char *, size_t);
char *strcat(char *, const char *);
char *strncat(char *, const char *, size_t);
char *strchr(const char *, int);
char *strrchr(const char *, int);
char *strstr(const char *, const char *);
char *strdup(const char *);
char *strerror(int);
char *strtok(char *, const char *);
size_t strspn(const char *, const char *);
size_t strcspn(const char *, const char *);

extern int errno;
#define ENOMEM 12
#define EINVAL 22
#define EINTR 4
#define EBUSY 16
#define EAGAIN 11
#define ERANGE 34

typedef long long time_t;
typedef long long clock_t;
#define CLOCKS_PER_SEC 1000
struct tm { int tm_sec, tm_min, tm_hour, tm_mday, tm_mon, tm_year, tm_wday, tm_yday, tm_isdst; };
struct timespec { time_t tv_sec; long tv_nsec; };
struct timeval { time_t tv_sec; long tv_usec; };
struct timezone { int tz_minuteswest, tz_dsttime; };
#define CLOCK_MONOTONIC 1
#define CLOCK_REALTIME 0
#define CLOCK_PROCESS_CPUTIME_ID 2
time_t time(time_t *);
clock_t clock(void);
struct tm *localtime(const time_t *);
struct tm *gmtime(const time_t *);
size_t strftime(char *, size_t, const char *, const struct tm *);
char *asctime(const struct tm *);
char *ctime(const time_t *);
int clock_gettime(int, struct timespec *);
int gettimeofday(struct timeval *, struct timezone *);
int nanosleep(const struct timespec *, struct timespec *);

double pow(double, double);
double log(double);
double log2(double);
double log10(double);
double exp(double);
double sqrt(double);
double floor(double);
double ceil(double);
double fabs(double);
double round(double);
double trunc(double);
double fmod(double, double);
long lrint(double);
long long llrint(double);

int isspace(int);
int isdigit(int);
int isalpha(int);
int isalnum(int);
int isupper(int);
int islower(int);
int isprint(int);
int ispunct(int);
int isxdigit(int);
int tolower(int);
int toupper(int);

typedef void (*sighandler_t)(int);
sighandler_t signal(int, sighandler_t);
int raise(int);
#define SIGINT 2
#define SIGSEGV 11
#define SIGABRT 6
#define SIGFPE 8
#define SIGILL 4
#define SIGTERM 15
#define SIG_DFL ((sighandler_t)0)
#define SIG_IGN ((sighandler_t)1)

long sysconf(int);
#define _SC_NPROCESSORS_ONLN 84
#define _SC_NPROCESSORS_CONF 83
unsigned int sleep(unsigned int);
int usleep(unsigned int);
int isatty(int);
int access(const char *, int);
char *getcwd(char *, size_t);
int chdir(const char *);
#define STDIN_FILENO 0
#define F_OK 0

struct rusage { struct timeval ru_utime, ru_stime; long ru_maxrss; };
#define RUSAGE_SELF 0
int getrusage(int, struct rusage *);
struct stat { int st_mode; long long st_size; };
#define S_IFMT 0170000
#define S_IFREG 0100000
#define S_IFDIR 0040000
#define S_ISREG(m) (((m) & S_IFMT) == S_IFREG)
#define S_ISDIR(m) (((m) & S_IFMT) == S_IFDIR)
int stat(const char *, struct stat *);
int mkdir(const char *, int);
int get_nprocs(void);
int get_nprocs_conf(void);
int sched_yield(void);
typedef struct { unsigned long bits[8]; } cpu_set_t;
#define CPU_ZERO(s) ((void)(s))
#define CPU_SET(c, s) ((void)(s))
int sched_setaffinity(int, size_t, const cpu_set_t *);
int sched_getaffinity(int, size_t, cpu_set_t *);

typedef int pthread_t;
typedef int pthread_mutex_t;
typedef int pthread_cond_t;
typedef int pthread_attr_t;
typedef int pthread_mutexattr_t;
typedef int pthread_condattr_t;
#define PTHREAD_MUTEX_INITIALIZER 0
#define PTHREAD_COND_INITIALIZER 0
int pthread_create(pthread_t *, const pthread_attr_t *, void *(*)(void *), void *);
int pthread_join(pthread_t, void **);
int pthread_detach(pthread_t);
pthread_t pthread_self(void);
int pthread_mutex_init(pthread_mutex_t *, const pthread_mutexattr_t *);
int pthread_mutex_destroy(pthread_mutex_t *);
int pthread_mutex_lock(pthread_mutex_t *);
int pthread_mutex_trylock(pthread_mutex_t *);
int pthread_mutex_unlock(pthread_mutex_t *);
int pthread_cond_init(pthread_cond_t *, const pthread_condattr_t *);
int pthread_cond_destroy(pthread_cond_t *);
int pthread_cond_wait(pthread_cond_t *, pthread_mutex_t *);
int pthread_cond_signal(pthread_cond_t *);
int pthread_cond_broadcast(pthread_cond_t *);
int pthread_setaffinity_np(pthread_t, size_t, const cpu_set_t *);

#define assert(x) ((void)0)
#endif
