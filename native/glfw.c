// libglfw.so для Android: подмножество GLFW 3.3 API поверх EGL.
// LWJGL загружает эту библиотеку вместо настоящей GLFW.
#include <android/log.h>
#include <android/native_window.h>
#include <EGL/egl.h>
#include <dlfcn.h>
#include <signal.h>
#include <ucontext.h>
#include <unwind.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>
#include <sys/resource.h>
#include <sys/syscall.h>

#define LOG(...) __android_log_print(ANDROID_LOG_INFO, "Mobilix-GLFW", __VA_ARGS__)
// диагностика прямо в game.log (LOG пишет только в logcat)
#define ELOG(...) do { fprintf(stderr, "[Mobilix] " __VA_ARGS__); fputc('\n', stderr); fflush(stderr); } while (0)
#define EXPORT __attribute__((visibility("default")))
// EGL через указатели: с ANGLE MobileGlues сам экспортирует eglXxx и пересылает их в ANGLE, окно и контекст надо делать через них
static __typeof__(&eglGetDisplay) pf_eglGetDisplay = &eglGetDisplay;
static __typeof__(&eglInitialize) pf_eglInitialize = &eglInitialize;
static __typeof__(&eglChooseConfig) pf_eglChooseConfig = &eglChooseConfig;
static __typeof__(&eglCreateWindowSurface) pf_eglCreateWindowSurface = &eglCreateWindowSurface;
static __typeof__(&eglCreateContext) pf_eglCreateContext = &eglCreateContext;
static __typeof__(&eglGetError) pf_eglGetError = &eglGetError;
static __typeof__(&eglMakeCurrent) pf_eglMakeCurrent = &eglMakeCurrent;
static __typeof__(&eglDestroySurface) pf_eglDestroySurface = &eglDestroySurface;
static __typeof__(&eglDestroyContext) pf_eglDestroyContext = &eglDestroyContext;
static __typeof__(&eglGetProcAddress) pf_eglGetProcAddress = &eglGetProcAddress;
static __typeof__(&eglGetCurrentContext) pf_eglGetCurrentContext = &eglGetCurrentContext;
static __typeof__(&eglSwapInterval) pf_eglSwapInterval = &eglSwapInterval;
static __typeof__(&eglSwapBuffers) pf_eglSwapBuffers = &eglSwapBuffers;
#define eglGetDisplay pf_eglGetDisplay
#define eglInitialize pf_eglInitialize
#define eglChooseConfig pf_eglChooseConfig
#define eglCreateWindowSurface pf_eglCreateWindowSurface
#define eglCreateContext pf_eglCreateContext
#define eglGetError pf_eglGetError
#define eglMakeCurrent pf_eglMakeCurrent
#define eglDestroySurface pf_eglDestroySurface
#define eglDestroyContext pf_eglDestroyContext
#define eglGetProcAddress pf_eglGetProcAddress
#define eglGetCurrentContext pf_eglGetCurrentContext
#define eglSwapInterval pf_eglSwapInterval
#define eglSwapBuffers pf_eglSwapBuffers
static void egl_use_mg(void* lib) {
    int n = 0;
    { void* q = dlsym(lib, "eglGetDisplay"); if (q) { pf_eglGetDisplay = q; n++; } }
    { void* q = dlsym(lib, "eglInitialize"); if (q) { pf_eglInitialize = q; n++; } }
    { void* q = dlsym(lib, "eglChooseConfig"); if (q) { pf_eglChooseConfig = q; n++; } }
    { void* q = dlsym(lib, "eglCreateWindowSurface"); if (q) { pf_eglCreateWindowSurface = q; n++; } }
    { void* q = dlsym(lib, "eglCreateContext"); if (q) { pf_eglCreateContext = q; n++; } }
    { void* q = dlsym(lib, "eglGetError"); if (q) { pf_eglGetError = q; n++; } }
    { void* q = dlsym(lib, "eglMakeCurrent"); if (q) { pf_eglMakeCurrent = q; n++; } }
    { void* q = dlsym(lib, "eglDestroySurface"); if (q) { pf_eglDestroySurface = q; n++; } }
    { void* q = dlsym(lib, "eglDestroyContext"); if (q) { pf_eglDestroyContext = q; n++; } }
    { void* q = dlsym(lib, "eglGetProcAddress"); if (q) { pf_eglGetProcAddress = q; n++; } }
    { void* q = dlsym(lib, "eglGetCurrentContext"); if (q) { pf_eglGetCurrentContext = q; n++; } }
    { void* q = dlsym(lib, "eglSwapInterval"); if (q) { pf_eglSwapInterval = q; n++; } }
    { void* q = dlsym(lib, "eglSwapBuffers"); if (q) { pf_eglSwapBuffers = q; n++; } }
    fprintf(stderr, "[Mobilix] ANGLE: EGL через MobileGlues, функций %d из 13\n", n); fflush(stderr);
}

typedef struct { int width, height, redBits, greenBits, blueBits, refreshRate; } VidMode;
typedef void (*errfun)(int, const char*);
typedef void (*keyfun)(void*, int, int, int, int);
typedef void (*charfun)(void*, unsigned int);
typedef void (*charmodsfun)(void*, unsigned int, int);
typedef void (*mbfun)(void*, int, int, int);
typedef void (*cposfun)(void*, double, double);
typedef void (*centerfun)(void*, int);
typedef void (*scrollfun)(void*, double, double);
typedef void (*dropfun)(void*, int, const char**);
typedef void (*sizefun)(void*, int, int);
typedef void (*focusfun)(void*, int);
typedef void (*closefun)(void*);
typedef void (*scalefun)(void*, float, float);

static struct {
    ANativeWindow* volatile win; int w, h, size_dirty; volatile int surf_dirty;
    EGLDisplay dpy; EGLSurface surf; EGLContext ctx; EGLConfig cfg;
    void* gl_lib;
    errfun err; keyfun key; charfun chr; charmodsfun chrmods; mbfun mbtn; cposfun cpos;
    centerfun center; scrollfun scroll; dropfun drop; sizefun size; sizefun fbsize; sizefun pos;
    focusfun focus; closefun close; centerfun iconify; closefun refresh; centerfun maximize; scalefun scale;
    double cx, cy; int cursor_mode; char keys[512]; char mouse[16];
    int should_close, created; void* user; char* clip; struct timespec t0; double toff;
    VidMode vm; int mon; void* monlist[1];
} G = { .cursor_mode = 0x34001 };

// ---------- очередь событий из Android ----------
typedef struct { int type; double a, b; int c; } Ev;
#define QN 2048
static Ev q[QN]; static int qh = 0, qt = 0;
static pthread_mutex_t qm = PTHREAD_MUTEX_INITIALIZER;

EXPORT void smc_push_event(int type, double a, double b, int c) {
    pthread_mutex_lock(&qm);
    q[qt].type = type; q[qt].a = a; q[qt].b = b; q[qt].c = c;
    qt = (qt + 1) % QN;
    if (qt == qh) qh = (qh + 1) % QN;
    pthread_mutex_unlock(&qm);
}

EXPORT void smc_surface_lost(void) { G.win = NULL; }

EXPORT void smc_set_surface(ANativeWindow* w, int width, int height) {
    if (G.created && w && w != G.win) G.surf_dirty = 1;
    G.win = w;
    if (G.w != width || G.h != height) G.size_dirty = 1;
    G.w = width; G.h = height;
}

#ifdef MOBILIX_OSMESA
// ---------- Zink (MobiLabs): Mesa OSMesa рисует прямо в буфер Android-окна ----------
// OSMesa (gallium + Zink) выполняет OpenGL на Vulkan-драйвере телефона и пишет кадр в память; мы блокируем буфер окна
// (ANativeWindow_lock), отдаём его OSMesa и по swap публикуем (unlockAndPost). Константы из GL/osmesa.h.
#include <android/native_window.h>
typedef void* OSMesaContext;
static struct {
    int on, cur;
    OSMesaContext ctx;
    OSMesaContext (*create_attribs)(const int*, OSMesaContext);
    int (*make)(OSMesaContext, void*, unsigned, int, int);
    void (*pix)(int, int);
    void* (*proc)(const char*);
    void (*destroy)(OSMesaContext);
} OS;
static void (*os_finish)(void);
static int os_locked = 0;
static int os_probe_on = 0;
EXPORT void smc_set_probe(int on) { os_probe_on = on; }   // включает только SDL3-шим (26.3+)
static void* os_bits; static int os_w, os_h, os_stride;
// диагностика чёрного экрана: сколько из 256 выбранных пикселей кадра не чёрные
static void os_probe_frame(void) {
    static int n = 0; n++;
    if (!os_probe_on) return;
    if (!(n <= 5 || n % 600 == 0) || !os_bits || os_w < 16 || os_h < 16) return;
    int lit = 0; unsigned c = 0;
    for (int j = 0; j < 16; j++) for (int i = 0; i < 16; i++) {
        unsigned char* px = (unsigned char*) os_bits + (size_t) ((j * os_h) / 16) * os_stride * 4 + (size_t) ((i * os_w) / 16) * 4;
        if (px[0] | px[1] | px[2]) lit++;
        if (i == 8 && j == 8) c = px[0] << 16 | px[1] << 8 | px[2];
    }
    ELOG("Zink: кадр %d, непустых пикселей %d/256, центр #%06x", n, lit, c);
}
// блокируем следующий буфер окна и привязываем к нему контекст
static void os_guard(int on);
static int os_lock_make(void) {
    ANativeWindow_Buffer b;
    if (!G.win || !OS.ctx) return 0;
    if (ANativeWindow_lock(G.win, &b, NULL) != 0) return 0;
    os_locked = 1; os_bits = b.bits; os_w = b.width; os_h = b.height; os_stride = b.stride;
    static int first = 1;
    if (first) os_guard(1);
    // OSMesaPixelStore работает с ТЕКУЩИМ контекстом потока: без него падает (null deref), поэтому сперва привязываем
    if (!OS.cur) OS.make(OS.ctx, b.bits, 0x1401 /*GL_UNSIGNED_BYTE*/, b.width, b.height);
    OS.pix(0x10 /*OSMESA_ROW_LENGTH*/, b.stride);
    OS.pix(0x11 /*OSMESA_Y_UP*/, 0);
    int ok = OS.make(OS.ctx, b.bits, 0x1401 /*GL_UNSIGNED_BYTE*/, b.width, b.height);
    if (first) { os_guard(0); first = 0; }
    OS.cur = ok ? 1 : 0;
    { static int n = 0; if (n < 3 || !ok) { n++; ELOG("Zink: MakeCurrent %s (буфер %dx%d stride %d формат %d)", ok ? "ok" : "НЕ УДАЛСЯ", b.width, b.height, b.stride, b.format); } }
    return ok;
}
static void os_unlock(void) { if (os_locked) { ANativeWindow_unlockAndPost(G.win); os_locked = 0; } }
// glXGetProcAddress нужен LWJGL (мы указываем libname = libglfw.so)
EXPORT void* glXGetProcAddress(const char* n) { return OS.proc ? OS.proc(n) : NULL; }
EXPORT void* glXGetProcAddressARB(const char* n) { return OS.proc ? OS.proc(n) : NULL; }
#define OS_ON (OS.on)
#else
#define OS_ON 0
#endif


#ifdef MOBILIX_OSMESA
// диагностика нативного падения внутри Mesa/Zink: печатаем сигнал и стек в game.log, затем передаём сигнал дальше
static struct sigaction os_old[32];
struct bt_state { int n; };
static _Unwind_Reason_Code bt_cb(struct _Unwind_Context* c, void* arg) {
    struct bt_state* st = (struct bt_state*) arg;
    uintptr_t pc = _Unwind_GetIP(c);
    if (pc && st->n < 28) {
        Dl_info di;
        if (dladdr((void*) pc, &di) && di.dli_fname) ELOG("  #%d pc %p %s (%s+%ld)", st->n, (void*) pc, di.dli_fname, di.dli_sname ? di.dli_sname : "?", di.dli_saddr ? (long) (pc - (uintptr_t) di.dli_saddr) : 0L);
        if (dladdr((void*) pc, &di) && di.dli_fbase) ELOG("     файловое смещение 0x%lx", (long) (pc - (uintptr_t) di.dli_fbase));
        else ELOG("  #%d pc %p", st->n, (void*) pc);
        st->n++;
    }
    return st->n >= 28 ? _URC_END_OF_STACK : _URC_NO_REASON;
}
static void os_sig(int sig, siginfo_t* info, void* ctx) {
    ELOG("СИГНАЛ %d в OSMesa/Zink, адрес %p", sig, info ? info->si_addr : NULL);
    if (info && sig == SIGSEGV && ((uintptr_t) info->si_addr & 0xfff) == 0 && info->si_addr) {
        char t[65]; const unsigned char* q = (const unsigned char*) info->si_addr - 64;
        for (int i = 0; i < 64; i++) t[i] = (q[i] >= 32 && q[i] < 127) ? (char) q[i] : '.';
        t[64] = 0;
        ELOG("  64 байта перед адресом: [%s]", t);
    }
    if (ctx) { ucontext_t* uc = (ucontext_t*) ctx; ELOG("  x0=%llx x1=%llx x2=%llx", (unsigned long long) uc->uc_mcontext.regs[0], (unsigned long long) uc->uc_mcontext.regs[1], (unsigned long long) uc->uc_mcontext.regs[2]); }
    struct bt_state st = {0};
    _Unwind_Backtrace(bt_cb, &st);
    usleep(400000);   // дать потоку лога дописать файл
    struct sigaction* o = &os_old[sig];
    sigaction(sig, o, NULL);
    if ((o->sa_flags & SA_SIGINFO) && o->sa_sigaction) o->sa_sigaction(sig, info, ctx);
    else if (o->sa_handler && o->sa_handler != SIG_DFL && o->sa_handler != SIG_IGN) o->sa_handler(sig);
    else raise(sig);
}
static void os_guard(int on) {
    static const int sigs[] = { SIGSEGV, SIGABRT, SIGBUS, SIGILL, SIGFPE };
    for (unsigned i = 0; i < sizeof sigs / sizeof *sigs; i++) {
        if (on) { struct sigaction a; memset(&a, 0, sizeof a); a.sa_sigaction = os_sig; a.sa_flags = SA_SIGINFO | SA_ONSTACK; sigemptyset(&a.sa_mask); sigaction(sigs[i], &a, &os_old[sigs[i]]); }
        else sigaction(sigs[i], &os_old[sigs[i]], NULL);
    }
}
#endif

EXPORT void smc_set_gl_lib(const char* path) {
    G.gl_lib = dlopen(path, RTLD_NOW | RTLD_GLOBAL);
    LOG("gl lib %s -> %p", path, G.gl_lib);
    if (!G.gl_lib) ELOG("не удалось загрузить GL-библиотеку %s: %s", path, dlerror());
    { const char* ad = getenv("MG_ANGLE_DIR"); if (G.gl_lib && ad && *ad && !strstr(path, "OSMesa")) egl_use_mg(G.gl_lib); }
#ifdef MOBILIX_OSMESA
    if (G.gl_lib && strstr(path, "OSMesa")) {
        OS.create_attribs = (OSMesaContext (*)(const int*, OSMesaContext)) dlsym(G.gl_lib, "OSMesaCreateContextAttribs");
        OS.make = (int (*)(OSMesaContext, void*, unsigned, int, int)) dlsym(G.gl_lib, "OSMesaMakeCurrent");
        OS.pix = (void (*)(int, int)) dlsym(G.gl_lib, "OSMesaPixelStore");
        OS.proc = (void* (*)(const char*)) dlsym(G.gl_lib, "OSMesaGetProcAddress");
        OS.destroy = (void (*)(OSMesaContext)) dlsym(G.gl_lib, "OSMesaDestroyContext");
        OS.on = OS.create_attribs && OS.make && OS.pix && OS.proc;
        // OSMesa из PojavLauncher читает дескриптор libvulkan из переменной VULKAN_PTR (strtoul(getenv(...)) без проверки на NULL)
        {
            void* vk = NULL;
            // Turnip (только MobiLabs): драйвер грузит отдельная libmobilix_turnip.so, в libglfw.so libadrenotools не линкуется
            const char* tdir = getenv("MOBILIX_TURNIP_DIR");
            if (tdir && getenv("MOBILIX_TURNIP_LIB") && getenv("MOBILIX_NATIVE_DIR")) {
                char so[512]; snprintf(so, sizeof so, "%s/libmobilix_turnip.so", getenv("MOBILIX_NATIVE_DIR"));
                void* th = dlopen(so, RTLD_NOW | RTLD_LOCAL);
                typedef void* (*TurnipOpen)(const char*, const char*, const char*, const char*);
                TurnipOpen open_fn = th ? (TurnipOpen) dlsym(th, "mobilix_open_turnip") : NULL;
                if (open_fn) {
                    ELOG("Turnip: загрузка драйвера %s/%s", tdir, getenv("MOBILIX_TURNIP_LIB"));
                    vk = open_fn(tdir, getenv("MOBILIX_TURNIP_LIB"), getenv("MOBILIX_NATIVE_DIR"), getenv("MOBILIX_TURNIP_TMP"));
                    ELOG("Turnip: adrenotools_open_libvulkan -> %p", vk);
                } else ELOG("Turnip: libmobilix_turnip.so не загрузилась: %s", dlerror());
            }
            if (!vk) vk = dlopen("libvulkan.so", RTLD_NOW | RTLD_GLOBAL);
            // Mesa делает dlsym(<VULKAN_PTR>, "vkGetInstanceProcAddr"): в переменной нужен именно дескриптор dlopen, а не адрес функции
            if (vk) { char hex[32]; snprintf(hex, sizeof hex, "%lx", (unsigned long) vk); setenv("VULKAN_PTR", hex, 1); ELOG("Zink: VULKAN_PTR=%s (дескриптор libvulkan.so)", hex); }
            else ELOG("Zink: libvulkan.so не загрузилась: %s", dlerror());
        }
        ELOG("OSMesa/Zink: %s (create=%p make=%p pix=%p proc=%p)", OS.on ? "функции найдены" : "ОШИБКА: нет функций OSMesa", (void*) OS.create_attribs, (void*) OS.make, (void*) OS.pix, (void*) OS.proc);
    }
#endif
}

static double now(void) {
    struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t);
    return (t.tv_sec - G.t0.tv_sec) + (t.tv_nsec - G.t0.tv_nsec) / 1e9;
}

// ---------- инициализация ----------
EXPORT int glfwInit(void) {
    clock_gettime(CLOCK_MONOTONIC, &G.t0);
    G.vm.width = G.w ? G.w : 1920; G.vm.height = G.h ? G.h : 1080;
    G.vm.redBits = G.vm.greenBits = G.vm.blueBits = 8; G.vm.refreshRate = 60;
    G.monlist[0] = &G.mon;
    LOG("glfwInit"); ELOG("glfwInit вызван");
    return 1;
}
EXPORT void glfwTerminate(void) { LOG("glfwTerminate"); }
EXPORT void glfwInitHint(int h, int v) {}
EXPORT void glfwGetVersion(int* a, int* b, int* c) { if (a) *a = 3; if (b) *b = 3; if (c) *c = 8; }
EXPORT const char* glfwGetVersionString(void) { return "3.3.8 Mobilix (Android EGL)"; }
EXPORT int glfwGetError(const char** d) { if (d) *d = NULL; return 0; }
EXPORT errfun glfwSetErrorCallback(errfun f) { errfun o = G.err; G.err = f; return o; }
EXPORT int glfwGetPlatform(void) { return 0x60005; }
EXPORT int glfwPlatformSupported(int p) { return p == 0x60005; }

// ---------- окно и контекст ----------
EXPORT void glfwDefaultWindowHints(void) {}
EXPORT void glfwWindowHint(int h, int v) {}
EXPORT void glfwWindowHintString(int h, const char* v) {}

EXPORT void* glfwCreateWindow(int width, int height, const char* title, void* monitor, void* share) {
    ELOG("glfwCreateWindow вызван (win=%p)", (void*) G.win);
    if (!G.win) { if (G.err) G.err(0x10008, "нет Android-поверхности"); return NULL; }
#ifdef MOBILIX_OSMESA
    if (OS.on) {
        ANativeWindow_setBuffersGeometry(G.win, 0, 0, 1 /*WINDOW_FORMAT_RGBA_8888*/);
        const int at[] = { 0x22 /*FORMAT*/, 0x1908 /*GL_RGBA*/, 0x30 /*DEPTH_BITS*/, 24, 0x31 /*STENCIL_BITS*/, 8, 0x32 /*ACCUM_BITS*/, 0,
            0x33 /*PROFILE*/, 0x34 /*CORE_PROFILE*/, 0x36 /*MAJOR*/, 3, 0x37 /*MINOR*/, 3, 0 };
        ELOG("Zink: создаю контекст OSMesa (окно %dx%d)", G.w, G.h);
        os_guard(1);
        OS.ctx = OS.create_attribs(at, NULL);
        os_guard(0);
        if (!OS.ctx) { ELOG("OSMesaCreateContextAttribs вернул NULL"); return NULL; }
        os_finish = (void (*)(void)) OS.proc("glFinish");
        ELOG("Zink: контекст создан");
        G.created = 1;
        LOG("glfwCreateWindow (Zink) ok %dx%d", G.w, G.h);
        return &G;
    }
#endif
    G.dpy = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (!eglInitialize(G.dpy, 0, 0)) { LOG("eglInitialize fail"); return NULL; }
    const EGLint attr[] = { EGL_RENDERABLE_TYPE, 0x40, EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
        EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
        EGL_DEPTH_SIZE, 24, EGL_STENCIL_SIZE, 8, EGL_NONE };
    EGLint n = 0;
    if (!eglChooseConfig(G.dpy, attr, &G.cfg, 1, &n) || n < 1) { LOG("no egl config"); return NULL; }
    G.surf = eglCreateWindowSurface(G.dpy, G.cfg, G.win, NULL);
    const EGLint c32[] = { 0x3098, 3, 0x30FB, 2, EGL_NONE };
    const EGLint c30[] = { 0x3098, 3, EGL_NONE };
    G.ctx = eglCreateContext(G.dpy, G.cfg, EGL_NO_CONTEXT, c32);
    if (G.ctx == EGL_NO_CONTEXT) G.ctx = eglCreateContext(G.dpy, G.cfg, EGL_NO_CONTEXT, c30);
    if (G.surf == EGL_NO_SURFACE || G.ctx == EGL_NO_CONTEXT) { LOG("egl surface/context fail 0x%x", eglGetError()); return NULL; }
    G.created = 1;
    LOG("glfwCreateWindow ok %dx%d", G.w, G.h);
    return &G;
}
EXPORT void glfwDestroyWindow(void* w) {
    if (!G.created) return;
#ifdef MOBILIX_OSMESA
    if (OS.on) { OS.make(NULL, NULL, 0x1401, 0, 0); os_unlock(); if (OS.destroy && OS.ctx) OS.destroy(OS.ctx); OS.ctx = NULL; OS.cur = 0; G.created = 0; return; }
#endif
    eglMakeCurrent(G.dpy, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    eglDestroyContext(G.dpy, G.ctx); eglDestroySurface(G.dpy, G.surf);
    G.created = 0;
}
static int g4_inited = 0;
static void g4_fbsize(int* w, int* h) { *w = G.w; *h = G.h; }
static void* g4_proc(const char* n) { return (void*) eglGetProcAddress(n); }
// gl4es (собран с NOEGL): ему нужен текущий контекст GLES, поэтому инициализируем после первого MakeCurrent
static void g4_init(void) {
    if (g4_inited || !G.gl_lib) return;
    void (*init)(void) = (void (*)(void)) dlsym(G.gl_lib, "initialize_gl4es");
    if (!init) return;
    g4_inited = 1;
    void (*sp)(void* (*)(const char*)) = (void (*)(void* (*)(const char*))) dlsym(G.gl_lib, "set_getprocaddress");
    void (*sf)(void (*)(int*, int*)) = (void (*)(void (*)(int*, int*))) dlsym(G.gl_lib, "set_getmainfbsize");
    if (sp) sp(g4_proc);
    if (sf) sf(g4_fbsize);
    init();
    LOG("gl4es initialised");
}
EXPORT void glfwMakeContextCurrent(void* w) {
    if (w) {   // поток рендера: приоритет выше обычного (как у UI-потоков Android), один раз на поток
        static __thread int prio_done = 0;
        if (!prio_done) { prio_done = 1; int r = setpriority(PRIO_PROCESS, (id_t) syscall(SYS_gettid), -4); ELOG("приоритет потока рендера: %s", r == 0 ? "-4" : "не удалось изменить"); }
    }
#ifdef MOBILIX_OSMESA
    if (OS.on) {
        if (w) { if (!os_locked) os_lock_make(); }
        else { OS.make(NULL, NULL, 0x1401, 0, 0); os_unlock(); OS.cur = 0; }
        return;
    }
#endif
    if (w) { eglMakeCurrent(G.dpy, G.surf, G.surf, G.ctx); g4_init(); }
    else eglMakeCurrent(G.dpy, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
}
EXPORT void* glfwGetCurrentContext(void) {
#ifdef MOBILIX_OSMESA
    if (OS.on) return OS.cur ? (void*) &G : NULL;
#endif
    return eglGetCurrentContext() != EGL_NO_CONTEXT ? (void*) &G : NULL; }
EXPORT void glfwSwapInterval(int i) { if (G.dpy) eglSwapInterval(G.dpy, i); }
static int g_fps = 0;
static double g_swapT = 0;                           // время внутри swap за период диагностики
static double g_lastFrame = 0;
EXPORT void smc_set_fps(int fps) { g_fps = fps; }

EXPORT void* glfwGetProcAddress(const char* name);
EXPORT void glfwSwapBuffers(void* w) {
    if (!G.created) return;
    if (!G.win) { usleep(30000); return; }            // поверхность потеряна (приложение свёрнуто)
    if (G.surf_dirty && !OS_ON) {                      // вернулись: новая поверхность
        G.surf_dirty = 0;
        eglMakeCurrent(G.dpy, EGL_NO_SURFACE, EGL_NO_SURFACE, G.ctx);
        if (G.surf != EGL_NO_SURFACE) eglDestroySurface(G.dpy, G.surf);
        G.surf = eglCreateWindowSurface(G.dpy, G.cfg, G.win, NULL);
        eglMakeCurrent(G.dpy, G.surf, G.surf, G.ctx);
        G.size_dirty = 1;
        LOG("поверхность пересоздана %dx%d", G.w, G.h);
    }
    double ts_swap = now();
    if (g4_inited) {
        static void (*pre)(void), (*post)(void); static int look = 0;
        if (!look) { look = 1; pre = (void (*)(void)) dlsym(G.gl_lib, "gl4es_pre_swap"); post = (void (*)(void)) dlsym(G.gl_lib, "gl4es_post_swap"); }
        if (pre) pre();
    }
    int swapped;
#ifdef MOBILIX_OSMESA
    if (OS.on) {
        // кадр готов: дожидаемся OSMesa, публикуем буфер окна и сразу блокируем следующий
        if (os_finish) os_finish();
        os_probe_frame();
        os_unlock();
        G.surf_dirty = 0;
        swapped = os_lock_make();
        if (!swapped) usleep(5000);
    } else
#endif
    swapped = eglSwapBuffers(G.dpy, G.surf);
    if (g4_inited) { static void (*post2)(void); static int l2 = 0; if (!l2) { l2 = 1; post2 = (void (*)(void)) dlsym(G.gl_lib, "gl4es_post_swap"); } if (post2) post2(); }
    if (swapped == EGL_FALSE && !OS_ON) G.surf_dirty = G.win ? 1 : 0;
    g_swapT += now() - ts_swap;
    if (g_fps > 0) {                                   // ограничение FPS (стабилизация производительности)
        double target = 1.0 / g_fps, t = now(), wait = g_lastFrame + target - t;
        if (wait > 0 && wait < 0.2) usleep((useconds_t) (wait * 1e6));
        g_lastFrame = now();
    }
    // диагностика: FPS и видеочип раз в 5 секунд пишем в game.log
    {
        static int frames = 0, info = 0; static double t5 = 0;
        frames++;
        double t = now();
        if (t5 == 0) t5 = t;
        if (t - t5 >= 5.0) {
            if (!info) {
                info = 1;
                const unsigned char* (*gs)(unsigned int) = (const unsigned char* (*)(unsigned int)) (OS_ON ? glfwGetProcAddress("glGetString") : (void*) eglGetProcAddress("glGetString"));
                if (gs) fprintf(stderr, "[Mobilix] GPU: %s | %s\n", (const char*) gs(0x1F01), (const char*) gs(0x1F02));
            }
            {
                double per = (t - t5) * 1000.0 / frames, sw = g_swapT * 1000.0 / frames;
                fprintf(stderr, "[Mobilix] FPS: %.1f (кадров %d за %.1f с) | на кадр %.0f мс: в swap/GPU %.0f мс, остальное (игра+GL-слой) %.0f мс\n",
                        frames / (t - t5), frames, t - t5, per, sw, per - sw);
                g_swapT = 0;
            }
            fflush(stderr);
            frames = 0; t5 = t;
        }
    }
}

EXPORT void* glfwGetProcAddress(const char* name) {
#ifdef MOBILIX_OSMESA
    if (OS.on) return OS.proc(name);
#endif
    void* p = G.gl_lib ? dlsym(G.gl_lib, name) : NULL;
    return p ? p : (void*) eglGetProcAddress(name);
}
EXPORT int glfwExtensionSupported(const char* e) { return 0; }

// ---------- события ----------
EXPORT void glfwPollEvents(void) {
    if (G.size_dirty) {
        G.size_dirty = 0;
        G.vm.width = G.w; G.vm.height = G.h;
        if (G.fbsize) G.fbsize(&G, G.w, G.h);
        if (G.size) G.size(&G, G.w, G.h);
    }
    for (;;) {
        Ev e;
        pthread_mutex_lock(&qm);
        if (qh == qt) { pthread_mutex_unlock(&qm); break; }
        e = q[qh]; qh = (qh + 1) % QN;
        pthread_mutex_unlock(&qm);
        switch (e.type) {
            case 1: { int k = (int) e.a, act = e.c & 15, mods = e.c >> 4;
                if (k >= 0 && k < 512) G.keys[k] = (char) act;
                if (G.key) G.key(&G, k, (int) e.b, act, mods); break; }
            case 2: if (G.chr) G.chr(&G, (unsigned) e.a); if (G.chrmods) G.chrmods(&G, (unsigned) e.a, 0); break;
            case 3: G.cx = e.a; G.cy = e.b; if (G.cpos) G.cpos(&G, e.a, e.b); break;
            case 4: { int b = (int) e.a; if (b >= 0 && b < 16) G.mouse[b] = (char) e.c;
                if (G.mbtn) G.mbtn(&G, b, e.c, 0); break; }
            case 5: if (G.scroll) G.scroll(&G, e.a, e.b); break;
            case 6: if (G.focus) G.focus(&G, e.c); break;
        }
    }
}
EXPORT void glfwWaitEvents(void) { usleep(2000); glfwPollEvents(); }
EXPORT void glfwWaitEventsTimeout(double t) { usleep(2000); glfwPollEvents(); }
EXPORT void glfwPostEmptyEvent(void) {}

#define SETCB(name, type, field) EXPORT type name(void* w, type f) { type o = G.field; G.field = f; return o; }
SETCB(glfwSetKeyCallback, keyfun, key)
SETCB(glfwSetCharCallback, charfun, chr)
SETCB(glfwSetCharModsCallback, charmodsfun, chrmods)
SETCB(glfwSetMouseButtonCallback, mbfun, mbtn)
SETCB(glfwSetCursorPosCallback, cposfun, cpos)
SETCB(glfwSetCursorEnterCallback, centerfun, center)
SETCB(glfwSetScrollCallback, scrollfun, scroll)
SETCB(glfwSetDropCallback, dropfun, drop)
SETCB(glfwSetWindowSizeCallback, sizefun, size)
SETCB(glfwSetFramebufferSizeCallback, sizefun, fbsize)
SETCB(glfwSetWindowPosCallback, sizefun, pos)
SETCB(glfwSetWindowFocusCallback, focusfun, focus)
SETCB(glfwSetWindowCloseCallback, closefun, close)
SETCB(glfwSetWindowIconifyCallback, centerfun, iconify)
SETCB(glfwSetWindowRefreshCallback, closefun, refresh)
SETCB(glfwSetWindowMaximizeCallback, centerfun, maximize)
SETCB(glfwSetWindowContentScaleCallback, scalefun, scale)

// GLFW 3.4/3.5 (LWJGL 3.4.x, игры 26.x): IME и прочее. Ввода IME нет, функции нужны лишь чтобы LWJGL нашёл их адреса
EXPORT void* glfwSetPreeditCallback(void* w, void* f) { return 0; }
EXPORT void* glfwSetIMEStatusCallback(void* w, void* f) { return 0; }
EXPORT void* glfwSetPreeditCandidateCallback(void* w, void* f) { return 0; }
EXPORT void glfwResetPreeditText(void* w) {}
EXPORT void glfwSetPreeditCursorRectangle(void* w, int x, int y, int cw, int ch) {}
EXPORT void glfwGetPreeditCursorRectangle(void* w, int* x, int* y, int* cw, int* ch) { if (x) *x = 0; if (y) *y = 0; if (cw) *cw = 0; if (ch) *ch = 0; }
EXPORT int glfwGetIMEStatus(void* w) { return 0; }
EXPORT const char* glfwGetPreeditCandidate(void* w, int i) { return 0; }
EXPORT void glfwInitVulkanLoader(void* f) {}
EXPORT void glfwSetX11SelectionString(const char* s) {}
EXPORT const char* glfwGetX11SelectionString(void) { return 0; }

// ---------- состояние окна ----------
EXPORT int glfwWindowShouldClose(void* w) { return G.should_close; }
EXPORT void glfwSetWindowShouldClose(void* w, int v) { G.should_close = v; }
EXPORT void glfwGetFramebufferSize(void* w, int* a, int* b) { if (a) *a = G.w; if (b) *b = G.h; }
EXPORT void glfwGetWindowSize(void* w, int* a, int* b) { if (a) *a = G.w; if (b) *b = G.h; }
EXPORT void glfwGetWindowPos(void* w, int* a, int* b) { if (a) *a = 0; if (b) *b = 0; }
EXPORT void glfwGetWindowFrameSize(void* w, int* l, int* t, int* r, int* b) { if (l) *l = 0; if (t) *t = 0; if (r) *r = 0; if (b) *b = 0; }
EXPORT void glfwGetWindowContentScale(void* w, float* x, float* y) { if (x) *x = 1.0f; if (y) *y = 1.0f; }
EXPORT void glfwSetWindowSize(void* w, int a, int b) {}
EXPORT void glfwSetWindowPos(void* w, int a, int b) {}
EXPORT void glfwSetWindowTitle(void* w, const char* t) {}
EXPORT void glfwSetWindowIcon(void* w, int n, const void* img) {}
EXPORT void glfwSetWindowSizeLimits(void* w, int a, int b, int c, int d) {}
EXPORT void glfwSetWindowAspectRatio(void* w, int a, int b) {}
EXPORT void glfwShowWindow(void* w) {}
EXPORT void glfwHideWindow(void* w) {}
EXPORT void glfwFocusWindow(void* w) {}
EXPORT void glfwMaximizeWindow(void* w) {}
EXPORT void glfwRestoreWindow(void* w) {}
EXPORT void glfwIconifyWindow(void* w) {}
EXPORT void glfwRequestWindowAttention(void* w) {}
EXPORT void glfwSetWindowAttrib(void* w, int a, int v) {}
EXPORT int glfwGetWindowAttrib(void* w, int a) {
    switch (a) { case 0x20001: return 1; case 0x20004: return 1; case 0x2000B: return 1; default: return 0; }
}
EXPORT void* glfwGetWindowMonitor(void* w) { return NULL; }
EXPORT void glfwSetWindowMonitor(void* w, void* m, int x, int y, int ww, int h, int r) {}
EXPORT void glfwSetWindowUserPointer(void* w, void* p) { G.user = p; }
EXPORT void* glfwGetWindowUserPointer(void* w) { return G.user; }

// ---------- мониторы ----------
EXPORT void* glfwGetPrimaryMonitor(void) { return &G.mon; }
EXPORT void** glfwGetMonitors(int* n) { if (n) *n = 1; G.monlist[0] = &G.mon; return G.monlist; }
EXPORT void glfwGetMonitorPos(void* m, int* x, int* y) { if (x) *x = 0; if (y) *y = 0; }
EXPORT void glfwGetMonitorPhysicalSize(void* m, int* x, int* y) { if (x) *x = 0; if (y) *y = 0; }
EXPORT void glfwGetMonitorContentScale(void* m, float* x, float* y) { if (x) *x = 1.0f; if (y) *y = 1.0f; }
EXPORT const char* glfwGetMonitorName(void* m) { return "Android"; }
EXPORT const VidMode* glfwGetVideoMode(void* m) { return &G.vm; }
EXPORT const VidMode* glfwGetVideoModes(void* m, int* n) { if (n) *n = 1; return &G.vm; }
EXPORT void* glfwSetMonitorCallback(void* f) { return NULL; }

// ---------- ввод ----------
EXPORT void glfwSetInputMode(void* w, int mode, int v) { if (mode == 0x33001) G.cursor_mode = v; }
EXPORT int glfwGetInputMode(void* w, int mode) { return mode == 0x33001 ? G.cursor_mode : 0; }
EXPORT int glfwRawMouseMotionSupported(void) { return 0; }
EXPORT int glfwGetKey(void* w, int k) { return (k >= 0 && k < 512) ? G.keys[k] : 0; }
EXPORT int glfwGetMouseButton(void* w, int b) { return (b >= 0 && b < 16) ? G.mouse[b] : 0; }
EXPORT void glfwGetCursorPos(void* w, double* x, double* y) { if (x) *x = G.cx; if (y) *y = G.cy; }
EXPORT void glfwSetCursorPos(void* w, double x, double y) { G.cx = x; G.cy = y; }
EXPORT const char* glfwGetKeyName(int k, int s) { return NULL; }
EXPORT int glfwGetKeyScancode(int k) { return k; }
EXPORT void* glfwCreateCursor(const void* img, int x, int y) { return (void*) 1; }
EXPORT void* glfwCreateStandardCursor(int s) { return (void*) 1; }
EXPORT void glfwDestroyCursor(void* c) {}
EXPORT void glfwSetCursor(void* w, void* c) {}
EXPORT void glfwSetClipboardString(void* w, const char* s) { free(G.clip); G.clip = s ? strdup(s) : NULL; }
EXPORT const char* glfwGetClipboardString(void* w) { return G.clip ? G.clip : ""; }

// ---------- время ----------
EXPORT double glfwGetTime(void) { return now() + G.toff; }
EXPORT void glfwSetTime(double t) { G.toff = t - now(); }
EXPORT uint64_t glfwGetTimerValue(void) { return (uint64_t) (now() * 1e9); }
EXPORT uint64_t glfwGetTimerFrequency(void) { return 1000000000ULL; }

// ---------- прочее ----------
EXPORT int glfwJoystickPresent(int j) { return 0; }
EXPORT int glfwJoystickIsGamepad(int j) { return 0; }
EXPORT const char* glfwGetJoystickName(int j) { return NULL; }
EXPORT const char* glfwGetJoystickGUID(int j) { return NULL; }
EXPORT const float* glfwGetJoystickAxes(int j, int* n) { if (n) *n = 0; return NULL; }
EXPORT const unsigned char* glfwGetJoystickButtons(int j, int* n) { if (n) *n = 0; return NULL; }
EXPORT const unsigned char* glfwGetJoystickHats(int j, int* n) { if (n) *n = 0; return NULL; }
EXPORT const char* glfwGetGamepadName(int j) { return NULL; }
EXPORT int glfwGetGamepadState(int j, void* s) { return 0; }
EXPORT int glfwUpdateGamepadMappings(const char* s) { return 1; }
EXPORT void* glfwSetJoystickCallback(void* f) { return NULL; }
EXPORT int glfwVulkanSupported(void) { return 0; }
EXPORT const char** glfwGetRequiredInstanceExtensions(uint32_t* c) { if (c) *c = 0; return NULL; }

// ---------- дополнительные заглушки (нужны LWJGL 3.3.3 при загрузке) ----------
EXPORT void glfwInitAllocator(const void* a) { (void)a; }
EXPORT const void* glfwGetGammaRamp(void* m) { (void)m; return NULL; }
EXPORT void glfwSetGamma(void* m, float g) { (void)m; (void)g; }
EXPORT void glfwSetGammaRamp(void* m, const void* r) { (void)m; (void)r; }
EXPORT void* glfwGetInstanceProcAddress(void* i, const char* n) { (void)i; (void)n; return NULL; }
EXPORT void* glfwGetJoystickUserPointer(int j) { (void)j; return NULL; }
EXPORT void glfwSetJoystickUserPointer(int j, void* p) { (void)j; (void)p; }
static void* g_monptr;
EXPORT void* glfwGetMonitorUserPointer(void* m) { (void)m; return g_monptr; }
EXPORT void glfwSetMonitorUserPointer(void* m, void* p) { (void)m; g_monptr = p; }
EXPORT void glfwGetMonitorWorkarea(void* m, int* x, int* y, int* w, int* h) {
    (void)m; if (x) *x = 0; if (y) *y = 0; if (w) *w = G.w; if (h) *h = G.h;
}
EXPORT int glfwGetPhysicalDevicePresentationSupport(void* i, void* d, unsigned q) { (void)i; (void)d; (void)q; return 0; }
EXPORT int glfwCreateWindowSurface(void* i, void* w, const void* a, void* s) { (void)i; (void)w; (void)a; (void)s; return -7; }
EXPORT float glfwGetWindowOpacity(void* w) { (void)w; return 1.0f; }
EXPORT void glfwSetWindowOpacity(void* w, float o) { (void)w; (void)o; }
EXPORT const char* glfwGetWindowTitle(void* w) { (void)w; return "Minecraft"; }

EXPORT int smc_cursor_mode(void) { return G.cursor_mode; }

// ---------- общий контекст (SDL3, игра 26.3+): второе «окно» с контекстом для фоновых потоков, без поверхности ----------
// Только для libSDL3.so; на GLFW-путь (все версии до 26.3) не влияет.
EXPORT void* smc_ctx_create_shared(void) {
    if (OS_ON || !G.created || !G.dpy || G.ctx == EGL_NO_CONTEXT) return NULL;
    const EGLint c32[] = { 0x3098, 3, 0x30FB, 2, EGL_NONE };
    const EGLint c30[] = { 0x3098, 3, EGL_NONE };
    EGLContext c = eglCreateContext(G.dpy, G.cfg, G.ctx, c32);
    if (c == EGL_NO_CONTEXT) c = eglCreateContext(G.dpy, G.cfg, G.ctx, c30);
    ELOG("общий контекст: %s (0x%x)", c == EGL_NO_CONTEXT ? "НЕ создан" : "создан", c == EGL_NO_CONTEXT ? eglGetError() : 0);
    return c == EGL_NO_CONTEXT ? NULL : (void*) c;
}
EXPORT int smc_ctx_make_current(void* c) {
    if (OS_ON || !G.dpy || !c) return 0;
    int ok = eglMakeCurrent(G.dpy, EGL_NO_SURFACE, EGL_NO_SURFACE, (EGLContext) c);
    if (!ok) ELOG("общий контекст: eglMakeCurrent не удался (0x%x)", eglGetError());
    return ok;
}
EXPORT void smc_ctx_destroy(void* c) { if (!OS_ON && G.dpy && c) eglDestroyContext(G.dpy, (EGLContext) c); }
