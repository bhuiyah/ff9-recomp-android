/* Gamepad: the game reads XInput through XInputDotNetPure (XInputInterface.dll on PC). The
 * platform layer (the APK's input code, or evdev in the headless host) fills ff9_pad. */
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define EXPORT __attribute__((visibility("default")))

typedef struct {
    uint32_t packet;
    uint16_t buttons;          /* XINPUT_GAMEPAD_* bits */
    uint8_t left_trigger, right_trigger;
    int16_t lx, ly, rx, ry;
} XInputRawState;

XInputRawState ff9_pad;
int ff9_pad_connected = 1;
/* A press stays visible for at least MIN_HOLD_NS, so a tap shorter than a frame (or one the
   game's several pad readers would see only once) still registers. */
#include <time.h>
#define MIN_HOLD_NS 80000000LL
static int64_t pressed_at[16];

static int64_t now_ns(void) { struct timespec ts; clock_gettime(CLOCK_MONOTONIC, &ts); return (int64_t)ts.tv_sec * 1000000000LL + ts.tv_nsec; }

EXPORT uint32_t XInputGamePadGetState(uint32_t player, XInputRawState *s) {
    if (player != 0 || !ff9_pad_connected) return 1167;   /* ERROR_DEVICE_NOT_CONNECTED */
    *s = ff9_pad;
    int64_t t = now_ns();
    for (int i = 0; i < 16; i++)
        if (!(s->buttons & (1u << i)) && pressed_at[i] && t - __atomic_load_n(&pressed_at[i], __ATOMIC_ACQUIRE) < MIN_HOLD_NS)
            s->buttons |= (uint16_t)(1u << i);
    return 0;
}

/* the game's rumble (both motors, 0..1): the APK reads it (nativeRumble) and drives a vibrator.
   The game's vibration player (vib.VIB_service) sends a level on every tick whose sample is above
   zero but nothing on ticks whose sample is zero, and nothing when a field changes or its caller
   stops running; on the PS1 the pad's motor buffer was rewritten every frame, so those gaps were
   silence. A level the game hasn't repeated for RUMBLE_HOLD_NS is therefore treated as off. */
volatile float ff9_rumble_left, ff9_rumble_right;
static int64_t rumble_at;
static int rumble_stale_logged;
#define RUMBLE_HOLD_NS 200000000LL
EXPORT void XInputGamePadSetState(uint32_t player, float left, float right) {
    if (player != 0) return;
    if ((left > 0) != (ff9_rumble_left > 0) || (right > 0) != (ff9_rumble_right > 0)) printf("rumble %.2f %.2f\n", left, right);
    ff9_rumble_left = left;
    ff9_rumble_right = right;
    __atomic_store_n(&rumble_at, now_ns(), __ATOMIC_RELEASE);
}
/* the motors' levels now (0..1 each): 0 once the game has stopped repeating its level */
void ff9_rumble_now(float *left, float *right) {
    float l = ff9_rumble_left, r = ff9_rumble_right;
    if (l > 0 || r > 0) {
        if (now_ns() - __atomic_load_n(&rumble_at, __ATOMIC_ACQUIRE) > RUMBLE_HOLD_NS) {
            if (!rumble_stale_logged) { rumble_stale_logged = 1; printf("rumble %.2f %.2f not repeated: off\n", l, r); }
            l = r = 0;
        } else rumble_stale_logged = 0;
    }
    *left = l; *right = r;
}

/* frames shown (FF9Engine Gfx/Device.Present), for the app's FPS counter */
volatile uint32_t ff9_frames_shown;
EXPORT void ff9_frame_shown(void) { __atomic_add_fetch(&ff9_frames_shown, 1, __ATOMIC_RELAXED); }

/* called by the platform layer */
void ff9_pad_set(uint16_t buttons, uint8_t lt, uint8_t rt, int16_t lx, int16_t ly, int16_t rx, int16_t ry) {
    ff9_pad.packet++;
    uint16_t down = buttons & ~ff9_pad.buttons;
    if (down) { int64_t t = now_ns(); for (int i = 0; i < 16; i++) if (down & (1u << i)) __atomic_store_n(&pressed_at[i], t, __ATOMIC_RELEASE); }
    ff9_pad.buttons = buttons;
    ff9_pad.left_trigger = lt;
    ff9_pad.right_trigger = rt;
    ff9_pad.lx = lx; ff9_pad.ly = ly; ff9_pad.rx = rx; ff9_pad.ry = ry;
}

/* scripted input for headless tests: FF9_PAD_SCRIPT="from-to:buttons,..." with buttons as XInput
   bits in hex, e.g. "900-905:1000" presses A on frames 900..905 (driven by FF9Engine each frame) */
/* Touches on the game's picture, for mods' OnGUI (Gfx/Imgui.cs, GitHub #92); the game itself doesn't get
   them. A queue, so that a tap shorter than a frame is not lost. x and y go from 0 to 1, from the top left;
   what: 0 down, 1 move, 2 up. */
static struct { float x, y; int what; } touch_q[64];
static int touch_n;
static pthread_mutex_t touch_lock = PTHREAD_MUTEX_INITIALIZER;
void ff9_touch_put(float x, float y, int what) {
    pthread_mutex_lock(&touch_lock);
    if (what == 1 && touch_n > 0 && touch_q[touch_n - 1].what == 1) touch_n--;      /* only the last of several moves */
    if (touch_n == 64) touch_n = 0;                                                 /* nobody reads them */
    touch_q[touch_n].x = x; touch_q[touch_n].y = y; touch_q[touch_n].what = what;
    touch_n++;
    pthread_mutex_unlock(&touch_lock);
}
EXPORT int ff9_touch_take(float *xy_what, int max) {
    pthread_mutex_lock(&touch_lock);
    int n = touch_n < max ? touch_n : max;
    for (int i = 0; i < n; i++) { xy_what[i * 3] = touch_q[i].x; xy_what[i * 3 + 1] = touch_q[i].y; xy_what[i * 3 + 2] = (float)touch_q[i].what; }
    touch_n = 0;
    pthread_mutex_unlock(&touch_lock);
    return n;
}

/* a mod that draws with OnGUI is there: the on-screen pad offers its MODS button (TouchControls) */
static int gui_shown;
EXPORT void ff9_gui_shown(int on) { __atomic_store_n(&gui_shown, on, __ATOMIC_RELEASE); }
int ff9_gui_is_shown(void) { return __atomic_load_n(&gui_shown, __ATOMIC_ACQUIRE); }

EXPORT void ff9_pad_frame(int frame) {
    static char *script;
    static int loaded;
    if (!loaded) { loaded = 1; const char *s = getenv("FF9_PAD_SCRIPT"); if (s) script = strdup(s); }
    if (!script) return;
    uint16_t buttons = 0;
    for (char *p = script; *p;) {
        int a = 0, b = 0; unsigned v = 0;
        if (sscanf(p, "%d-%d:%x", &a, &b, &v) == 3 && frame >= a && frame <= b) buttons |= (uint16_t)v;
        char *c = strchr(p, ',');
        if (!c) break;
        p = c + 1;
    }
    ff9_pad.packet++;
    ff9_pad.buttons = buttons;
}
