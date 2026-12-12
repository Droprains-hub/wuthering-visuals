// wuwa_hook v1 - LSPosed native payload for 鸣潮 3.8.0 (arm64-v8a)
//
//  1) FEngineLoop::Tick inline hook -> GameThread context
//  2) ANativeWindow_setFrameRate(120) -> display 120Hz
//  3) GetDeviceProfileDeviceScore hook -> 3000
//  4) ProcessUserConsoleInput hook -> rewrite quality CVar commands
//  5) FConsoleVariable<float>::Set -> force r.ViewDistanceScale
//
// The UI switch in the app writes <game files>/wuwa_hook/enabled. Every tick
// callback re-reads it, so the feature can be toggled without restarting the game.
// <game files>/wuwa_hook/state.txt records the injection result for the app to read.
#include <jni.h>
#include <dlfcn.h>
#include <unistd.h>
#include <cstdio>
#include <cstdarg>
#include <cstring>
#include <strings.h>
#include <cstdint>
#include <cerrno>
#include <thread>
#include <string>
#include <atomic>
#include <chrono>
#include <android/log.h>
#include <sys/mman.h>

#include "quality_config.h"
#include "rt_ui_spoof.h"

#define TAG "WuwaHook"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)

using SetMaxFPSFn    = void  (*)(void* self, float fps);
using GetMaxFPSFn    = float (*)(void* self);
using SetFramePaceFn = void  (*)(int pace);
using GetFramePaceFn = int   (*)();
using SetFrameRateFn = int   (*)(void* window, float frameRate, int compatibility);
using SetBufGeomFn   = int   (*)(void* window, int width, int height, int format);

static void*            g_ue4       = nullptr;
static void*            g_engineSym = nullptr;
static SetMaxFPSFn      g_setMaxFPS = nullptr;
static GetMaxFPSFn      g_getMaxFPS = nullptr;
static SetFramePaceFn   g_setPace   = nullptr;
static GetFramePaceFn   g_getPace   = nullptr;
static SetFrameRateFn   g_setFrameRate = nullptr;
static SetBufGeomFn     g_setBufGeom = nullptr;
static void*            g_libandroid = nullptr;
static std::atomic<bool> g_stop{false};
static std::atomic<int>  g_target{120};
static std::atomic<bool> g_enabled{false};
static unsigned long long g_base = 0;
static char             g_statePath[512];
static char             g_flagPath[512];
static char             g_modePath[512];
static char             g_native120Path[512];
static char             g_targetFpsPath[512];
static std::atomic<int> g_mode{0};  // 0 = extreme, 1 = limit
static std::atomic<bool> g_native120{false};
static std::atomic<int> g_targetFps{120};
static bool             g_stateFirst = true;

// libUE4.so 3.8.0 st_value (file offset == st_value because the first LOAD has p_vaddr 0)
static const unsigned long long OFF_GENGINE   = 0x12D3B4D8ULL;
static const unsigned long long OFF_SETPACE   = 0xCEE8918ULL;
static const unsigned long long OFF_GETPACE   = 0xCEE8784ULL;
static const unsigned long long OFF_SETMAXFPS = 0xF798464ULL;
static const unsigned long long OFF_GETMAXFPS = 0xF798404ULL;
static const unsigned long long OFF_ENGINELOOP_TICK = 0x9E82E48ULL;
static const unsigned long long OFF_ANDROID_NATIVE_WINDOW = 0x12B288B8ULL;
static const unsigned long long OFF_CONSOLEMGR_SINGLETON = 0x12A713A0ULL;
static const unsigned long long OFF_DEVICE_SCORE_GETTER = 0xAC25AFCULL;
static const unsigned long long OFF_CONSOLE_INPUT = 0xCA6E480ULL;
static const unsigned long long OFF_CVAR_SET_INT   = 0xCA76C3CULL;
static const unsigned long long OFF_CVAR_SET_FLOAT = 0xCA76D4CULL;
// 3.8.0 导出符号（llvm-readelf --dyn-syms libUE4.so）：
// 游戏设置 UI 用这些 Blueprint 函数判断是否显示「插帧 / Vulkan」。
static const unsigned long long OFF_UI_IS_AFME_SUPPORTED = 0xF1D5100ULL;
static const unsigned long long OFF_UI_IS_AFME_VALID     = 0xF1D5A64ULL;
static const unsigned long long OFF_UI_SUPPORT_VULKAN    = 0xAC2FC60ULL;
static const unsigned long long OFF_UI_VULKAN_SATISFIED  = 0xC9FB8F0ULL;
// Blueprint exec thunks：只影响 UMG/蓝图查询，不改变引擎内部真实能力判断。
static const unsigned long long OFF_UI_EXEC_IS_AFME_SUPPORTED = 0xFA15C4CULL;
static const unsigned long long OFF_UI_EXEC_IS_AFME_VALID     = 0xFA15C14ULL;
static const unsigned long long OFF_UI_EXEC_SUPPORT_VULKAN    = 0xADB870CULL;

static void state(const char* fmt, ...) {
    char buf[1024];
    va_list ap; va_start(ap, fmt);
    vsnprintf(buf, sizeof(buf), fmt, ap);
    va_end(ap);
    LOGI("%s", buf);
    if (!g_statePath[0]) return;
    FILE* f = fopen(g_statePath, g_stateFirst ? "w" : "a");
    if (!f) return;
    g_stateFirst = false;
    fprintf(f, "%s\n", buf);
    fclose(f);
}

/** The app writes 0/1 here. A missing file means the feature is off. */
static bool read_enabled_flag() {
    if (!g_flagPath[0]) return false;
    FILE* f = fopen(g_flagPath, "r");
    if (!f) return false;
    char buf[8] = {0};
    size_t n = fread(buf, 1, sizeof(buf) - 1, f);
    fclose(f);
    if (n == 0) return false;
    return buf[0] == '1';
}

/** The selected profile is read once at process start; switching needs a game restart. */
static int read_mode() {
    if (!g_modePath[0]) return 0;
    FILE* f = fopen(g_modePath, "r");
    if (!f) return 0;
    char buf[32] = {0};
    size_t n = fread(buf, 1, sizeof(buf) - 1, f);
    fclose(f);
    if (n == 0) return 0;
    return strncmp(buf, "limit", 5) == 0 ? 1 : 0;
}

static bool read_native120() {
    if (!g_native120Path[0]) return false;
    FILE* f = fopen(g_native120Path, "r");
    if (!f) return false;
    char buf[8] = {0};
    size_t n = fread(buf, 1, sizeof(buf) - 1, f);
    fclose(f);
    return n > 0 && buf[0] == '1';
}

static int read_target_fps() {
    if (!g_targetFpsPath[0]) return 120;
    FILE* f = fopen(g_targetFpsPath, "r");
    if (!f) return 120;
    char buf[16] = {0};
    size_t n = fread(buf, 1, sizeof(buf) - 1, f);
    fclose(f);
    if (n == 0) return 120;
    int fps = atoi(buf);
    return fps >= 30 && fps <= 360 ? fps : 120;
}

static void* find_cvar_impl(const char16_t* name, bool createIfMissing) {
    if (!g_base) return nullptr;
    void** slot = (void**)(g_base + OFF_CONSOLEMGR_SINGLETON);
    void* mgr = *slot;
    if (!mgr) return nullptr;
    void** vt = *(void***)mgr;
    if (!vt) return nullptr;
    typedef void* (*FindFn)(void*, const char16_t*, bool);
    FindFn fn = (FindFn)vt[0xb0 / 8];
    if (!fn) return nullptr;
    return fn(mgr, name, createIfMissing);
}

/** 查找（不存在时不创建）：只有它返回非空，才说明引擎真的注册了这颗 CVar。 */
static void* find_cvar_existing(const char16_t* name) {
    return find_cvar_impl(name, false);
}

static void* find_cvar(const char16_t* name) {
    return find_cvar_impl(name, true);
}

static void set_cvar_str(void* cvar, const char16_t* value, bool isFloat) {
    if (!cvar || !g_base) return;
    uint64_t addr = g_base + (isFloat ? OFF_CVAR_SET_FLOAT : OFF_CVAR_SET_INT);
    typedef void (*SetStrFn)(void*, const char16_t*, uint32_t);
    ((SetStrFn)addr)(cvar, value, 0x07000000u);
}

// -------- Curated runtime subset: render distance / vegetation / reflection --------
struct CuratedCvar {
    const char16_t* name;
    const char16_t* value;
    bool isFloat;
};

static const CuratedCvar kCuratedCvars[] = {
    { u"r.ViewDistanceScale",      u"10.0",    true  },
    { u"foliage.MinimumScreenSize", u"0.00125", true  },
    { u"grass.CullDistanceScale",  u"3.0",     true  },
    { u"grass.MaxCreatePerFrame",  u"8",       false },
};

static int apply_curated_cvars() {
    int applied = 0;
    for (const CuratedCvar& entry : kCuratedCvars) {
        void* cvar = find_cvar(entry.name);
        if (!cvar) continue;
        set_cvar_str(cvar, entry.value, entry.isFloat);
        ++applied;
    }
    return applied;
}

// Extra parameters used only by the 极限 (limit) profile; 极致 keeps the base set above.
static const CuratedCvar kLimitExtras[] = {
    { u"foliage.LODDistanceScale",                 u"2.0",     true  },
    { u"r.Kuro.LODDistanceScale",                  u"2.0",     true  },
    { u"r.Shadow.TexelsPerPixel",                  u"2.54",    true  },
    { u"r.MaxAnisotropy",                          u"16",      false },
    { u"r.VT.MaxAnisotropy",                       u"16",      false },
    { u"r.Streaming.MipBias",                      u"-1.0",    true  },
    { u"r.MipMapLODBias",                          u"-1.0",    true  },
    { u"r.SSR.MaxRoughness",                       u"1.0",     true  },
    { u"r.SSR.HalfResSceneColor",                  u"0",       false },
    { u"r.Mobile.SSR",                             u"1",       false },
    { u"r.Mobile.WaterSSR",                        u"1",       false },
    { u"r.Water.SingleLayer.SSR",                  u"1",       false },
    { u"r.Water.SingleLayer.RTR",                  u"1",       false },
    { u"r.Roughness.Max",                          u"0.05",    true  },
};

static int apply_limit_extras() {
    int applied = 0;
    for (const CuratedCvar& entry : kLimitExtras) {
        void* cvar = find_cvar(entry.name);
        if (!cvar) continue;
        set_cvar_str(cvar, entry.value, entry.isFloat);
        ++applied;
    }
    return applied;
}

// -------- Embedded quality INI (200% quality + mirror SSR) --------
struct QualityCvar {
    char16_t name[96];
    char16_t value[64];
    bool isFloat;
};

static QualityCvar g_qualityCvars[512];
static int g_qualityCount = 0;

static void copy_ascii(char16_t* destination, size_t capacity, const char* source, size_t length) {
    if (capacity == 0) return;
    size_t count = length < capacity - 1 ? length : capacity - 1;
    for (size_t index = 0; index < count; ++index) {
        destination[index] = static_cast<unsigned char>(source[index]);
    }
    destination[count] = 0;
}

static bool quality_value_is_float(const char* value, size_t length) {
    for (size_t index = 0; index < length; ++index) {
        char ch = value[index];
        if (ch == '.' || ch == 'e' || ch == 'E') return true;
    }
    return false;
}

static void parse_quality_ini() {
    g_qualityCount = 0;
    const char* cursor = kQualityIni;
    while (*cursor && g_qualityCount < 512) {
        const char* end = cursor;
        while (*end && *end != '\n') ++end;
        const char* line = cursor;
        size_t length = static_cast<size_t>(end - cursor);
        cursor = *end ? end + 1 : end;

        while (length > 0 && (line[0] == ' ' || line[0] == '\t')) {
            ++line;
            --length;
        }
        while (length > 0
                && (line[length - 1] == '\r' || line[length - 1] == ' '
                    || line[length - 1] == '\t')) {
            --length;
        }
        if (length == 0 || line[0] == ';' || line[0] == '#' || line[0] == '[') continue;

        const char* equals = nullptr;
        for (size_t index = 0; index < length; ++index) {
            if (line[index] == '=') {
                equals = line + index;
                break;
            }
        }
        if (!equals) continue;
        size_t nameLength = static_cast<size_t>(equals - line);
        const char* value = equals + 1;
        size_t valueLength = length - nameLength - 1;
        while (nameLength > 0
                && (line[nameLength - 1] == ' ' || line[nameLength - 1] == '\t')) {
            --nameLength;
        }
        while (valueLength > 0 && (value[0] == ' ' || value[0] == '\t')) {
            ++value;
            --valueLength;
        }
        while (valueLength > 0
                && (value[valueLength - 1] == ' ' || value[valueLength - 1] == '\t'
                    || value[valueLength - 1] == '\r')) {
            --valueLength;
        }
        if (nameLength == 0 || valueLength == 0) continue;

        QualityCvar& entry = g_qualityCvars[g_qualityCount++];
        copy_ascii(entry.name, sizeof(entry.name) / sizeof(entry.name[0]), line, nameLength);
        copy_ascii(entry.value, sizeof(entry.value) / sizeof(entry.value[0]),
                value, valueLength);
        entry.isFloat = quality_value_is_float(value, valueLength);
    }
    LOGI("quality ini parsed: %d entries", g_qualityCount);
}

static int apply_quality_ini() {
    int applied = 0;
    for (int index = 0; index < g_qualityCount; ++index) {
        void* cvar = find_cvar(g_qualityCvars[index].name);
        if (!cvar) continue;
        set_cvar_str(cvar, g_qualityCvars[index].value, g_qualityCvars[index].isFloat);
        ++applied;
    }
    return applied;
}

// -------- User parameter overrides (params.txt) --------
// 每行 key=value；由 App 写入。用户值优先于内置 curated / limit 表，未出现的 key 走内置默认。
static const char* hook_dir();
static QualityCvar g_userCvars[64];
static int g_userCount = 0;

static const char* params_file_path() {
    static char path[512];
    if (path[0]) return path;
    const char* dir = hook_dir();
    if (!dir) return nullptr;
    snprintf(path, sizeof(path), "%s/params.txt", dir);
    return path;
}

static const char* active_file_path() {
    static char path[512];
    if (path[0]) return path;
    const char* dir = hook_dir();
    if (!dir) return nullptr;
    snprintf(path, sizeof(path), "%s/active.conf", dir);
    return path;
}

static bool active_confirmed() {
    const char* path = active_file_path();
    if (!path) return false;
    FILE* f = fopen(path, "r");
    if (!f) return false;
    char line[160];
    bool confirmed = false;
    while (fgets(line, sizeof(line), f)) {
        if (strncmp(line, "confirmed=1", 11) == 0) {
            confirmed = true;
            break;
        }
    }
    fclose(f);
    return confirmed;
}

static void load_user_params() {
    g_userCount = 0;
    if (!active_confirmed()) {
        LOGI("active.conf not confirmed -> params.txt ignored");
        return;
    }
    const char* path = params_file_path();
    if (!path) return;
    FILE* f = fopen(path, "r");
    if (!f) {
        LOGI("params.txt not found");
        return;
    }
    char buf[160];
    while (fgets(buf, sizeof(buf), f) && g_userCount < 64) {
        char* line = buf;
        size_t length = strlen(line);
        while (length > 0 && (line[length - 1] == '\n' || line[length - 1] == '\r')) {
            line[--length] = 0;
        }
        if (length == 0 || line[0] == ';' || line[0] == '#') continue;
        char* equals = strchr(line, '=');
        if (!equals) continue;
        *equals = 0;
        char* name = line;
        const char* value = equals + 1;
        while (*name == ' ' || *name == '\t') ++name;
        while (*value == ' ' || *value == '\t') ++value;
        size_t nameLength = strlen(name);
        while (nameLength > 0 && (name[nameLength - 1] == ' ' || name[nameLength - 1] == '\t')) {
            --nameLength;
        }
        size_t valueLength = strlen(value);
        if (nameLength == 0 || valueLength == 0) continue;
        // Ignore closed features even if an older params.txt has not been cleaned up yet.
        name[nameLength] = '\0';
        if (strcasecmp(name, "r.Kuro.SkeletalMesh.EnableKuroDistanceLOD") == 0 ||
            strcasecmp(name, "r.Kuro.SkeletalMesh.LODDistanceScale") == 0 ||
            strcasecmp(name, "r.Shadow.MaxResolution") == 0 ||
            strcasecmp(name, "r.Shadow.MaxCSMResolution") == 0 ||
            strcasecmp(name, "r.Shadow.DistanceScale") == 0 ||
            strcasecmp(name, "foliage.DensityScale") == 0 ||
            strcasecmp(name, "__far_render") == 0) continue;
        QualityCvar& entry = g_userCvars[g_userCount++];
        copy_ascii(entry.name, sizeof(entry.name) / sizeof(entry.name[0]), name, nameLength);
        copy_ascii(entry.value, sizeof(entry.value) / sizeof(entry.value[0]), value, valueLength);
        entry.isFloat = quality_value_is_float(value, valueLength);
    }
    fclose(f);
    LOGI("params.txt parsed: %d entries", g_userCount);
}

/** 该 CVar 是否被用户覆盖；返回覆盖值，否则 nullptr。 */
static const QualityCvar* find_user_value(const char16_t* name) {
    for (int index = 0; index < g_userCount; ++index) {
        const char16_t* candidate = g_userCvars[index].name;
        size_t i = 0;
        while (candidate[i] && name[i] && candidate[i] == name[i]) ++i;
        if (candidate[i] == 0 && name[i] == 0) return &g_userCvars[index];
    }
    return nullptr;
}

/** 应用一组内置表；返回成功写入的数量。 */
static int apply_table(const CuratedCvar* table, size_t count) {
    int applied = 0;
    for (size_t index = 0; index < count; ++index) {
        const CuratedCvar& entry = table[index];
        void* cvar = find_cvar(entry.name);
        if (!cvar) continue;
        set_cvar_str(cvar, entry.value, entry.isFloat);
        ++applied;
    }
    return applied;
}

/**
 * 无条件应用 params.txt 里的每一条（放在内置表之后，保证用户值最终生效）。
 * 之前这里跳过"内置表里已有的名字"，导致极致档下阴影/反射/植被 LOD 等
 * 用户设置永远不会被写入——这正是「只有分辨率和帧率生效」的原因。
 */
static int g_missingShown = 0;

static const char* ascii_cvar_name(const char16_t* name, char* buffer, size_t capacity) {
    size_t index = 0;
    for (; name[index] && index + 1 < capacity; ++index) {
        buffer[index] = name[index] < 128 ? (char)name[index] : '?';
    }
    buffer[index] = 0;
    return buffer;
}

static void apply_user_params(int* applied, int* missing) {
    *applied = 0;
    *missing = 0;
    for (int index = 0; index < g_userCount; ++index) {
        // 先做“存在性探测”：AFME / MFRC / KuroFI / r.Android.VulkanSetting 这类名字在
        // 当前游戏版本里根本没有注册，create=true 会创建一颗空 CVar，日志看起来 5/5 成功，
        // 实际没有任何效果。只对真实存在的 CVar 调用 Set，缺失的单独记日志。
        void* cvar = find_cvar_existing(g_userCvars[index].name);
        if (!cvar) {
            ++(*missing);
            if (g_missingShown < 8) {
                char name[96];
                state("user_cvar missing: %s",
                        ascii_cvar_name(g_userCvars[index].name, name, sizeof(name)));
                ++g_missingShown;
            }
            continue;
        }
        set_cvar_str(cvar, g_userCvars[index].value, g_userCvars[index].isFloat);
        ++(*applied);
    }
}

static bool make_text_accessible(void* address, size_t length);

// The game (or its packer) may briefly map libUE4.so at a temporary address before the real
// image is mapped. Picking the first "libUE4.so" line used to latch onto such a mapping and
// every inline hook then read zeros. Only accept a candidate whose base + Tick offset lands in
// an executable libUE4 segment and whose prologue is the expected `sub sp, sp, #0x130`.
struct Ue4Map {
    unsigned long long start;
    unsigned long long end;
    unsigned long long offset;
    char perms[8];
};

static bool find_ue4_base_once() {
    FILE* f = fopen("/proc/self/maps", "r");
    if (!f) return false;
    Ue4Map maps[64];
    int count = 0;
    char line[2048];
    while (count < 64 && fgets(line, sizeof(line), f)) {
        if (!strstr(line, "libUE4.so")) continue;
        unsigned long long start = 0;
        unsigned long long end = 0;
        unsigned long long offset = 0;
        char perms[8] = {0};
        if (sscanf(line, "%llx-%llx %7s %llx", &start, &end, perms, &offset) != 4) continue;
        maps[count].start = start;
        maps[count].end = end;
        maps[count].offset = offset;
        memcpy(maps[count].perms, perms, sizeof(maps[count].perms));
        ++count;
    }
    fclose(f);

    for (int index = 0; index < count; ++index) {
        if (maps[index].offset != 0) continue;
        unsigned long long base = maps[index].start;
        unsigned long long tick = base + OFF_ENGINELOOP_TICK;
        bool executable = false;
        for (int probe = 0; probe < count; ++probe) {
            if (maps[probe].perms[2] == 'x'
                    && tick >= maps[probe].start && tick < maps[probe].end) {
                executable = true;
                break;
            }
        }
        if (!executable) continue;
        if (!make_text_accessible((void*)tick, 4)) continue;
        unsigned char prologue[4] = {0, 0, 0, 0};
        memcpy(prologue, (void*)tick, 4);
        if (prologue[0] != 0xFF || prologue[1] != 0xC3
                || prologue[2] != 0x04 || prologue[3] != 0xD1) {
            continue;
        }
        g_base = base;
        return true;
    }
    return false;
}

// The payload starts from onPackageReady, which can run before the engine has mapped its
// image; retry for up to 60 s instead of failing the whole injection on the first scan.
static bool find_ue4_base() {
    for (int attempt = 0; attempt < 300; ++attempt) {
        if (find_ue4_base_once()) return true;
        if ((attempt % 50) == 0) {
            state("ue4_base: not ready, attempt=%d", attempt);
        }
        usleep(200000);
    }
    return false;
}

static bool resolve() {
    if (!g_base) return false;
    g_engineSym = (void*)(g_base + OFF_GENGINE);
    g_setPace   = (SetFramePaceFn)(g_base + OFF_SETPACE);
    g_getPace   = (GetFramePaceFn)(g_base + OFF_GETPACE);
    g_setMaxFPS = (SetMaxFPSFn)(g_base + OFF_SETMAXFPS);
    g_getMaxFPS = (GetMaxFPSFn)(g_base + OFF_GETMAXFPS);
    g_libandroid = dlopen("libandroid.so", RTLD_NOW);
    if (g_libandroid) {
        g_setFrameRate = (SetFrameRateFn)dlsym(g_libandroid, "ANativeWindow_setFrameRate");
        g_setBufGeom = (SetBufGeomFn)dlsym(g_libandroid, "ANativeWindow_setBuffersGeometry");
    }
    state("base=%llx setPace=%p setFrameRate=%p", g_base, (void*)g_setPace, (void*)g_setFrameRate);
    return g_setPace != nullptr;
}

// -------- Tick hook --------
extern "C" { extern void* g_tick_ret; extern void tick_cb(); }
void* g_tick_ret = nullptr;
static std::atomic<int> g_tick_calls{0};
static int g_qualityPass = 0;

extern "C" __attribute__((naked, used)) void tick_trampoline() {
    __asm__ volatile(
        "sub  sp, sp, #0x130\n"
        "str  d8, [sp, #0xc0]\n"
        "stp  x29, x30, [sp, #0xd0]\n"
        "stp  x28, x27, [sp, #0xe0]\n"
        "stp  x0,  x1,  [sp, #-0x10]!\n"
        "stp  x2,  x3,  [sp, #-0x10]!\n"
        "stp  x4,  x5,  [sp, #-0x10]!\n"
        "stp  x6,  x7,  [sp, #-0x10]!\n"
        "stp  x8,  x9,  [sp, #-0x10]!\n"
        "stp  x10, x11, [sp, #-0x10]!\n"
        "stp  x12, x13, [sp, #-0x10]!\n"
        "stp  x14, x15, [sp, #-0x10]!\n"
        "stp  x16, x17, [sp, #-0x10]!\n"
        "stp  x18, x19, [sp, #-0x10]!\n"
        "sub  sp, sp, #0x80\n"
        "stp  q0, q1, [sp, #0x00]\n"
        "stp  q2, q3, [sp, #0x20]\n"
        "stp  q4, q5, [sp, #0x40]\n"
        "stp  q6, q7, [sp, #0x60]\n"
        "bl   tick_cb\n"
        "ldp  q0, q1, [sp, #0x00]\n"
        "ldp  q2, q3, [sp, #0x20]\n"
        "ldp  q4, q5, [sp, #0x40]\n"
        "ldp  q6, q7, [sp, #0x60]\n"
        "add  sp, sp, #0x80\n"
        "ldp  x18, x19, [sp], #0x10\n"
        "ldp  x16, x17, [sp], #0x10\n"
        "ldp  x14, x15, [sp], #0x10\n"
        "ldp  x12, x13, [sp], #0x10\n"
        "ldp  x10, x11, [sp], #0x10\n"
        "ldp  x8,  x9,  [sp], #0x10\n"
        "ldp  x6,  x7,  [sp], #0x10\n"
        "ldp  x4,  x5,  [sp], #0x10\n"
        "ldp  x2,  x3,  [sp], #0x10\n"
        "ldp  x0,  x1,  [sp], #0x10\n"
        "adrp x16, :got:g_tick_ret\n"
        "ldr  x16, [x16, :got_lo12:g_tick_ret]\n"
        "ldr  x16, [x16]\n"
        "br   x16\n"
    );
}

// Android 16 may map libUE4 code pages execute-only. A plain read from such a page raises
// SEGV_ACCERR, so temporarily remap the page as readable/writable/executable before reading
// or patching it. If mprotect is denied we skip the hook instead of crashing the game.
static bool make_text_accessible(void* address, size_t length) {
    if (!address || length == 0) return false;
    const uintptr_t pageSize = static_cast<uintptr_t>(getpagesize());
    const uintptr_t first = reinterpret_cast<uintptr_t>(address);
    const uintptr_t last = first + length - 1;
    const uintptr_t start = first - first % pageSize;
    const uintptr_t end = last - last % pageSize + pageSize;
    if (mprotect(reinterpret_cast<void*>(start), end - start,
                 PROT_READ | PROT_WRITE | PROT_EXEC) != 0) {
        state("code_access: mprotect failed addr=%p len=%zu errno=%d",
                address, length, errno);
        return false;
    }
    return true;
}

// Force every FAndroidPlatformRHIFramePacer request from the caller at 0xCEEC468 to 120.
// The instruction at that site is expected to be `mov w0, w19` (0x2A1303E0); we replace it
// with `mov w0, #120` (0x52800F00). The function body itself is in the encrypted region.
static void apply_frame_pace_force_patch() {
    if (!g_base) return;
    const unsigned long long siteOffset = 0xCEEC468ULL;
    uint32_t* site = (uint32_t*)(g_base + siteOffset);
    if (!make_text_accessible(site, 4)) {
        state("pace_patch: code page is not accessible, skipped");
        return;
    }
    uint32_t original = *site;
    state("pace_patch: site=%p orig=%08x", (void*)site, original);
    if (original != 0x2A1303E0u) {
        state("pace_patch: unexpected instruction, skipped");
        return;
    }
    int fps = g_targetFps.load();
    uint32_t movz = 0x52800000u | ((uint32_t)(fps & 0xFFFF) << 5); // mov w0, #fps
    *site = movz;
    __builtin___clear_cache((char*)site, (char*)site + 4);
    state("pace_patch: applied mov w0,#%d", fps);
}

// 让游戏设置 UI 的“支持性检查”一律返回 true：只影响 UI 是否画出插帧/Vulkan 行，
// 不保证功能真的可用。函数为无参 bool 返回，序言直接改写成 `mov w0,#1; ret`。
static bool patch_return_true(const char* label, unsigned long long offset) {
    if (!g_base) return false;
    uint32_t* fn = (uint32_t*)(g_base + offset);
    if (!make_text_accessible(fn, 8)) {
        state("ui_spoof: %s not accessible", label);
        return false;
    }
    fn[0] = 0x52800020u; // mov w0, #1
    fn[1] = 0xD65F03C0u; // ret
    __builtin___clear_cache((char*)fn, (char*)fn + 8);
    state("ui_spoof: %s -> true @%p", label, fn);
    return true;
}

// UFunction exec thunk: void exec(UObject* Context, FFrame& Stack, bool& Result)。
// x2 指向返回值，写入 1 后直接返回，只欺骗蓝图/UI，不影响引擎内部实现。
static bool patch_exec_return_true(const char* label, unsigned long long offset) {
    if (!g_base) return false;
    uint32_t* fn = (uint32_t*)(g_base + offset);
    if (!make_text_accessible(fn, 12)) {
        state("ui_spoof: %s not accessible", label);
        return false;
    }
    fn[0] = 0x52800023u; // mov w3, #1
    fn[1] = 0x39000043u; // strb w3, [x2]
    fn[2] = 0xD65F03C0u; // ret
    __builtin___clear_cache((char*)fn, (char*)fn + 12);
    state("ui_spoof: %s -> true @%p", label, fn);
    return true;
}

static int install_ui_spoof() {
    // 实测：游戏设置 UI 走的是实现函数本身（不是蓝图 exec thunk），
    // 只补 exec 在界面上看不到行；这里恢复为 4 个支持性检查实现，
    // 只返回 true，不改变实际渲染路径。
    int count = 0;
    if (patch_return_true("IsSupportedAFME", OFF_UI_IS_AFME_SUPPORTED)) ++count;
    if (patch_return_true("IsAFMEValid", OFF_UI_IS_AFME_VALID)) ++count;
    if (patch_return_true("SupportVulkan", OFF_UI_SUPPORT_VULKAN)) ++count;
    if (patch_return_true("IsVulkanSatisfiedKURO", OFF_UI_VULKAN_SATISFIED)) ++count;
    return count;
}

#include "anti_fade.h"

static bool install_tick_hook() {
    if (!g_base) { state("tick: no base"); return false; }
    void* tick = (void*)(g_base + OFF_ENGINELOOP_TICK);
    if (!make_text_accessible(tick, 16)) {
        state("tick: code page is not accessible, skipped");
        return false;
    }
    const unsigned char want[4] = { 0xFF, 0xC3, 0x04, 0xD1 };
    unsigned char got[4] = { 0, 0, 0, 0 };
    memcpy(got, tick, 4);
    if (memcmp(got, want, 4) != 0) {
        state("hook: tick prologue mismatch %02x %02x %02x %02x",
              got[0], got[1], got[2], got[3]);
        return false;
    }
    g_tick_ret = (char*)tick + 16;
    uint32_t* q = (uint32_t*)tick;
    q[0] = 0x58000050; q[1] = 0xD61F0200;
    *(void**)(q + 2) = (void*)tick_trampoline;
    __builtin___clear_cache((char*)tick, (char*)tick + 16);
    state("hook: Tick installed @%p", tick);
    return true;
}

// -------- DeviceScore hook --------
extern "C" __attribute__((naked, used)) void score_hook() {
    __asm__ volatile("mov w0, #3000\n" "ret\n");
}

static bool install_score_hook() {
    if (!g_base) return false;
    void* fn = (void*)(g_base + OFF_DEVICE_SCORE_GETTER);
    if (!make_text_accessible(fn, 16)) {
        state("score hook: code page is not accessible, skipped");
        return false;
    }
    const unsigned char want[4] = { 0xFD, 0x7B, 0xBF, 0xA9 };
    if (memcmp(fn, want, 4) != 0) { state("score hook: prologue mismatch"); return false; }
    uint32_t* q = (uint32_t*)fn;
    q[0] = 0x58000050; q[1] = 0xD61F0200;
    *(void**)(q + 2) = (void*)score_hook;
    __builtin___clear_cache((char*)fn, (char*)fn + 16);
    state("score hook installed @%p -> 3000", fn);
    return true;
}

// -------- ConsoleInput hook --------
extern "C" { extern void* g_console_ret; extern void console_cb(unsigned long long*); }
void* g_console_ret = nullptr;
static char16_t g_cmdBuf[512];

static char16_t* rewrite_cmd(const char16_t* cmd) {
    if (!cmd) return nullptr;
    static const struct { const char16_t* prefix; const char16_t* repl; } rules[] = {
        { u"r.ViewDistanceScale ",                      u"r.ViewDistanceScale 10.0" },
        { u"r.ScreenPercentage ",                       u"r.ScreenPercentage 150" },
        { u"r.SecondaryScreenPercentage.GameViewport ", u"r.SecondaryScreenPercentage.GameViewport 100" },
        { u"wp.Runtime.MaxLoadingStreamingCells ",      u"wp.Runtime.MaxLoadingStreamingCells 80" },
        { u"wp.Runtime.BlockOnSlowStreaming ",          u"wp.Runtime.BlockOnSlowStreaming 0" },
        { u"r.Streaming.PoolSize ",                     u"r.Streaming.PoolSize 6144" },
    };
    for (const auto& r : rules) {
        size_t n = 0;
        while (r.prefix[n] && cmd[n] == r.prefix[n]) ++n;
        if (r.prefix[n] == 0) {
            size_t i = 0;
            while (r.repl[i] && i < 511) { g_cmdBuf[i] = r.repl[i]; ++i; }
            g_cmdBuf[i] = 0;
            return g_cmdBuf;
        }
    }
    return nullptr;
}

extern "C" __attribute__((naked, used)) void console_trampoline() {
    __asm__ volatile(
        "stp  x0, x1, [sp, #-0x10]!\n"
        "stp  x2, x3, [sp, #-0x10]!\n"
        "stp  x29, x30, [sp, #-0x10]!\n"
        "mov  x0, sp\n"
        "bl   console_cb\n"
        "ldp  x29, x30, [sp], #0x10\n"
        "ldp  x2, x3, [sp], #0x10\n"
        "ldp  x0, x1, [sp], #0x10\n"
        "sub  sp, sp, #0xb0\n"
        "stp  x29, x30, [sp, #0x50]\n"
        "stp  x28, x27, [sp, #0x60]\n"
        "stp  x26, x25, [sp, #0x70]\n"
        "adrp x16, :got:g_console_ret\n"
        "ldr  x16, [x16, :got_lo12:g_console_ret]\n"
        "ldr  x16, [x16]\n"
        "br   x16\n"
    );
}

static std::atomic<int> g_console_hits{0};

extern "C" void console_cb(unsigned long long* regs) {
    if (!g_enabled.load()) return;
    char16_t* cmd = (char16_t*)regs[5];
    char16_t* n = rewrite_cmd(cmd);
    if (n) {
        regs[5] = (unsigned long long)n;
        int c = g_console_hits.fetch_add(1);
        if (c < 20) state("console rewrite #%d", c);
    }
}

static bool install_console_hook() {
    if (!g_base) return false;
    void* fn = (void*)(g_base + OFF_CONSOLE_INPUT);
    if (!make_text_accessible(fn, 16)) {
        state("console hook: code page is not accessible, skipped");
        return false;
    }
    const unsigned char want[4] = { 0xFF, 0xC3, 0x02, 0xD1 };
    if (memcmp(fn, want, 4) != 0) { state("console hook: prologue mismatch"); return false; }
    g_console_ret = (char*)fn + 16;
    uint32_t* q = (uint32_t*)fn;
    q[0] = 0x58000050; q[1] = 0xD61F0200;
    *(void**)(q + 2) = (void*)console_trampoline;
    __builtin___clear_cache((char*)fn, (char*)fn + 16);
    state("console hook installed @%p", fn);
    return true;
}

/** Directory that holds the app-written control files (enabled/state/mode/...). */
static const char* hook_dir() {
    static char dir[512];
    if (dir[0]) return dir;
    if (!g_flagPath[0]) return nullptr;
    snprintf(dir, sizeof(dir), "%s", g_flagPath);
    char* slash = strrchr(dir, '/');
    if (!slash) return nullptr;
    *slash = 0;
    return dir;
}

// -------- tick callback --------
// One-shot: when raytracing_ui.txt contains enable_rt=1, flip the engine ray tracing
// CVars after startup so the C# settings layer can read a "supported+enabled" state.
static void apply_raytracing_cvars() {
    // The engine resets these CVars while its RT path is considered unsupported, so keep
    // re-applying them for a while (the C# settings layer reads them during/after init).
    static int ticks = 0;
    if (!wuwa_rt_ui_spoof::rt_game_enable_requested()) return;
    if (++ticks > 90) return;
    void* enable = find_cvar(u"r.RayTracing.Enable");
    void* onDemand = find_cvar(u"r.RayTracing.EnableOnDemand");
    if (!enable || !onDemand) return;
    set_cvar_str(enable, u"1", false);
    set_cvar_str(onDemand, u"1", false);
    if (ticks == 1 || (ticks % 30) == 0) {
        state("rt_cvars tick=%d: r.RayTracing.Enable=1 EnableOnDemand=1", ticks);
    }
}

extern "C" void tick_cb() {
    int n = g_tick_calls.fetch_add(1);
    if ((n & 7) != 0) return;

    anti_fade::update();
    bool enabled = read_enabled_flag();
    if (enabled != g_enabled.load()) {
        g_enabled.store(enabled);
        state("enabled=%d", enabled ? 1 : 0);
    }
    const bool fpsOverride = g_native120.load();
    // The frame-rate override must work even when the quality hook switch is off: they are
    // independent user-facing features. Only the quality CVar writes depend on `enabled`.
    if (!enabled && !fpsOverride) return;

    // The full Engine.ini-style set must NOT be written at runtime: several of those CVars
    // change the render pipeline (SSR / planar reflection) and crash UE4 when applied while
    // the main scene is initializing. Keep only the v29-verified writes below.
    // apply_quality_ini() remains available for a future startup-config integration.
    if (fpsOverride) {
        int target = g_targetFps.load();
        char fpsText[16];
        snprintf(fpsText, sizeof(fpsText), "%d", target);
        char16_t fpsWide[16];
        copy_ascii(fpsWide, sizeof(fpsWide) / sizeof(fpsWide[0]),
                fpsText, strlen(fpsText));
        void* maxFps = find_cvar(u"t.MaxFPS");
        if (maxFps) set_cvar_str(maxFps, fpsWide, true);
        if (g_setPace) { try { g_setPace(target); } catch (...) {} }
        if (g_base) {
            void* window = *(void**)(g_base + OFF_ANDROID_NATIVE_WINDOW);
            if (window && g_setFrameRate) {
                int rc = g_setFrameRate(window, (float)target, 1);
                if (n == 0) state("tick_cb: fps_target=%d maxFPS=%p pace=%d rc=%d",
                        target, maxFps, g_getPace ? g_getPace() : -1, rc);
            }
        }
    } else if (n == 0) {
        state("tick_cb: fps_override=off");
    }

    if (!enabled) {
        if (n == 0) state("tick_cb: quality=off fps_override=%d", fpsOverride ? 1 : 0);
        return;
    }

    int curated = apply_table(kCuratedCvars, sizeof(kCuratedCvars) / sizeof(kCuratedCvars[0]));
    int extras = 0;
    if (g_mode.load() != 0) {
        extras = apply_table(kLimitExtras, sizeof(kLimitExtras) / sizeof(kLimitExtras[0]));
    }
    int userApplied = 0;
    int userMissing = 0;
    apply_user_params(&userApplied, &userMissing);
    if (n == 0) state("tick_cb: mode=%s curated=%d extras=%d user=%d/%d missing=%d",
            g_mode.load() == 0 ? "extreme" : "limit",
            curated, extras, userApplied, g_userCount, userMissing);
}

// -------- worker --------
static std::atomic<bool> g_started{false};

static void watchdog() {
    state("watchdog start, target=%d", g_target.load());
    int tick = 0;
    while (!g_stop.load()) {
        if ((tick % 20) == 0) state("heartbeat=%d enabled=%d", tick, g_enabled.load() ? 1 : 0);
        ++tick;
        std::this_thread::sleep_for(std::chrono::milliseconds(500));
    }
    state("watchdog stopped");
}

extern "C" JNIEXPORT jint JNI_OnLoad(JavaVM*, void*) {
    LOGI("JNI_OnLoad");
    return JNI_VERSION_1_6;
}

extern "C" JNIEXPORT void JNICALL
Java_com_wuwa_config_manager_hook_MainHook_setConfigPaths(
        JNIEnv* env, jclass, jstring statePath, jstring flagPath, jstring modePath,
        jstring native120Path, jstring targetFpsPath) {
    if (statePath) {
        const char* p = env->GetStringUTFChars(statePath, nullptr);
        if (p) {
            snprintf(g_statePath, sizeof(g_statePath), "%s", p);
            env->ReleaseStringUTFChars(statePath, p);
        }
    }
    if (flagPath) {
        const char* p = env->GetStringUTFChars(flagPath, nullptr);
        if (p) {
            snprintf(g_flagPath, sizeof(g_flagPath), "%s", p);
            env->ReleaseStringUTFChars(flagPath, p);
        }
    }
    if (modePath) {
        const char* p = env->GetStringUTFChars(modePath, nullptr);
        if (p) {
            snprintf(g_modePath, sizeof(g_modePath), "%s", p);
            env->ReleaseStringUTFChars(modePath, p);
        }
    }
    if (native120Path) {
        const char* p = env->GetStringUTFChars(native120Path, nullptr);
        if (p) {
            snprintf(g_native120Path, sizeof(g_native120Path), "%s", p);
            env->ReleaseStringUTFChars(native120Path, p);
        }
    }
    if (targetFpsPath) {
        const char* p = env->GetStringUTFChars(targetFpsPath, nullptr);
        if (p) {
            snprintf(g_targetFpsPath, sizeof(g_targetFpsPath), "%s", p);
            env->ReleaseStringUTFChars(targetFpsPath, p);
        }
    }

    anti_fade::preparePaths(g_statePath);
    if (g_started.exchange(true)) return;
    std::thread([] {
        state("worker start pid=%d", (int)getpid());
        for (int i = 0; i < 900 && !g_base && !g_stop.load(); ++i) {
            if (find_ue4_base()) break;
            std::this_thread::sleep_for(std::chrono::milliseconds(100));
        }
        if (!g_base) { state("FAIL: libUE4 base not found"); return; }
        state("libUE4 base = %llx", g_base);
        if (!resolve()) { state("FAIL: resolve"); return; }
        parse_quality_ini();
        load_user_params();
        g_native120.store(read_native120());
        g_targetFps.store(read_target_fps());
        state("native120=%d target_fps=%d",
                g_native120.load() ? 1 : 0, g_targetFps.load());
        if (g_native120.load()) apply_frame_pace_force_patch();
        g_mode.store(read_mode());
        state("mode=%s", g_mode.load() == 0 ? "extreme" : "limit");
        int installed = 0;
        if (install_tick_hook()) ++installed;
        if (install_score_hook()) ++installed;
        // Experimental: show the hidden 【光线追踪】 settings row by making the C# settings
        // layer see a whitelisted GPU name. Disabled unless <hook dir>/raytracing_ui.txt
        // exists with two non-empty lines (vendor, device).
    // Experimental RT UI spoof is disabled: on some devices the game C# layer
    // throws while applying the spoofed desktop GPU during loading.
    state("rt_ui_spoof: disabled (stability)");
        // 默认关闭；只有 App 在“强制启用插帧/强制启用Vulkan”至少一个开启并确认后，
        // 才会写 ui_spoof 文件让这里打开。ui_spoof_off 优先，用于手动强制关闭。
        bool uiSpoofDisabled = false;
        bool uiSpoofRequested = false;
        {
            std::string flag(g_statePath);
            size_t slash = flag.rfind('/');
            if (slash != std::string::npos) {
                std::string dir = flag.substr(0, slash + 1);
                uiSpoofDisabled = access((dir + "ui_spoof_off").c_str(), F_OK) == 0;
                uiSpoofRequested = access((dir + "ui_spoof").c_str(), F_OK) == 0;
            }
        }
        if (!uiSpoofDisabled && uiSpoofRequested) {
            int uiSpoof = install_ui_spoof();
            state("ui_spoof: amfe/vulkan rows = %d/3", uiSpoof);
        } else {
            state("ui_spoof: disabled (%s)",
                    uiSpoofDisabled ? "ui_spoof_off" : "no ui_spoof flag");
        }
        state("test_mode=120fps+score hooks_installed=%d/2", installed);
        if (installed == 2) state("hooks_ready=1");
        g_enabled.store(read_enabled_flag());
        watchdog();
    }).detach();
}

extern "C" JNIEXPORT void JNICALL
Java_com_wuwa_config_manager_hook_MainHook_shutdown(JNIEnv*, jclass) {
    g_stop.store(true);
}
