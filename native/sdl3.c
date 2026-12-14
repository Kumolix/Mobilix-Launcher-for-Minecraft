// libSDL3.so для Android: подмножество SDL 3.4 API поверх нашей libglfw.so (окно, EGL и ввод уже реализованы там).
// Minecraft 26.3+ грузит SDL3 вместо GLFW через LWJGL (org.lwjgl.sdl). Настоящая SDL3 тут не работает: ей нужен SDLActivity.
// Функции, которых нет ниже, генерируются как заглушки в sdl3_stubs.inc (tools/gen_sdl3_stubs.py), чтобы LWJGL нашёл все адреса.
#include <dlfcn.h>
#include <pthread.h>
#include <stdarg.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

#define EXPORT __attribute__((visibility("default")))
#define ELOG(...) do { fprintf(stderr, "[Mobilix-SDL3] " __VA_ARGS__); fputc('\n', stderr); fflush(stderr); } while (0)

// --- то, что берём из libglfw.so ---
extern int glfwInit(void);
extern void* glfwCreateWindow(int, int, const char*, void*, void*);
extern void glfwDestroyWindow(void*);
extern void glfwMakeContextCurrent(void*);
extern void* glfwGetCurrentContext(void);
extern void glfwSwapBuffers(void*);
extern void glfwSwapInterval(int);
extern void smc_set_probe(int);
extern void* glfwGetProcAddress(const char*);
extern void glfwPollEvents(void);
extern void glfwGetWindowSize(void*, int*, int*);
extern void glfwGetFramebufferSize(void*, int*, int*);
extern int glfwWindowShouldClose(void*);
extern void* smc_ctx_create_shared(void);
extern int smc_ctx_make_current(void*);
extern void smc_ctx_destroy(void*);
extern void glfwSetInputMode(void*, int, int);
extern void glfwGetCursorPos(void*, double*, double*);
extern void glfwSetCursorPos(void*, double, double);
extern void glfwSetClipboardString(void*, const char*);
extern const char* glfwGetClipboardString(void*);
extern void* glfwSetKeyCallback(void*, void*);
extern void* glfwSetCharCallback(void*, void*);
extern void* glfwSetMouseButtonCallback(void*, void*);
extern void* glfwSetCursorPosCallback(void*, void*);
extern void* glfwSetScrollCallback(void*, void*);
extern void* glfwSetWindowSizeCallback(void*, void*);
extern void* glfwSetFramebufferSizeCallback(void*, void*);
extern void* glfwSetWindowFocusCallback(void*, void*);
extern void* glfwSetWindowCloseCallback(void*, void*);

// --- события SDL (раскладка как в SDL_events.h) ---
enum { EV_QUIT = 0x100, EV_WIN_SHOWN = 0x202, EV_WIN_RESIZED = 0x206, EV_WIN_PIXEL = 0x207, EV_WIN_MENTER = 0x20C,
       EV_WIN_FOCUS = 0x20E, EV_WIN_UNFOCUS = 0x20F, EV_WIN_CLOSE = 0x210, EV_KEY_DOWN = 0x300, EV_KEY_UP = 0x301,
       EV_TEXT = 0x303, EV_MOTION = 0x400, EV_BTN_DOWN = 0x401, EV_BTN_UP = 0x402, EV_WHEEL = 0x403 };
typedef union {
    uint32_t type;
    struct { uint32_t type, reserved; uint64_t ts; uint32_t win, which, scancode, key; uint16_t mod, raw; bool down, repeat; } key;
    struct { uint32_t type, reserved; uint64_t ts; uint32_t win, which, state; float x, y, xrel, yrel; } motion;
    struct { uint32_t type, reserved; uint64_t ts; uint32_t win, which; uint8_t button; bool down; uint8_t clicks, pad; float x, y; } button;
    struct { uint32_t type, reserved; uint64_t ts; uint32_t win, which; float x, y; uint32_t dir; float mx, my; int32_t ix, iy; } wheel;
    struct { uint32_t type, reserved; uint64_t ts; uint32_t win; const char* text; } text;
    struct { uint32_t type, reserved; uint64_t ts; uint32_t win; int32_t d1, d2; } window;
    uint8_t pad[128];
} Event;

#define QN 1024
static Event evq[QN]; static int qh, qt;
static pthread_mutex_t qm = PTHREAD_MUTEX_INITIALIZER;
static char txt[64][8]; static int txti;

static struct timespec t0;
static uint64_t ticks_ns(void) {
    struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t);
    return (uint64_t) (t.tv_sec - t0.tv_sec) * 1000000000ULL + (uint64_t) (t.tv_nsec - t0.tv_nsec);
}
static void push(const Event* e) {
    pthread_mutex_lock(&qm);
    evq[qt] = *e; qt = (qt + 1) % QN;
    if (qt == qh) qh = (qh + 1) % QN;
    pthread_mutex_unlock(&qm);
}

// --- окно ---
typedef struct { void* g; uint32_t id; char* title; uint64_t flags; } Win;
static Win* W;                       // окно одно: Android-поверхность тоже одна
static Win* GW;                      // окно, которое игра считает основным (последнее не скрытое); события идут с его id
static inline uint32_t evwin(void) { return GW ? GW->id : (W ? W->id : 0); }
static uint32_t nextid = 1;
static bool inited; static char err[256];
static int rel_mode, cur_hidden, cur_mode_applied = 0x34001;
static int glattr[64];
static int scale_one = 1;
static uint16_t cur_mod; static bool keyst[512];
static float mx, my; static uint32_t btn_state;

static void apply_cursor(void) {
    int m = rel_mode ? 0x34003 : cur_hidden ? 0x34002 : 0x34001;
    if (m != cur_mode_applied) { cur_mode_applied = m; glfwSetInputMode(W ? W->g : NULL, 0x33001, m); }
}

// GLFW → SDL: клавиши
static int sc_of(int k) {
    if (k >= 65 && k <= 90) return 4 + (k - 65);
    if (k >= 49 && k <= 57) return 30 + (k - 49);
    if (k == 48) return 39;
    if (k >= 290 && k <= 301) return 58 + (k - 290);
    if (k >= 302 && k <= 313) return 104 + (k - 302);
    if (k >= 321 && k <= 329) return 89 + (k - 321);
    switch (k) {
        case 32: return 44; case 39: return 52; case 44: return 54; case 45: return 45; case 46: return 55; case 47: return 56;
        case 59: return 51; case 61: return 46; case 91: return 47; case 92: return 49; case 93: return 48; case 96: return 53;
        case 256: return 41; case 257: return 40; case 258: return 43; case 259: return 42; case 260: return 73; case 261: return 76;
        case 262: return 79; case 263: return 80; case 264: return 81; case 265: return 82; case 266: return 75; case 267: return 78;
        case 268: return 74; case 269: return 77; case 280: return 57; case 281: return 71; case 282: return 83; case 283: return 70;
        case 284: return 72; case 320: return 98; case 330: return 99; case 331: return 84; case 332: return 85; case 333: return 86;
        case 334: return 87; case 335: return 88; case 336: return 103; case 340: return 225; case 341: return 224; case 342: return 226;
        case 343: return 227; case 344: return 229; case 345: return 228; case 346: return 230; case 347: return 231; case 348: return 101;
    }
    return 0;
}
static uint32_t key_of(int sc, int glfwk) {
    if (sc >= 4 && sc <= 29) return 'a' + (sc - 4);
    if (sc >= 30 && sc <= 38) return '1' + (sc - 30);
    if (sc == 39) return '0';
    switch (sc) {
        case 40: return 13; case 41: return 27; case 42: return 8; case 43: return 9; case 44: return ' ';
        case 45: return '-'; case 46: return '='; case 47: return '['; case 48: return ']'; case 49: return '\\';
        case 51: return ';'; case 52: return '\''; case 53: return '`'; case 54: return ','; case 55: return '.'; case 56: return '/';
        case 76: return 127;
    }
    (void) glfwk;
    return sc ? (uint32_t) (sc | 0x40000000) : 0;
}
static uint16_t mods_of(int m) {
    uint16_t r = 0;
    if (m & 1) r |= 0x1; if (m & 2) r |= 0x40; if (m & 4) r |= 0x100; if (m & 8) r |= 0x400;
    if (m & 16) r |= 0x2000; if (m & 32) r |= 0x1000;
    return r;
}

static void cb_key(void* w, int k, int sn, int act, int mods) {
    (void) w; (void) sn;
    int sc = sc_of(k);
    if (!sc) return;
    Event e; memset(&e, 0, sizeof e);
    e.key.type = act ? EV_KEY_DOWN : EV_KEY_UP; e.key.ts = ticks_ns(); e.key.win = evwin();
    e.key.scancode = (uint32_t) sc; e.key.key = key_of(sc, k); cur_mod = mods_of(mods); e.key.mod = cur_mod;
    e.key.raw = (uint16_t) k; e.key.down = act != 0; e.key.repeat = act == 2;
    if (sc < 512) keyst[sc] = act != 0;
    push(&e);
}
static void cb_char(void* w, unsigned cp) {
    (void) w;
    char* b = txt[txti = (txti + 1) & 63];
    if (cp < 0x80) { b[0] = (char) cp; b[1] = 0; }
    else if (cp < 0x800) { b[0] = (char) (0xC0 | (cp >> 6)); b[1] = (char) (0x80 | (cp & 63)); b[2] = 0; }
    else if (cp < 0x10000) { b[0] = (char) (0xE0 | (cp >> 12)); b[1] = (char) (0x80 | ((cp >> 6) & 63)); b[2] = (char) (0x80 | (cp & 63)); b[3] = 0; }
    else { b[0] = (char) (0xF0 | (cp >> 18)); b[1] = (char) (0x80 | ((cp >> 12) & 63)); b[2] = (char) (0x80 | ((cp >> 6) & 63)); b[3] = (char) (0x80 | (cp & 63)); b[4] = 0; }
    Event e; memset(&e, 0, sizeof e);
    e.text.type = EV_TEXT; e.text.ts = ticks_ns(); e.text.win = evwin(); e.text.text = b;
    push(&e);
}
static void cb_btn(void* w, int b, int act, int mods) {
    (void) w; (void) mods;
    int sb = b == 0 ? 1 : b == 1 ? 3 : b == 2 ? 2 : b + 1;
    if (act) btn_state |= 1u << (sb - 1); else btn_state &= ~(1u << (sb - 1));
    Event e; memset(&e, 0, sizeof e);
    e.button.type = act ? EV_BTN_DOWN : EV_BTN_UP; e.button.ts = ticks_ns(); e.button.win = evwin();
    e.button.button = (uint8_t) sb; e.button.down = act != 0; e.button.clicks = 1; e.button.x = mx; e.button.y = my;
    push(&e);
}
static void cb_pos(void* w, double x, double y) {
    (void) w;
    Event e; memset(&e, 0, sizeof e);
    e.motion.type = EV_MOTION; e.motion.ts = ticks_ns(); e.motion.win = evwin(); e.motion.state = btn_state;
    e.motion.x = (float) x; e.motion.y = (float) y; e.motion.xrel = (float) x - mx; e.motion.yrel = (float) y - my;
    mx = (float) x; my = (float) y;
    push(&e);
}
static void cb_scroll(void* w, double x, double y) {
    (void) w;
    Event e; memset(&e, 0, sizeof e);
    e.wheel.type = EV_WHEEL; e.wheel.ts = ticks_ns(); e.wheel.win = evwin(); e.wheel.x = (float) x; e.wheel.y = (float) y;
    e.wheel.mx = mx; e.wheel.my = my; e.wheel.ix = (int32_t) x; e.wheel.iy = (int32_t) y;
    push(&e);
}
static void win_ev(uint32_t type, int a, int b) {
    Event e; memset(&e, 0, sizeof e);
    e.window.type = type; e.window.ts = ticks_ns(); e.window.win = evwin(); e.window.d1 = a; e.window.d2 = b;
    push(&e);
}
static void cb_size(void* w, int a, int b) { (void) w; win_ev(EV_WIN_RESIZED, a, b); win_ev(EV_WIN_PIXEL, a, b); }
static void cb_focus(void* w, int f) { (void) w; win_ev(f ? EV_WIN_FOCUS : EV_WIN_UNFOCUS, 0, 0); }
static void cb_close(void* w) { (void) w; win_ev(EV_WIN_CLOSE, 0, 0); Event e; memset(&e, 0, sizeof e); e.type = EV_QUIT; e.key.ts = ticks_ns(); push(&e); }

// --- ошибки ---
EXPORT bool SDL_SetError(const char* fmt, ...) { va_list a; va_start(a, fmt); vsnprintf(err, sizeof err, fmt ? fmt : "", a); va_end(a); return false; }
EXPORT const char* SDL_GetError(void) { return err; }
EXPORT bool SDL_ClearError(void) { err[0] = 0; return true; }
EXPORT bool SDL_OutOfMemory(void) { return SDL_SetError("Out of memory"); }
EXPORT bool SDL_Unsupported(void) { return SDL_SetError("That operation is not supported"); }

// --- память ---
EXPORT void* SDL_malloc(size_t n) { return malloc(n); }
EXPORT void* SDL_calloc(size_t a, size_t b) { return calloc(a, b); }
EXPORT void* SDL_realloc(void* p, size_t n) { return realloc(p, n); }
EXPORT void SDL_free(void* p) { free(p); }
EXPORT char* SDL_strdup(const char* s) { return s ? strdup(s) : NULL; }

// --- инициализация ---
EXPORT bool SDL_InitSubSystem(uint32_t f) {
    (void) f;
    if (!inited) { inited = true; clock_gettime(CLOCK_MONOTONIC, &t0); glfwInit(); smc_set_probe(1); ELOG("SDL_InitSubSystem"); }
    return true;
}
EXPORT bool SDL_Init(uint32_t f) { return SDL_InitSubSystem(f); }
EXPORT void SDL_QuitSubSystem(uint32_t f) { (void) f; }
EXPORT void SDL_Quit(void) {}
EXPORT uint32_t SDL_WasInit(uint32_t f) { return inited ? (f ? f : 0xFFFF) : 0; }
EXPORT bool SDL_IsMainThread(void) { return true; }
EXPORT bool SDL_RunOnMainThread(void (*cb)(void*), void* u, bool wait) { (void) wait; if (cb) cb(u); return true; }
EXPORT bool SDL_SetAppMetadata(const char* a, const char* b, const char* c) { (void) a; (void) b; (void) c; return true; }
EXPORT bool SDL_SetAppMetadataProperty(const char* a, const char* b) { (void) a; (void) b; return true; }
EXPORT int SDL_GetVersion(void) { return 3004002; }
EXPORT const char* SDL_GetRevision(void) { return "Mobilix-SDL3-shim"; }
EXPORT const char* SDL_GetPlatform(void) { return "Linux"; }
EXPORT const char* SDL_GetCurrentVideoDriver(void) { return "Android"; }
EXPORT int SDL_GetNumVideoDrivers(void) { return 1; }
EXPORT const char* SDL_GetVideoDriver(int i) { return i == 0 ? "Android" : NULL; }
EXPORT bool SDL_SetHint(const char* n, const char* v) { (void) n; (void) v; return true; }
EXPORT bool SDL_SetHintWithPriority(const char* n, const char* v, int p) { (void) n; (void) v; (void) p; return true; }
EXPORT const char* SDL_GetHint(const char* n) { (void) n; return NULL; }
EXPORT bool SDL_GetHintBoolean(const char* n, bool d) { (void) n; return d; }
EXPORT bool SDL_ResetHint(const char* n) { (void) n; return true; }
EXPORT void SDL_ResetHints(void) {}
EXPORT int SDL_GetNumLogicalCPUCores(void) { return (int) sysconf(_SC_NPROCESSORS_CONF); }
EXPORT int SDL_GetSystemRAM(void) { return (int) ((long long) sysconf(_SC_PHYS_PAGES) * sysconf(_SC_PAGESIZE) / 1048576); }

// --- время ---
EXPORT uint64_t SDL_GetTicksNS(void) { return ticks_ns(); }
EXPORT uint64_t SDL_GetTicks(void) { return ticks_ns() / 1000000ULL; }
EXPORT uint64_t SDL_GetPerformanceCounter(void) { return ticks_ns(); }
EXPORT uint64_t SDL_GetPerformanceFrequency(void) { return 1000000000ULL; }
EXPORT void SDL_Delay(uint32_t ms) { usleep(ms * 1000u); }
EXPORT void SDL_DelayNS(uint64_t ns) { usleep((useconds_t) (ns / 1000ULL)); }
EXPORT void SDL_DelayPrecise(uint64_t ns) { usleep((useconds_t) (ns / 1000ULL)); }

// --- динамические библиотеки ---
EXPORT void* SDL_LoadObject(const char* p) { void* h = dlopen(p, RTLD_NOW | RTLD_LOCAL); if (!h) SDL_SetError("%s", dlerror()); return h; }
EXPORT void* SDL_LoadFunction(void* h, const char* n) { return dlsym(h, n); }
EXPORT void SDL_UnloadObject(void* h) { if (h) dlclose(h); }

// --- свойства ---
typedef struct { char* name; int type; union { void* p; char* s; int64_t n; float f; bool b; } v; } Prop;
typedef struct { Prop* a; int n; } Props;
static Props* props[256]; static uint32_t nprops = 1;
static Props* pget(uint32_t id) { return id > 0 && id < 256 ? props[id] : NULL; }
EXPORT uint32_t SDL_CreateProperties(void) { if (nprops >= 256) return 0; props[nprops] = calloc(1, sizeof(Props)); return nprops++; }
EXPORT uint32_t SDL_GetGlobalProperties(void) { static uint32_t g; if (!g) g = SDL_CreateProperties(); return g; }
EXPORT void SDL_DestroyProperties(uint32_t id) { (void) id; }
static Prop* pfind(uint32_t id, const char* name, bool create) {
    Props* p = pget(id); if (!p || !name) return NULL;
    for (int i = 0; i < p->n; i++) if (!strcmp(p->a[i].name, name)) return &p->a[i];
    if (!create) return NULL;
    p->a = realloc(p->a, sizeof(Prop) * (size_t) (p->n + 1));
    memset(&p->a[p->n], 0, sizeof(Prop)); p->a[p->n].name = strdup(name);
    return &p->a[p->n++];
}
EXPORT bool SDL_SetPointerProperty(uint32_t id, const char* n, void* v) { Prop* p = pfind(id, n, true); if (!p) return false; p->type = 1; p->v.p = v; return true; }
EXPORT bool SDL_SetStringProperty(uint32_t id, const char* n, const char* v) { Prop* p = pfind(id, n, true); if (!p) return false; p->type = 2; p->v.s = v ? strdup(v) : NULL; return true; }
EXPORT bool SDL_SetNumberProperty(uint32_t id, const char* n, int64_t v) { Prop* p = pfind(id, n, true); if (!p) return false; p->type = 3; p->v.n = v; return true; }
EXPORT bool SDL_SetFloatProperty(uint32_t id, const char* n, float v) { Prop* p = pfind(id, n, true); if (!p) return false; p->type = 4; p->v.f = v; return true; }
EXPORT bool SDL_SetBooleanProperty(uint32_t id, const char* n, bool v) { Prop* p = pfind(id, n, true); if (!p) return false; p->type = 5; p->v.b = v; return true; }
EXPORT void* SDL_GetPointerProperty(uint32_t id, const char* n, void* d) { Prop* p = pfind(id, n, false); return p && p->type == 1 ? p->v.p : d; }
EXPORT const char* SDL_GetStringProperty(uint32_t id, const char* n, const char* d) { Prop* p = pfind(id, n, false); return p && p->type == 2 ? p->v.s : d; }
EXPORT int64_t SDL_GetNumberProperty(uint32_t id, const char* n, int64_t d) { Prop* p = pfind(id, n, false); return p && p->type == 3 ? p->v.n : d; }
EXPORT float SDL_GetFloatProperty(uint32_t id, const char* n, float d) { Prop* p = pfind(id, n, false); return p && p->type == 4 ? p->v.f : d; }
EXPORT bool SDL_GetBooleanProperty(uint32_t id, const char* n, bool d) { Prop* p = pfind(id, n, false); return p && p->type == 5 ? p->v.b : d; }
EXPORT bool SDL_HasProperty(uint32_t id, const char* n) { return pfind(id, n, false) != NULL; }
EXPORT int SDL_GetPropertyType(uint32_t id, const char* n) { Prop* p = pfind(id, n, false); return p ? p->type : 0; }
EXPORT bool SDL_ClearProperty(uint32_t id, const char* n) { Prop* p = pfind(id, n, false); if (p) { p->type = 0; memset(&p->v, 0, sizeof p->v); } return true; }

// --- окна ---
static Win* extra[8];
static Win* mkwin(const char* title, int w, int h, uint64_t flags) {
    if (W) {
        // второе окно (игра создаёт его для общего GL-контекста фоновых потоков): настоящая поверхность одна, поэтому окно «пустое»
        for (int i = 0; i < 8; i++) if (!extra[i]) {
            Win* x = calloc(1, sizeof *x); x->g = NULL; x->id = nextid++; x->title = strdup(title ? title : ""); x->flags = flags; extra[i] = x;
            if (!(flags & 0x8)) GW = x;
            ELOG("дополнительное окно #%u (без поверхности)", x->id); return x;
        }
        SDL_SetError("too many windows"); return NULL;
    }
    SDL_InitSubSystem(0);
    void* g = glfwCreateWindow(w, h, title ? title : "Minecraft", NULL, NULL);
    if (!g) { SDL_SetError("glfwCreateWindow failed"); ELOG("создание окна не удалось"); return NULL; }
    Win* x = calloc(1, sizeof *x);
    x->g = g; x->id = nextid++; x->title = strdup(title ? title : ""); x->flags = flags;
    W = x; if (!(flags & 0x8)) GW = x;
    glfwSetKeyCallback(g, cb_key); glfwSetCharCallback(g, cb_char); glfwSetMouseButtonCallback(g, cb_btn);
    glfwSetCursorPosCallback(g, cb_pos); glfwSetScrollCallback(g, cb_scroll);
    glfwSetWindowSizeCallback(g, cb_size); glfwSetFramebufferSizeCallback(g, cb_size);
    glfwSetWindowFocusCallback(g, cb_focus); glfwSetWindowCloseCallback(g, cb_close);
    int fw = 0, fh = 0; glfwGetWindowSize(g, &fw, &fh);
    win_ev(EV_WIN_SHOWN, 0, 0); win_ev(EV_WIN_FOCUS, 0, 0); win_ev(EV_WIN_MENTER, 0, 0);
    win_ev(EV_WIN_RESIZED, fw, fh); win_ev(EV_WIN_PIXEL, fw, fh);
    ELOG("окно создано %dx%d", fw, fh);
    return x;
}
EXPORT void* SDL_CreateWindow(const char* t, int w, int h, uint64_t f) { return mkwin(t, w, h, f); }
EXPORT void* SDL_CreateWindowWithProperties(uint32_t p) {
    return mkwin(SDL_GetStringProperty(p, "SDL.window.create.title", "Minecraft"), (int) SDL_GetNumberProperty(p, "SDL.window.create.width", 854),
                 (int) SDL_GetNumberProperty(p, "SDL.window.create.height", 480), (uint64_t) SDL_GetNumberProperty(p, "SDL.window.create.flags", 0));
}
EXPORT void SDL_DestroyWindow(void* w) {
    if (w && w == GW) GW = NULL;
    for (int i = 0; i < 8; i++) if (w && extra[i] == w) { free(extra[i]->title); free(extra[i]); extra[i] = NULL; return; }
    if (w && w == W) { glfwDestroyWindow(W->g); free(W->title); free(W); W = NULL; }
}
EXPORT uint32_t SDL_GetWindowID(void* w) { return w ? ((Win*) w)->id : 0; }
EXPORT void* SDL_GetWindowFromID(uint32_t id) {
    if (W && W->id == id) return W;
    for (int i = 0; i < 8; i++) if (extra[i] && extra[i]->id == id) return extra[i];
    return NULL;
}
EXPORT void* SDL_GetWindows(int* n) { void** r = calloc(2, sizeof(void*)); Win* g = GW ? GW : W; if (g) r[0] = g; if (n) *n = g ? 1 : 0; return r; }
EXPORT void* SDL_GetWindowFromEvent(const void* e) { (void) e; return GW ? GW : W; }
EXPORT void* SDL_GetKeyboardFocus(void) { return GW ? GW : W; }
EXPORT void* SDL_GetMouseFocus(void) { return GW ? GW : W; }
EXPORT uint64_t SDL_GetWindowFlags(void* w) {
    (void) w; uint64_t f = 0x2 /*OPENGL*/ | 0x20 /*RESIZABLE*/ | 0x200 /*INPUT_FOCUS*/ | 0x400 /*MOUSE_FOCUS*/;
    if (rel_mode) f |= 0x8000 | 0x100; return f;
}
EXPORT bool SDL_GetWindowSize(void* w, int* a, int* b) { int x = 0, y = 0; if (W) glfwGetWindowSize(W->g, &x, &y); (void) w; if (a) *a = x; if (b) *b = y; return true; }
EXPORT bool SDL_GetWindowSizeInPixels(void* w, int* a, int* b) { return SDL_GetWindowSize(w, a, b); }
EXPORT bool SDL_GetWindowPosition(void* w, int* a, int* b) { (void) w; if (a) *a = 0; if (b) *b = 0; return true; }
EXPORT bool SDL_GetWindowSafeArea(void* w, int* r) { int a, b; SDL_GetWindowSize(w, &a, &b); if (r) { r[0] = 0; r[1] = 0; r[2] = a; r[3] = b; } return true; }
EXPORT float SDL_GetWindowPixelDensity(void* w) { (void) w; return 1.0f; }
EXPORT float SDL_GetWindowDisplayScale(void* w) { (void) w; return 1.0f; }
EXPORT uint32_t SDL_GetDisplayForWindow(void* w) { (void) w; return 1; }
EXPORT uint32_t SDL_GetWindowProperties(void* w) { (void) w; static uint32_t p; if (!p) p = SDL_CreateProperties(); return p; }
EXPORT const char* SDL_GetWindowTitle(void* w) { return w ? ((Win*) w)->title : ""; }
EXPORT bool SDL_SetWindowTitle(void* w, const char* t) { if (w) { free(((Win*) w)->title); ((Win*) w)->title = strdup(t ? t : ""); } return true; }
EXPORT bool SDL_SetWindowIcon(void* w, void* s) { (void) w; (void) s; return true; }
EXPORT bool SDL_SetWindowFullscreen(void* w, bool f) { (void) w; (void) f; return true; }
EXPORT bool SDL_SetWindowSize(void* w, int a, int b) { (void) w; (void) a; (void) b; return true; }
EXPORT bool SDL_SetWindowPosition(void* w, int a, int b) { (void) w; (void) a; (void) b; return true; }
EXPORT bool SDL_SetWindowMinimumSize(void* w, int a, int b) { (void) w; (void) a; (void) b; return true; }
EXPORT bool SDL_SetWindowMaximumSize(void* w, int a, int b) { (void) w; (void) a; (void) b; return true; }
EXPORT bool SDL_SetWindowResizable(void* w, bool r) { (void) w; (void) r; return true; }
EXPORT bool SDL_SetWindowBordered(void* w, bool r) { (void) w; (void) r; return true; }
EXPORT bool SDL_ShowWindow(void* w) { (void) w; return true; }
EXPORT bool SDL_HideWindow(void* w) { (void) w; return true; }
EXPORT bool SDL_RaiseWindow(void* w) { (void) w; return true; }
EXPORT bool SDL_SyncWindow(void* w) { (void) w; return true; }
EXPORT bool SDL_SetWindowMouseGrab(void* w, bool g) { (void) w; (void) g; return true; }
EXPORT bool SDL_GetWindowMouseGrab(void* w) { (void) w; return rel_mode != 0; }
EXPORT bool SDL_SetWindowKeyboardGrab(void* w, bool g) { (void) w; (void) g; return true; }
EXPORT bool SDL_SetWindowRelativeMouseMode(void* w, bool e) { (void) w; rel_mode = e; apply_cursor(); return true; }
EXPORT bool SDL_GetWindowRelativeMouseMode(void* w) { (void) w; return rel_mode != 0; }
EXPORT bool SDL_CaptureMouse(bool e) { (void) e; return true; }
EXPORT bool SDL_HideCursor(void) { cur_hidden = 1; apply_cursor(); return true; }
EXPORT bool SDL_ShowCursor(void) { cur_hidden = 0; apply_cursor(); return true; }
EXPORT bool SDL_CursorVisible(void) { return !cur_hidden && !rel_mode; }
EXPORT void* SDL_CreateSystemCursor(int id) { (void) id; return (void*) 1; }
EXPORT void* SDL_CreateCursor(const uint8_t* d, const uint8_t* m, int w, int h, int x, int y) { (void) d; (void) m; (void) w; (void) h; (void) x; (void) y; return (void*) 1; }
EXPORT void* SDL_CreateColorCursor(void* s, int x, int y) { (void) s; (void) x; (void) y; return (void*) 1; }
EXPORT void* SDL_GetDefaultCursor(void) { return (void*) 1; }
EXPORT void* SDL_GetCursor(void) { return (void*) 1; }
EXPORT bool SDL_SetCursor(void* c) { (void) c; return true; }
EXPORT void SDL_DestroyCursor(void* c) { (void) c; }
EXPORT void SDL_WarpMouseInWindow(void* w, float x, float y) { (void) w; mx = x; my = y; glfwSetCursorPos(W ? W->g : NULL, x, y); }

// --- дисплей ---
typedef struct { uint32_t id, format; int w, h; float density, rate; int rn, rd; void* internal; } Mode;
static Mode curmode(void) {
    int w = 1920, h = 1080; if (W) glfwGetFramebufferSize(W->g, &w, &h);
    Mode m = { 1, 0x16161804 /*XRGB8888*/, w, h, 1.0f, 60.0f, 60, 1, NULL }; return m;
}
EXPORT uint32_t* SDL_GetDisplays(int* n) { uint32_t* r = calloc(2, 4); r[0] = 1; if (n) *n = 1; return r; }
EXPORT uint32_t SDL_GetPrimaryDisplay(void) { return 1; }
EXPORT const char* SDL_GetDisplayName(uint32_t id) { (void) id; return "Android"; }
EXPORT bool SDL_GetDisplayBounds(uint32_t id, int* r) { (void) id; Mode m = curmode(); if (r) { r[0] = 0; r[1] = 0; r[2] = m.w; r[3] = m.h; } return true; }
EXPORT bool SDL_GetDisplayUsableBounds(uint32_t id, int* r) { return SDL_GetDisplayBounds(id, r); }
EXPORT float SDL_GetDisplayContentScale(uint32_t id) { (void) id; return 1.0f; }
EXPORT const Mode* SDL_GetCurrentDisplayMode(uint32_t id) { (void) id; static Mode m; m = curmode(); return &m; }
EXPORT const Mode* SDL_GetDesktopDisplayMode(uint32_t id) { return SDL_GetCurrentDisplayMode(id); }
EXPORT Mode** SDL_GetFullscreenDisplayModes(uint32_t id, int* n) {
    (void) id; Mode** r = calloc(1, sizeof(Mode*) * 2 + sizeof(Mode)); Mode* m = (Mode*) (r + 2); *m = curmode(); r[0] = m; if (n) *n = 1; return r;
}
EXPORT const Mode* SDL_GetWindowFullscreenMode(void* w) { (void) w; return NULL; }
EXPORT bool SDL_SetWindowFullscreenMode(void* w, const Mode* m) { (void) w; (void) m; return true; }
EXPORT int SDL_GetDisplayOrientation_(uint32_t id) { (void) id; return 0; }

// --- OpenGL ---
EXPORT bool SDL_GL_LoadLibrary(const char* p) { (void) p; return true; }
EXPORT void SDL_GL_UnloadLibrary(void) {}
EXPORT void* SDL_GL_GetProcAddress(const char* n) { return glfwGetProcAddress(n); }
EXPORT void* SDL_EGL_GetProcAddress(const char* n) { return glfwGetProcAddress(n); }
EXPORT bool SDL_GL_SetAttribute(int a, int v) { if (a >= 0 && a < 64) glattr[a] = v; return true; }
EXPORT bool SDL_GL_GetAttribute(int a, int* v) { if (v) *v = (a >= 0 && a < 64) ? glattr[a] : 0; return true; }
EXPORT void SDL_GL_ResetAttributes(void) { memset(glattr, 0, sizeof glattr); }
typedef struct { int shared; void* h; } Ctx;
static Ctx primary_ctx = { 0, NULL };
static __thread Ctx* cur_ctx;
EXPORT void* SDL_GL_CreateContext(void* w) {
    ELOG("SDL_GL_CreateContext(окно #%u, основное=%d, флаги=0x%llx)", w ? ((Win*) w)->id : 0, w == W, w ? (unsigned long long) ((Win*) w)->flags : 0ULL);
    if (w == W) return &primary_ctx;            // контекст EGL уже создан вместе с окном
    Ctx* c = calloc(1, sizeof *c); c->shared = 1; c->h = smc_ctx_create_shared();
    if (!c->h) { free(c); SDL_SetError("shared context failed"); return NULL; }
    return c;
}
EXPORT bool SDL_GL_MakeCurrent(void* w, void* c) {
    Ctx* x = (Ctx*) c;
    { static int n; if (n < 10) { n++; ELOG("SDL_GL_MakeCurrent(окно #%u, ctx=%s)", w ? ((Win*) w)->id : 0, !x ? "нет" : x->shared ? "общий" : "основной"); } }
    if (!x || !w) { glfwMakeContextCurrent(NULL); cur_ctx = NULL; return true; }
    if (x->shared) { if (!smc_ctx_make_current(x->h)) return false; cur_ctx = x; return true; }
    glfwMakeContextCurrent(W ? W->g : NULL); cur_ctx = x; return true;
}
EXPORT bool SDL_GL_DestroyContext(void* c) { Ctx* x = (Ctx*) c; if (x && x->shared) { smc_ctx_destroy(x->h); free(x); } return true; }
static int swap_logged;
EXPORT bool SDL_GL_SwapWindow(void* w) {
    // игровое окно может оказаться «дополнительным» (без поверхности; в 26.4 ещё и скрытым при создании): рисуем его на единственную
    // поверхность. Пробные окна не рисуют, поэтому окно, которое делает swap, и есть игровое: его id нужен событиям ввода
    bool show = w && W;
    if (show && w != GW) { GW = (Win*) w; ELOG("игровое окно: #%u", GW->id); }
    if (swap_logged < 4) { swap_logged++; ELOG("SDL_GL_SwapWindow(окно #%u, основное=%d, флаги=0x%llx)", w ? ((Win*) w)->id : 0, w == W, w ? (unsigned long long) ((Win*) w)->flags : 0ULL); }
    if (show) glfwSwapBuffers(W->g);
    return true;
}
EXPORT bool SDL_GL_SetSwapInterval(int i) { glfwSwapInterval(i); return true; }
EXPORT bool SDL_GL_GetSwapInterval(int* i) { if (i) *i = 1; return true; }
EXPORT void* SDL_GL_GetCurrentWindow(void) { return cur_ctx ? (void*) W : NULL; }
EXPORT void* SDL_GL_GetCurrentContext(void) { return cur_ctx; }
EXPORT bool SDL_GL_ExtensionSupported(const char* e) { (void) e; return false; }

// --- события ---
EXPORT void SDL_PumpEvents(void) {
    glfwPollEvents();
    static int quit_sent;
    if (W && !quit_sent && glfwWindowShouldClose(W->g)) { quit_sent = 1; Event e; memset(&e, 0, sizeof e); e.type = EV_QUIT; e.key.ts = ticks_ns(); push(&e); }
}
static bool popev(Event* out) {
    bool ok = false;
    pthread_mutex_lock(&qm);
    if (qh != qt) { if (out) *out = evq[qh]; qh = (qh + 1) % QN; ok = true; }
    pthread_mutex_unlock(&qm);
    return ok;
}
EXPORT bool SDL_PollEvent(void* e) {
    if (popev(e)) return true;
    SDL_PumpEvents();
    return popev(e);
}
EXPORT bool SDL_WaitEventTimeout(void* e, int32_t ms) {
    uint64_t end = ticks_ns() + (ms < 0 ? ~0ULL / 2 : (uint64_t) ms * 1000000ULL);
    for (;;) { if (SDL_PollEvent(e)) return true; if (ticks_ns() >= end) return false; usleep(2000); }
}
EXPORT bool SDL_WaitEvent(void* e) { return SDL_WaitEventTimeout(e, -1); }
EXPORT bool SDL_PushEvent(void* e) { if (e) push((Event*) e); return true; }
EXPORT bool SDL_HasEvent(uint32_t t) { (void) t; return qh != qt; }
EXPORT bool SDL_HasEvents(uint32_t a, uint32_t b) { (void) a; (void) b; return qh != qt; }
EXPORT void SDL_FlushEvent(uint32_t t) { (void) t; }
EXPORT void SDL_FlushEvents(uint32_t a, uint32_t b) { (void) a; (void) b; }
EXPORT bool SDL_EventEnabled(uint32_t t) { (void) t; return true; }
EXPORT void SDL_SetEventEnabled(uint32_t t, bool e) { (void) t; (void) e; }
EXPORT uint32_t SDL_RegisterEvents(int n) { static uint32_t nxt = 0x8000; uint32_t r = nxt; nxt += (uint32_t) n; return r; }

// --- клавиатура, мышь, текст ---
EXPORT bool SDL_StartTextInput(void* w) { (void) w; return true; }
EXPORT bool SDL_StartTextInputWithProperties(void* w, uint32_t p) { (void) w; (void) p; return true; }
EXPORT bool SDL_StopTextInput(void* w) { (void) w; return true; }
EXPORT bool SDL_TextInputActive(void* w) { (void) w; return true; }
EXPORT bool SDL_SetTextInputArea(void* w, const void* r, int c) { (void) w; (void) r; (void) c; return true; }
EXPORT bool SDL_ClearComposition(void* w) { (void) w; return true; }
EXPORT bool SDL_HasKeyboard(void) { return true; }
EXPORT bool SDL_HasMouse(void) { return true; }
EXPORT bool SDL_HasScreenKeyboardSupport(void) { return false; }
EXPORT const bool* SDL_GetKeyboardState(int* n) { if (n) *n = 512; return keyst; }
EXPORT uint16_t SDL_GetModState(void) { return cur_mod; }
EXPORT uint32_t SDL_GetMouseState(float* x, float* y) { if (x) *x = mx; if (y) *y = my; return btn_state; }
EXPORT uint32_t SDL_GetGlobalMouseState(float* x, float* y) { return SDL_GetMouseState(x, y); }
EXPORT uint32_t SDL_GetRelativeMouseState(float* x, float* y) { if (x) *x = 0; if (y) *y = 0; return btn_state; }
EXPORT const char* SDL_GetKeyName(uint32_t k) { (void) k; return ""; }
EXPORT const char* SDL_GetScancodeName(int s) { (void) s; return ""; }
EXPORT uint32_t SDL_GetKeyFromScancode(int s, uint16_t m, bool e) { (void) m; (void) e; return key_of(s, 0); }
EXPORT int SDL_GetScancodeFromKey(uint32_t k, uint16_t* m) {
    if (m) *m = 0;
    for (int s = 1; s < 512; s++) if (key_of(s, 0) == k) return s;
    return 0;
}

// --- буфер обмена ---
EXPORT bool SDL_SetClipboardText(const char* t) { glfwSetClipboardString(NULL, t); return true; }
EXPORT char* SDL_GetClipboardText(void) { const char* s = glfwGetClipboardString(NULL); return strdup(s ? s : ""); }
EXPORT bool SDL_HasClipboardText(void) { const char* s = glfwGetClipboardString(NULL); return s && *s; }

// --- геймпады и джойстики: устройств нет ---
EXPORT uint32_t* SDL_GetGamepads(int* n) { uint32_t* r = calloc(1, 4); if (n) *n = 0; return r; }
EXPORT uint32_t* SDL_GetJoysticks(int* n) { uint32_t* r = calloc(1, 4); if (n) *n = 0; return r; }
EXPORT bool SDL_HasGamepad(void) { return false; }
EXPORT bool SDL_HasJoystick(void) { return false; }

// --- окна сообщений ---
EXPORT bool SDL_ShowSimpleMessageBox(uint32_t f, const char* t, const char* m, void* w) { (void) f; (void) w; ELOG("MessageBox: %s: %s", t ? t : "", m ? m : ""); return true; }

#include "sdl3_stubs.inc"
