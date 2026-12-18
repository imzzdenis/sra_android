#include <jni.h>
#include <pthread.h>
#include <sched.h>
#include <stdatomic.h>
#include <stdio.h>
#include <string.h>
#include <time.h>
#include <unistd.h>
#include <android/log.h>
#include <fluidsynth.h>

#include "sracore.h"

#define LOG_TAG "SraEngine"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

static pthread_mutex_t g_mutex = PTHREAD_MUTEX_INITIALIZER;
static pthread_mutex_t g_status_mutex = PTHREAD_MUTEX_INITIALIZER;
static pthread_t g_thread;
static atomic_int g_running = 0;
static int g_thread_started = 0;

static SraCore *g_sra = NULL;
static SraStatus g_cached_status;
static int g_cached_status_valid = 0;
static fluid_settings_t *g_settings = NULL;
static fluid_synth_t *g_synth = NULL;
static fluid_audio_driver_t *g_adriver = NULL;
static int g_sf_id = -1;
static struct timespec g_start_ts;

static JavaVM *g_jvm = NULL;
static jobject g_callback_obj = NULL;
static jmethodID g_on_update_mid = NULL;
static jmethodID g_on_midi_out_mid = NULL;
static atomic_int g_midi_out_enabled = 0;

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void)reserved;
    g_jvm = vm;
    return JNI_VERSION_1_6;
}

static JNIEnv *acquire_jni_env(int *did_attach) {
    *did_attach = 0;
    if (!g_jvm) return NULL;
    JNIEnv *env = NULL;
    jint res = (*g_jvm)->GetEnv(g_jvm, (void **)&env, JNI_VERSION_1_6);
    if (res == JNI_EDETACHED) {
        if ((*g_jvm)->AttachCurrentThread(g_jvm, &env, NULL) != JNI_OK) return NULL;
        *did_attach = 1;
        return env;
    }
    return (res == JNI_OK) ? env : NULL;
}

static void release_jni_env(int did_attach) {
    if (did_attach && g_jvm) {
        (*g_jvm)->DetachCurrentThread(g_jvm);
    }
}

static void notify_ui_update(void) {
    if (!g_callback_obj || !g_on_update_mid) return;
    int did_attach = 0;
    JNIEnv *env = acquire_jni_env(&did_attach);
    if (!env) return;
    (*env)->CallVoidMethod(env, g_callback_obj, g_on_update_mid);
    release_jni_env(did_attach);
}

static void notify_midi_out(jint packed) {
    if (!g_callback_obj || !g_on_midi_out_mid) return;
    int did_attach = 0;
    JNIEnv *env = acquire_jni_env(&did_attach);
    if (!env) return;
    (*env)->CallVoidMethod(env, g_callback_obj, g_on_midi_out_mid, packed);
    release_jni_env(did_attach);
}

static void sync_status_cache_locked(void) {
    SraStatus tmp;
    int ok = (g_sra != NULL) ? sracore_get_status(g_sra, &tmp) : 0;
    pthread_mutex_lock(&g_status_mutex);
    if (ok) {
        g_cached_status = tmp;
        g_cached_status_valid = 1;
    } else {
        memset(&g_cached_status, 0, sizeof(g_cached_status));
        g_cached_status_valid = 0;
    }
    pthread_mutex_unlock(&g_status_mutex);
}

static void on_state_cb(SraCore *sra, void *userdata) {
    (void)sra;
    (void)userdata;
    sync_status_cache_locked();
    notify_ui_update();
}

static long get_elapsed_usec(void) {
    struct timespec now;
    clock_gettime(CLOCK_MONOTONIC, &now);
    long sec = (long)(now.tv_sec - g_start_ts.tv_sec);
    long nsec = (long)(now.tv_nsec - g_start_ts.tv_nsec);
    return sec * 1000000L + nsec / 1000L;
}

static void on_timer_cb(SraCore *sra, void *userdata) {
    (void)userdata;
    sracore_set_now_usec(sra, get_elapsed_usec());
}

static void on_error_cb(SraCore *sra, int code, void *userdata) {
    (void)sra;
    (void)userdata;
    LOGE("sracore error code: %d", code);
}

static void dispatch_midi_to_fluidsynth(const SRABYTE msg[3], int len) {
    if (!g_synth || len <= 0) return;

    SRABYTE status = msg[0];
    if (status >= 0xF0) return; /* Skip system realtime/clock for synth */

    int ch = status & 0x0F;
    int type = status & 0xF0;

    switch (type) {
        case 0x80:
            if (len >= 2) fluid_synth_noteoff(g_synth, ch, msg[1] & 0x7F);
            break;
        case 0x90:
            if (len >= 3) {
                int key = msg[1] & 0x7F;
                int vel = msg[2] & 0x7F;
                if (vel == 0) {
                    fluid_synth_noteoff(g_synth, ch, key);
                } else {
                    fluid_synth_noteon(g_synth, ch, key, vel);
                }
            }
            break;
        case 0xB0:
            if (len >= 3) fluid_synth_cc(g_synth, ch, msg[1] & 0x7F, msg[2] & 0x7F);
            break;
        case 0xC0:
            if (len >= 2) fluid_synth_program_change(g_synth, ch, msg[1] & 0x7F);
            break;
        case 0xE0:
            if (len >= 3) {
                int val = (msg[1] & 0x7F) | ((msg[2] & 0x7F) << 7);
                fluid_synth_pitch_bend(g_synth, ch, val);
            }
            break;
        default:
            break;
    }
}

static void drain_sra_to_synth(void) {
    if (!g_sra) return;
    SRABYTE msg[3];
    int len;
    int out_on = atomic_load(&g_midi_out_enabled);
    while ((len = sracore_drain_output(g_sra, msg)) > 0) {
        dispatch_midi_to_fluidsynth(msg, len);
        if (out_on) {
            jint packed = ((jint)(msg[0] & 0xFF))
                        | (((jint)(len >= 2 ? (msg[1] & 0xFF) : 0)) << 8)
                        | (((jint)(len >= 3 ? (msg[2] & 0xFF) : 0)) << 16)
                        | (((jint)(len & 0x03)) << 24);
            notify_midi_out(packed);
        }
    }
}

static void *engine_thread_fn(void *arg) {
    (void)arg;
    JNIEnv *env = NULL;
    int attached = 0;
    if (g_jvm && (*g_jvm)->AttachCurrentThread(g_jvm, &env, NULL) == JNI_OK) {
        attached = 1;
    }

    while (atomic_load(&g_running)) {
        int ahead = 0;
        pthread_mutex_lock(&g_mutex);
        if (g_sra) {
            sracore_step(g_sra);
            drain_sra_to_synth();
            sync_status_cache_locked();
            ahead = sracore_is_ahead(g_sra);
        }
        pthread_mutex_unlock(&g_mutex);

        if (ahead) {
            usleep(1000);
        } else {
            sched_yield();
        }
    }

    if (attached && g_jvm) {
        (*g_jvm)->DetachCurrentThread(g_jvm);
    }
    return NULL;
}

static void cleanup_locked(void) {
    if (g_adriver) {
        delete_fluid_audio_driver(g_adriver);
        g_adriver = NULL;
    }
    if (g_synth) {
        delete_fluid_synth(g_synth);
        g_synth = NULL;
    }
    if (g_settings) {
        delete_fluid_settings(g_settings);
        g_settings = NULL;
    }
    g_sf_id = -1;

    if (g_sra) {
        sracore_destroy(g_sra);
        g_sra = NULL;
    }
}

JNIEXPORT jboolean JNICALL
Java_com_nazomusic_sra_SraEngine_nativeInit(JNIEnv *env, jobject thiz, jstring workDir, jint channel, jint offset) {
    if (g_thread_started) {
        return JNI_TRUE;
    }

    if (workDir) {
        const char *cdir = (*env)->GetStringUTFChars(env, workDir, NULL);
        if (cdir) {
            chdir(cdir);
            (*env)->ReleaseStringUTFChars(env, workDir, cdir);
        }
    }

    if (g_callback_obj) {
        (*env)->DeleteGlobalRef(env, g_callback_obj);
        g_callback_obj = NULL;
    }
    g_callback_obj = (*env)->NewGlobalRef(env, thiz);
    jclass cls = (*env)->GetObjectClass(env, thiz);
    g_on_update_mid = cls ? (*env)->GetMethodID(env, cls, "onEngineUpdate", "()V") : NULL;
    g_on_midi_out_mid = cls ? (*env)->GetMethodID(env, cls, "onMidiOutput", "(I)V") : NULL;

    clock_gettime(CLOCK_MONOTONIC, &g_start_ts);

    pthread_mutex_lock(&g_mutex);

    g_settings = new_fluid_settings();
    if (!g_settings) {
        cleanup_locked();
        pthread_mutex_unlock(&g_mutex);
        return JNI_FALSE;
    }

    /* Use Oboe driver (automatically selects low-latency AAudio on Android 8.1+) */
    fluid_settings_setstr(g_settings, "audio.driver", "oboe");
    fluid_settings_setstr(g_settings, "audio.oboe.performance-mode", "LowLatency");
    fluid_settings_setint(g_settings, "synth.polyphony", 128);
    fluid_settings_setnum(g_settings, "synth.gain", 0.8);

    g_synth = new_fluid_synth(g_settings);
    if (!g_synth) {
        LOGE("Failed to create FluidSynth instance");
        cleanup_locked();
        pthread_mutex_unlock(&g_mutex);
        return JNI_FALSE;
    }

    g_adriver = new_fluid_audio_driver(g_settings, g_synth);
    if (!g_adriver) {
        LOGE("Failed to create FluidSynth Oboe/AAudio audio driver");
        cleanup_locked();
        pthread_mutex_unlock(&g_mutex);
        return JNI_FALSE;
    }

    g_sra = sracore_create();
    if (!g_sra) {
        LOGE("Failed to create SraCore instance");
        cleanup_locked();
        pthread_mutex_unlock(&g_mutex);
        return JNI_FALSE;
    }

    SraCallbacks cb;
    memset(&cb, 0, sizeof(cb));
    cb.on_chord = on_state_cb;
    cb.on_tempo = on_state_cb;
    cb.on_time_sig = on_state_cb;
    cb.on_beat = on_state_cb;
    cb.on_timer = on_timer_cb;
    cb.on_error = on_error_cb;

    sracore_set_callbacks(g_sra, &cb);
    sracore_set_channel(g_sra, (int)channel, (int)offset);

    if (sracore_init(g_sra) != 0) {
        LOGE("sracore_init failed");
        cleanup_locked();
        sync_status_cache_locked();
        pthread_mutex_unlock(&g_mutex);
        return JNI_FALSE;
    }

    sync_status_cache_locked();
    pthread_mutex_unlock(&g_mutex);

    atomic_store(&g_running, 1);
    if (pthread_create(&g_thread, NULL, engine_thread_fn, NULL) != 0) {
        LOGE("Failed to start engine thread");
        atomic_store(&g_running, 0);
        pthread_mutex_lock(&g_mutex);
        cleanup_locked();
        pthread_mutex_unlock(&g_mutex);
        return JNI_FALSE;
    }
    g_thread_started = 1;

    LOGI("SraEngine initialized with FluidSynth (Oboe/AAudio)");
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_nazomusic_sra_SraEngine_nativeDestroy(JNIEnv *env, jobject thiz) {
    (void)thiz;

    if (g_thread_started) {
        atomic_store(&g_running, 0);
        pthread_join(g_thread, NULL);
        g_thread_started = 0;
    }

    pthread_mutex_lock(&g_mutex);
    cleanup_locked();
    sync_status_cache_locked();
    if (g_callback_obj) {
        (*env)->DeleteGlobalRef(env, g_callback_obj);
        g_callback_obj = NULL;
    }
    g_on_update_mid = NULL;
    g_on_midi_out_mid = NULL;
    atomic_store(&g_midi_out_enabled, 0);
    pthread_mutex_unlock(&g_mutex);
}

JNIEXPORT jboolean JNICALL
Java_com_nazomusic_sra_SraEngine_nativeLoadSoundFont(JNIEnv *env, jobject thiz, jstring path) {
    (void)thiz;
    if (!path) return JNI_FALSE;

    const char *cpath = (*env)->GetStringUTFChars(env, path, NULL);
    if (!cpath) return JNI_FALSE;

    pthread_mutex_lock(&g_mutex);
    jboolean ok = JNI_FALSE;
    if (g_synth) {
        if (g_sf_id >= 0) {
            fluid_synth_sfunload(g_synth, g_sf_id, 1);
            g_sf_id = -1;
        }
        int id = fluid_synth_sfload(g_synth, cpath, 1);
        if (id >= 0) {
            g_sf_id = id;
            ok = JNI_TRUE;
            LOGI("Loaded SoundFont: %s (id=%d)", cpath, id);
        } else {
            LOGE("Failed to load SoundFont: %s", cpath);
        }
    }
    pthread_mutex_unlock(&g_mutex);

    (*env)->ReleaseStringUTFChars(env, path, cpath);
    return ok;
}

JNIEXPORT jboolean JNICALL
Java_com_nazomusic_sra_SraEngine_nativeLoadStyleMemory(JNIEnv *env, jobject thiz, jbyteArray data) {
    (void)thiz;
    if (!data) return JNI_FALSE;

    jsize len = (*env)->GetArrayLength(env, data);
    if (len <= 0) return JNI_FALSE;

    jbyte *bytes = (*env)->GetByteArrayElements(env, data, NULL);
    if (!bytes) return JNI_FALSE;

    pthread_mutex_lock(&g_mutex);
    jboolean ok = JNI_FALSE;
    if (g_sra) {
        if (sracore_load_style_memory(g_sra, bytes, (size_t)len, SRA_SRC_AUTO)) {
            ok = JNI_TRUE;
        }
        sync_status_cache_locked();
    }
    pthread_mutex_unlock(&g_mutex);

    (*env)->ReleaseByteArrayElements(env, data, bytes, JNI_ABORT);
    return ok;
}

JNIEXPORT jboolean JNICALL
Java_com_nazomusic_sra_SraEngine_nativeCommand(JNIEnv *env, jobject thiz, jint cmd) {
    (void)env;
    (void)thiz;

    pthread_mutex_lock(&g_mutex);
    jboolean ok = JNI_FALSE;
    if (g_sra && cmd >= 0 && cmd < SRA_CMD_COUNT) {
        ok = sracore_command(g_sra, (SraCommand)cmd) ? JNI_TRUE : JNI_FALSE;
        drain_sra_to_synth();
        sync_status_cache_locked();
    }
    pthread_mutex_unlock(&g_mutex);
    return ok;
}

JNIEXPORT jboolean JNICALL
Java_com_nazomusic_sra_SraEngine_nativeSetTempo(JNIEnv *env, jobject thiz, jint bpm) {
    (void)env;
    (void)thiz;

    pthread_mutex_lock(&g_mutex);
    jboolean ok = JNI_FALSE;
    if (g_sra) {
        ok = sracore_set_tempo(g_sra, (int)bpm) ? JNI_TRUE : JNI_FALSE;
        sync_status_cache_locked();
    }
    pthread_mutex_unlock(&g_mutex);
    return ok;
}

JNIEXPORT void JNICALL
Java_com_nazomusic_sra_SraEngine_nativeMidiIn(JNIEnv *env, jobject thiz, jint status, jint data1, jint data2) {
    (void)env;
    (void)thiz;

    pthread_mutex_lock(&g_mutex);
    if (g_sra) {
        sracore_midi_in(g_sra, (SRABYTE)(status & 0xFF), (SRABYTE)(data1 & 0x7F), (SRABYTE)(data2 & 0x7F));
        drain_sra_to_synth();
        sync_status_cache_locked();
    }
    pthread_mutex_unlock(&g_mutex);
}

JNIEXPORT void JNICALL
Java_com_nazomusic_sra_SraEngine_nativeMidiCtrlIn(JNIEnv *env, jobject thiz, jint status, jint data1, jint data2) {
    (void)env;
    (void)thiz;

    pthread_mutex_lock(&g_mutex);
    if (g_sra) {
        sracore_midi_ctrl_in(g_sra, (SRABYTE)(status & 0xFF), (SRABYTE)(data1 & 0x7F), (SRABYTE)(data2 & 0x7F));
        drain_sra_to_synth();
        sync_status_cache_locked();
    }
    pthread_mutex_unlock(&g_mutex);
}

JNIEXPORT void JNICALL
Java_com_nazomusic_sra_SraEngine_nativeSetEffects(JNIEnv *env, jobject thiz,
                                                  jint reverbLevel, jint reverbRoom, jint chorusLevel) {
    (void)env;
    (void)thiz;

    int revLvl = (reverbLevel < 0) ? 0 : (reverbLevel > 100 ? 100 : reverbLevel);
    int revRm  = (reverbRoom  < 0) ? 0 : (reverbRoom  > 100 ? 100 : reverbRoom);
    int choLvl = (chorusLevel < 0) ? 0 : (chorusLevel > 100 ? 100 : chorusLevel);

    pthread_mutex_lock(&g_mutex);
    if (g_synth) {
        fluid_synth_reverb_on(g_synth, -1, revLvl > 0 ? 1 : 0);
        fluid_synth_set_reverb_group_level(g_synth, -1, revLvl / 100.0);
        fluid_synth_set_reverb_group_roomsize(g_synth, -1, revRm / 100.0);

        fluid_synth_chorus_on(g_synth, -1, choLvl > 0 ? 1 : 0);
        fluid_synth_set_chorus_group_level(g_synth, -1, (choLvl / 100.0) * 5.0);
    }
    pthread_mutex_unlock(&g_mutex);
}

JNIEXPORT void JNICALL
Java_com_nazomusic_sra_SraEngine_nativeSetSplitPoint(JNIEnv *env, jobject thiz, jint note) {
    (void)env;
    (void)thiz;

    pthread_mutex_lock(&g_mutex);
    if (g_sra) {
        sracore_set_split_point(g_sra, (int)note);
    }
    pthread_mutex_unlock(&g_mutex);
}

JNIEXPORT void JNICALL
Java_com_nazomusic_sra_SraEngine_nativeSetMidiOutEnabled(JNIEnv *env, jobject thiz, jboolean enabled) {
    (void)env;
    (void)thiz;
    atomic_store(&g_midi_out_enabled, enabled ? 1 : 0);
}

JNIEXPORT jstring JNICALL
Java_com_nazomusic_sra_SraEngine_nativeGetStatus(JNIEnv *env, jobject thiz, jintArray outInts) {
    (void)thiz;
    SraStatus st;
    memset(&st, 0, sizeof(st));

    pthread_mutex_lock(&g_status_mutex);
    int ok = g_cached_status_valid;
    if (ok) {
        st = g_cached_status;
    }
    pthread_mutex_unlock(&g_status_mutex);

    if (!ok) {
        return (*env)->NewStringUTF(env, "||");
    }

    if (outInts != NULL && (*env)->GetArrayLength(env, outInts) >= 18) {
        jint vals[18] = {
            st.style_loaded,
            st.playing,
            st.sync_start,
            st.fadeout,
            st.tempo,
            st.beats_per_bar,
            st.note_value,
            st.current_beat,
            st.current_bar,
            st.total_bars,
            st.active_slot,
            st.part_drum,
            st.part_acc_bass,
            st.part_acc,
            st.part_mbass,
            st.last_error,
            st.fill_pending,
            st.ie_pending
        };
        (*env)->SetIntArrayRegion(env, outInts, 0, 18, vals);
    }

    char text[64];
    snprintf(text, sizeof(text), "%s|%s|%s", st.style_name, st.chord_name, st.beat_str);
    return (*env)->NewStringUTF(env, text);
}
