/* The two JNI calls the bridge uses, so offline_othello_engine.c compiles unchanged. */
#ifndef FAKE_JNI_H
#define FAKE_JNI_H
typedef int jint;
typedef long long jlong;
typedef unsigned char jboolean;
typedef void *jobject;
typedef void *jstring;
typedef int jsize;
typedef int *jintArray;
typedef long long *jlongArray;
#define JNIEXPORT __attribute__((visibility("default")))
#define JNICALL
#define JNI_TRUE 1
#define JNI_FALSE 0
struct JNINativeInterface;
typedef const struct JNINativeInterface *JNIEnv;
struct JNINativeInterface {
	const char *(*GetStringUTFChars)(JNIEnv *, jstring, jboolean *);
	void (*ReleaseStringUTFChars)(JNIEnv *, jstring, const char *);
	jsize (*GetArrayLength)(JNIEnv *, jintArray);
	void (*SetIntArrayRegion)(JNIEnv *, jintArray, jsize, jsize, const jint *);
	void (*SetLongArrayRegion)(JNIEnv *, jlongArray, jsize, jsize, const jlong *);
};
#endif
