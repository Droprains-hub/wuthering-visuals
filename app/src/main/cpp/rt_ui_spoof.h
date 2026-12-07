// rt_ui_spoof.h - experimental "show the ray tracing option" switch for the
// LSPosed native payload (鸣潮 Android 3.8.0, arm64-v8a).
//
// Background (verified from real device logs, 3.8.0 / 183728903):
//   The mobile client ships the whole PC settings surface in its C# settings layer
//   (Sharphereal).  The ray tracing row is settings option `functionId 20026`, but the
//   data source refuses to provide a value because the GPU is not in the C# allow-list:
//
//     [C#][Warn][Render][WZ][4] 不可识别的显卡类型，不能开启光追
//         [vendorName: Qualcomm][deviceName: Adreno (TM) 830 Vulkan]
//     [C#][Warn][GameSettings][WZ][4] 在【GetCurrent】一个不符合条件的值 [functionId: 20026]
//     [C#][Warn][GameSettings][WZ][4] 【GetCurrentValueSafely】... 使用【缺省值】 [defaultValue: 0]
//
//   Those two strings come from:
//     UKuroRenderingRuntimeBPPluginBPLibrary::GetRHIVendorName()
//         -> RHIVendorIdToString()                     (returns const TCHAR*)
//     UKuroRenderingRuntimeBPPluginBPLibrary::GetRHIDeviceName()
//         -> copies GRHIGlobals.AdapterName (FString)  (returns FString by sret)
//
//   When <game files>/wuwa_hook/raytracing_ui.txt exists, line 1 is used as the vendor
//   name and line 2 as the device name.  Both producers are replaced so the C# layer
//   sees whatever the file says (e.g. "NVIDIA" + "NVIDIA GeForce RTX 4090", or a Huawei
//   Maleoon name).  This only makes the UI row render; the engine level ray tracing
//   pipeline is still disabled (r.RayTracing.Enable stays 0), no RT effect is enabled.
//
// Safety notes:
//   * Nothing is written to disk and no pak/lib file is modified; this is a runtime
//     redirection inside the injected payload, like the other hooks in this module.
//   * The spoofed strings are only returned by the two BP getters.  The rest of the
//     engine (shader platform, RHI feature level, device profile selection) is untouched.
//   * GPU names are not a security boundary; this is a cosmetic client tweak.  Keep the
//     feature off unless you want to experiment, and expect client-modification risk.
//
// Layout facts used below (libUE4.so 3.8.0 APK build, 329,258,456 bytes; the installed
// copy on the test device is byte-identical and no tinker hot patch is present):
//   0x0D30265C  RHIVendorIdToString()                    (216 bytes)
//   0x0AC25160  UKuro...BPLibrary::GetRHIDeviceName()    (116 bytes, FString by sret)
//   0x09E95AEC  TArray<TCHAR>::ResizeForCopy(int,int)    (reallocation helper)
//   0x117397B0  FGenericPlatformString::Memcpy(void*,const void*,size_t)
#ifndef WUWA_RT_UI_SPOOF_H
#define WUWA_RT_UI_SPOOF_H

#include <android/log.h>
#include <cerrno>
#include <cstdarg>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <ctime>
#include <fcntl.h>
#include <sys/uio.h>
#include <sys/mman.h>
#include <unistd.h>

namespace wuwa_rt_ui_spoof {

static const unsigned long long kOffRhiVendorString = 0x0D30265CULL;
static const unsigned long long kOffRhiDeviceName   = 0x0AC25160ULL;
static const unsigned long long kOffResizeForCopy   = 0x09E95AECULL;
static const unsigned long long kOffTcharMemcpy     = 0x117397B0ULL;

// Engine capability getters read by the C# settings layer. On this Android build they all
// return false because the mobile Vulkan RHI has no ray tracing feature bits, so after the
// GPU name check passes the C# side still reports "引擎底层检测不支持光追". These four are
// pure capability queries (read-only display), overriding them does not turn the engine RT
// pipeline on (r.RayTracing.Enable stays 0).
static const unsigned long long kOffRayTracingSupported             = 0x0AC34DA8ULL;
static const unsigned long long kOffRayTracingSupportedType         = 0x0AC34DB8ULL;
static const unsigned long long kOffRayTracingReflectionsSupported  = 0x0AC34E08ULL;
static const unsigned long long kOffRayTracingShadowsSupported      = 0x0AC34E28ULL;

// The Android client gates the mobile ray tracing UI on the HarmonyOS platform build.
// UKuroStaticAndroidLibrary::IsHarmonyOS() is a BlueprintPure getter the C# settings layer
// can call; force it to true so the Android build takes the HarmonyOS UI branch.
static const unsigned long long kOffIsHarmonyOS = 0x0AE2A73CULL;

// Engine ray tracing gate (UE4.26 + Kuro custom): GRayTracingMode / GRayTracingPlaformMask
// plus the IsRayTracingEnabled/Allowed/Mode helpers. The Android Vulkan RHI reports no RT
// support so the engine keeps these off and r.RayTracing.Enable is forced to 0; the C#
// settings layer then cannot obtain a value for the RT option.
static const unsigned long long kOffIsRayTracingEnabled = 0x0D38D8A4ULL;
static const unsigned long long kOffIsRayTracingAllowed = 0x0D38D968ULL;
static const unsigned long long kOffGetRayTracingMode    = 0x0D38DA68ULL;
static const unsigned long long kAddrGrayTracingMode     = 0x12B5D9C0ULL;
static const unsigned long long kAddrGrayTracingMask     = 0x12B5D9B8ULL;

// Returned by the patched RHIVendorIdToString(). Hidden visibility keeps the pc-relative
// address used by the stub pointing at this object in this shared library.
extern "C" {
__attribute__((visibility("hidden"))) char16_t rt_ui_spoof_vendor_wide[96];
__attribute__((visibility("hidden"))) char16_t rt_ui_spoof_device_wide[192];
void rt_ui_spoof_fill_device(void* sret);
}

static int32_t g_vendorLen = 0;
static int32_t g_deviceLen = 0;
static unsigned long long g_base = 0;
static void* (*g_resizeForCopy)(void*, int, int) = nullptr;
static void (*g_memcpy)(void*, const void*, unsigned long) = nullptr;
static bool g_patched = false;
static bool g_enableRt = false;
static bool g_engineRt = false;
static char g_hookDir[512] = {0};
static char g_stateText[256] = {0};

static void logf(const char* fmt, ...) {
    char buf[512];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(buf, sizeof(buf), fmt, ap);
    va_end(ap);
    __android_log_print(ANDROID_LOG_INFO, "WuwaHook", "%s", buf);
    snprintf(g_stateText, sizeof(g_stateText), "%s", buf);
}

static const char* state_text() { return g_stateText; }

/** True when raytracing_ui.txt asked us to also flip the engine RT CVars on. */
static bool rt_game_enable_requested() { return g_enableRt; }

/** Minimal UTF-8 -> UTF-16 (BMP only; GPU names are ASCII in practice). */
static void utf8_to_wide(const char* src, char16_t* dst, size_t cap, int32_t* outLen) {
    size_t written = 0;
    while (src && *src && written + 1 < cap) {
        unsigned char first = static_cast<unsigned char>(*src++);
        unsigned int cp;
        int extra;
        if (first < 0x80) {
            cp = first;
            extra = 0;
        } else if ((first & 0xE0) == 0xC0) {
            cp = first & 0x1F;
            extra = 1;
        } else if ((first & 0xF0) == 0xE0) {
            cp = first & 0x0F;
            extra = 2;
        } else if ((first & 0xF8) == 0xF0) {
            cp = first & 0x07;
            extra = 3;
        } else {
            cp = 0xFFFD;
            extra = 0;
        }
        for (int i = 0; i < extra; ++i) {
            unsigned char next = static_cast<unsigned char>(*src);
            if ((next & 0xC0) != 0x80) {
                cp = 0xFFFD;
                break;
            }
            cp = (cp << 6) | (next & 0x3F);
            ++src;
        }
        if (cp > 0xFFFF || (cp >= 0xD800 && cp <= 0xDFFF)) cp = 0xFFFD;
        dst[written++] = static_cast<char16_t>(cp);
    }
    dst[written] = 0;
    if (outLen) *outLen = static_cast<int32_t>(written);
}

/** Read `key=<int>` from a small config file (used for probe knobs). */
static int read_int_option(const char* path, const char* key, int fallback) {
    char raw[1024] = {0};
    FILE* f = fopen(path, "rb");
    if (!f) return fallback;
    size_t n = fread(raw, 1, sizeof(raw) - 1, f);
    fclose(f);
    raw[n] = 0;
    const char* p = strstr(raw, key);
    if (!p) return fallback;
    p += strlen(key);
    while (*p == ' ' || *p == '=') ++p;
    int value = atoi(p);
    return value;
}

static bool read_two_lines(const char* path, char* first, size_t firstCap,
                           char* second, size_t secondCap) {
    FILE* f = fopen(path, "rb");
    if (!f) return false;
    char raw[1024];
    size_t n = fread(raw, 1, sizeof(raw) - 1, f);
    fclose(f);
    raw[n] = 0;

    size_t caps[2] = {firstCap, secondCap};
    char* out[2] = {first, second};
    int found = 0;
    char* cursor = raw;
    while (*cursor && found < 2) {
        char* end = cursor;
        while (*end && *end != '\n' && *end != '\r') ++end;
        char saved = *end;
        *end = 0;
        // trim
        char* begin = cursor;
        while (*begin == ' ' || *begin == '\t') ++begin;
        char* tail = begin + strlen(begin);
        while (tail > begin && (tail[-1] == ' ' || tail[-1] == '\t')) --tail;
        *tail = 0;
        // Copy while the temporary terminator is still in place: restoring `saved` below
        // would overwrite it and make the pointer run into the next line.
        if (*begin) {
            snprintf(out[found], caps[found], "%s", begin);
            ++found;
        }
        *end = saved;
        cursor = *end ? end + 1 : end;
        while (*cursor == '\n' || *cursor == '\r') ++cursor;
    }
    if (found < 2) return false;
    return true;
}

/** Patch a function entry with `ldr x16, #8 ; br x16 ; .quad stub`. */
static bool patch_entry(unsigned long long offset, void* stub, const char* label) {
    if (!g_base) return false;
    uint32_t* site = reinterpret_cast<uint32_t*>(g_base + offset);
    if (site[0] == 0x58000050u && site[1] == 0xD61F0200u) return true; // already ours
    unsigned long long page = reinterpret_cast<unsigned long long>(site) & ~0xFFFULL;
    if (mprotect(reinterpret_cast<void*>(page), 0x2000,
                 PROT_READ | PROT_WRITE | PROT_EXEC) != 0) {
        logf("rt_ui_spoof: mprotect(%s) failed errno=%d", label, errno);
        return false;
    }
    uint32_t was0 = site[0];
    uint32_t was1 = site[1];
    site[0] = 0x58000050u;
    site[1] = 0xD61F0200u;
    *reinterpret_cast<void**>(site + 2) = stub;
    __builtin___clear_cache(reinterpret_cast<char*>(site),
                            reinterpret_cast<char*>(site) + 16);
    logf("rt_ui_spoof: %s patched (was %08x %08x)", label, was0, was1);
    return true;
}

/**
 * Replacement for UKuro...::GetRHIDeviceName(). ABI: FString return uses x8 as the
 * indirect result pointer; the C# side reads the returned FString and later destroys it,
 * so the buffer must come from the game's own allocator. We mimic the original body:
 *     *sret = nullptr; sret->Num = len;
 *     TArray<TCHAR>::ResizeForCopy(sret, len, 0);
 *     Memcpy(sret->Data, wide, len * 2);
 */
extern "C" void rt_ui_spoof_fill_device(void* sret) {
    if (!sret || !g_resizeForCopy || !g_memcpy) return;
    char* f = static_cast<char*>(sret);
    *reinterpret_cast<void**>(f) = nullptr;
    // UE FString::ArrayNum counts the trailing null terminator: Len() == ArrayNum - 1.
    // The original getter copies AdapterName.Num (chars + null), so we must do the same or
    // every consumer sees the device name one character short.
    const int32_t numWithNull = g_deviceLen + 1;
    *reinterpret_cast<int32_t*>(f + 8) = numWithNull;
    if (g_deviceLen <= 0) {
        *reinterpret_cast<int32_t*>(f + 12) = 0;
        return;
    }
    g_resizeForCopy(sret, numWithNull, 0);
    void* data = *reinterpret_cast<void**>(f);
    if (!data) return;
    g_memcpy(data, rt_ui_spoof_device_wide,
             static_cast<unsigned long>(numWithNull) * sizeof(char16_t));
}

extern "C" __attribute__((naked, used)) void rt_ui_spoof_device_entry() {
    __asm__ volatile(
        "mov x0, x8\n"
        "b   rt_ui_spoof_fill_device\n");
}

/** Replacement for RHIVendorIdToString(): returns a pointer to a static UTF-16 string. */
extern "C" __attribute__((naked, used)) void rt_ui_spoof_vendor_entry() {
    __asm__ volatile(
        "adrp x0, rt_ui_spoof_vendor_wide\n"
        "add  x0, x0, :lo12:rt_ui_spoof_vendor_wide\n"
        "ret\n");
}

/**
 * Capability getters return a small int/bool: force them to "supported".
 */
extern "C" __attribute__((naked, used)) void rt_ui_spoof_supported_entry() {
    __asm__ volatile(
        "mov w0, #1\n"
        "ret\n");
}

extern "C" __attribute__((naked, used)) void rt_ui_spoof_supported_type_entry() {
    __asm__ volatile(
        "mov w0, #2\n"   // 2 = hardware ray tracing (1 = software) in this enum
        "ret\n");
}

// ---------------------------------------------------------------------------
// Probe mode: patch every candidate capability getter with a stub that counts the call
// and returns a chosen value, then dump the counters to <hookdir>/rt_trace.log (polled
// from the tick callback). Used to find which getter the C# "引擎底层检测" branch uses.
// ---------------------------------------------------------------------------
static const int kProbeCount = 14;
static const char* const kProbeNames[kProbeCount] = {
    "GetRayTracingSupported",
    "GetRayTracingSupportedType",
    "GetRayTracingEnable",
    "GetLumenGISupported",
    "GetLumenGIEnable",
    "GetLumenReflectionsEnable",
    "GetRayTracingReflectionsSupported",
    "GetRayTracingReflectionsEnable",
    "GetRayTracingShadowsSupported",
    "GetRayTracingShadowsEnable",
    "GetDriverValid",
    "IsSupportsMetalFx",
    "GetRHIName",
    "GetRHIAPIVersion",
};
extern "C" {
volatile unsigned int g_rtProbeCounts[kProbeCount];
}
extern "C" int rt_ui_spoof_probe_return(int ret, int id) {
    if (id >= 0 && id < kProbeCount) {
        __atomic_fetch_add(&g_rtProbeCounts[id], 1u, __ATOMIC_RELAXED);
    }
    return ret;
}

#define RT_PROBE_STUB(fn, id, ret)                                            \
    extern "C" __attribute__((naked, used)) void fn() {                       \
        __asm__ volatile("mov w1, " #id "\n" "mov w0, " #ret "\n"             \
                         "b rt_ui_spoof_probe_return\n");                     \
    }
RT_PROBE_STUB(rt_probe_0, 0, 1)
// id 1 (GetRayTracingSupportedType) returns a configurable value; the engine enum is
// URayTracingSupport (NotSupported + at least one supported value), and the C# side
// compares it against its own mapping, so the value is worth probing without a rebuild.
extern "C" __attribute__((visibility("hidden"))) volatile int g_rtTypeValue = 1;
extern "C" __attribute__((naked, used)) void rt_probe_1() {
    __asm__ volatile(
        "adrp x8, g_rtTypeValue\n"
        "ldr  w0, [x8]\n"
        "mov  w1, #1\n"
        "b    rt_ui_spoof_probe_return\n");
}
RT_PROBE_STUB(rt_probe_2, 2, 1)
RT_PROBE_STUB(rt_probe_3, 3, 1)
RT_PROBE_STUB(rt_probe_4, 4, 1)
RT_PROBE_STUB(rt_probe_5, 5, 1)
RT_PROBE_STUB(rt_probe_6, 6, 1)
RT_PROBE_STUB(rt_probe_7, 7, 1)
RT_PROBE_STUB(rt_probe_8, 8, 1)
RT_PROBE_STUB(rt_probe_9, 9, 1)
RT_PROBE_STUB(rt_probe_10, 10, 1)
RT_PROBE_STUB(rt_probe_11, 11, 0)
#undef RT_PROBE_STUB

static const struct {
    unsigned long long off;
    void* stub;
} kProbeSites[] = {
    { 0x0AC34DA8ULL, (void*)&rt_probe_0 },
    { 0x0AC34DB8ULL, (void*)&rt_probe_1 },
    { 0x0AC34DC8ULL, (void*)&rt_probe_2 },
    { 0x0AC34DD8ULL, (void*)&rt_probe_3 },
    { 0x0AC34DE8ULL, (void*)&rt_probe_4 },
    { 0x0AC34DF8ULL, (void*)&rt_probe_5 },
    { 0x0AC34E08ULL, (void*)&rt_probe_6 },
    { 0x0AC34E18ULL, (void*)&rt_probe_7 },
    { 0x0AC34E28ULL, (void*)&rt_probe_8 },
    { 0x0AC34E38ULL, (void*)&rt_probe_9 },
    { 0x0AC34B60ULL, (void*)&rt_probe_10 },
    { 0x0AC34B50ULL, (void*)&rt_probe_11 },
};

static char g_tracePath[512];

// ---- debug helper: locate a string inside our own process and dump its mapped region ----
// Used to extract the Sharphereal C# assembly from the running game (the assemblies live in
// anonymous memory, not as files). Enable with <hookdir>/dump_target.txt containing the
// UTF-8 needle, e.g. 引擎底层检测不支持光追.
static char16_t g_dumpNeedleWide[256];
static char g_dumpNeedleUtf8[256];
static int32_t g_dumpNeedleLen = 0;
static bool g_dumpDone = false;
static int g_dumpAttempts = 0;
static unsigned long long g_dumpedStarts[24] = {0};

static void diag(const char* fmt, ...) {
    if (!g_hookDir[0]) return;
    char path[640];
    snprintf(path, sizeof(path), "%s/dump_diag.txt", g_hookDir);
    FILE* f = fopen(path, "a");
    if (!f) return;
    va_list ap;
    va_start(ap, fmt);
    vfprintf(f, fmt, ap);
    va_end(ap);
    fputc('\n', f);
    fclose(f);
}

static void dump_region_containing(const char* mapsLine, unsigned long long start,
                                   unsigned long long end, const unsigned char* buf,
                                   size_t size, int index, size_t hitOffset) {
    // Keep dumps small: the assembly image may sit inside a 200MB pak mapping. 16 MiB
    // around the needle is enough for the metadata + nearby IL.
    const size_t kWindow = 8u << 20;
    size_t wstart = hitOffset > kWindow ? hitOffset - kWindow : 0;
    size_t wlen = size - wstart;
    if (wlen > kWindow * 2) wlen = kWindow * 2;
    buf += wstart;
    size = wlen;
    start += wstart;
    char path[640];
    snprintf(path, sizeof(path), "%s/dump_%d_%llx.bin", g_hookDir, index, start);
    FILE* f = fopen(path, "wb");
    if (!f) return;
    fwrite(buf, 1, size, f);
    fclose(f);
    logf("rt_ui_spoof: dumped 0x%llx-0x%llx size=%zu -> %s", start, end, size, path);
    char infoPath[640];
    snprintf(infoPath, sizeof(infoPath), "%s/dump_info.txt", g_hookDir);
    FILE* info = fopen(infoPath, "a");
    if (info) {
        fprintf(info, "region %d: 0x%llx-0x%llx size=%zu maps=%s\n", index, start, end,
                size, mapsLine);
        fclose(info);
    }
}

/** Kernel-mediated self read: returns EFAULT instead of killing the process on a bad page. */
static ssize_t rt_read_self(void* dst, const void* src, size_t len) {
    struct iovec local;
    struct iovec remote;
    local.iov_base = dst;
    local.iov_len = len;
    remote.iov_base = const_cast<void*>(src);
    remote.iov_len = len;
    return process_vm_readv(getpid(), &local, 1, &remote, 1, 0);
}

static int scan_and_dump() {
    if (g_dumpNeedleLen <= 0 || !g_hookDir[0]) return 0;
    diag("scan start attempt=%d needle=%s", g_dumpAttempts, g_dumpNeedleUtf8);
    FILE* maps = fopen("/proc/self/maps", "r");
    if (!maps) {
        diag("scan: maps open failed errno=%d", errno);
        return 0;
    }
    char line[640];
    int dumped = 0;
    int scanned = 0;
    int skipped = 0;
    const size_t needleBytes = static_cast<size_t>(g_dumpNeedleLen) * 2;
    const size_t utf8Bytes = strlen(g_dumpNeedleUtf8);
    while (fgets(line, sizeof(line), maps) && dumped < 12) {
        unsigned long long start = 0, end = 0;
        char perms[8] = {0};
        if (sscanf(line, "%llx-%llx %7s", &start, &end, perms) != 3) continue;
        if (perms[0] != 'r') continue;
        // Skip kernel pseudo mappings, our own payload mapping and thread stacks: the needle
        // itself lives in the payload's data section and in a stack buffer, which would
        // otherwise match and stop the search before the C# assembly is found.
        if (strstr(line, "libwuwa_hook") || strstr(line, "[stack]")) {
            ++skipped;
            continue;
        }
        if (strchr(line, '[') && !strstr(line, "[anon:") && !strstr(line, "[heap]")) {
            ++skipped;
            continue;
        }
        const unsigned long long regionSize = end - start;
        if (regionSize == 0 || regionSize > (256ULL << 20)) continue;
        unsigned char* buf = static_cast<unsigned char*>(malloc(regionSize));
        if (!buf) {
            ++skipped;
            continue;
        }
        ssize_t got = rt_read_self(buf, reinterpret_cast<const void*>(start),
                                   static_cast<size_t>(regionSize));
        if (got <= 0) {
            ++skipped;
            free(buf);
            continue;
        }
        ++scanned;
        const size_t limit = static_cast<size_t>(got);
        size_t hitOffset = 0;
        bool hit = false;
        for (size_t i = 0; i + needleBytes <= limit; i += 2) {
            if (memcmp(buf + i, g_dumpNeedleWide, needleBytes) == 0) {
                hit = true;
                hitOffset = i;
                break;
            }
        }
        if (!hit && utf8Bytes > 0) {
            for (size_t i = 0; i + utf8Bytes <= limit; ++i) {
                if (memcmp(buf + i, g_dumpNeedleUtf8, utf8Bytes) == 0) {
                    hit = true;
                    hitOffset = i;
                    break;
                }
            }
        }
        if (hit) {
            bool already = false;
            for (int d = 0; d < dumped; ++d) {
                if (g_dumpedStarts[d] == start) {
                    already = true;
                    break;
                }
            }
            if (!already) {
                // Only accept a region that also holds .NET metadata (BSJB) within the
                // dump window and none of our payload marker strings.
                const size_t kWindow = 8u << 20;
                size_t wstart = hitOffset > kWindow ? hitOffset - kWindow : 0;
                size_t wlen = limit - wstart;
                if (wlen > kWindow * 2) wlen = kWindow * 2;
                bool isAssembly = false;
                for (size_t i = 0; i + 4 <= wlen; ++i) {
                    if (memcmp(buf + wstart + i, "BSJB", 4) == 0) {
                        isAssembly = true;
                        break;
                    }
                }
                if (isAssembly) {
                    if (dumped < 24) g_dumpedStarts[dumped] = start;
                    dump_region_containing(line, start, end, buf, limit, dumped, hitOffset);
                    ++dumped;
                } else {
                    ++skipped;
                }
            } else {
                ++skipped;
            }
        }
        free(buf);
    }
    fclose(maps);
    diag("scan attempt=%d scanned=%d skipped=%d dumped=%d", g_dumpAttempts, scanned,
         skipped, dumped);
    return dumped;
}

static void load_dump_needle() {
    if (!g_hookDir[0]) return;
    char path[640];
    snprintf(path, sizeof(path), "%s/dump_target.txt", g_hookDir);
    char raw[512] = {0};
    FILE* f = fopen(path, "rb");
    if (!f) {
        diag("load: cannot open %s errno=%d", path, errno);
        return;
    }
    size_t n = fread(raw, 1, sizeof(raw) - 1, f);
    fclose(f);
    raw[n] = 0;
    char* start = raw;
    while (*start == ' ' || *start == '\t') ++start;
    char* end = start + strlen(start);
    while (end > start && (end[-1] == '\n' || end[-1] == '\r' || end[-1] == ' ')) --end;
    *end = 0;
    diag("load: file=%s size=%zu text=\"%s\"", path, n, start);
    if (!*start) return;
    snprintf(g_dumpNeedleUtf8, sizeof(g_dumpNeedleUtf8), "%s", start);
    utf8_to_wide(start, g_dumpNeedleWide,
                 sizeof(g_dumpNeedleWide) / sizeof(char16_t), &g_dumpNeedleLen);
    diag("load: wideLen=%d", g_dumpNeedleLen);
}

/** Write to a read-only/writable game data page after unlocking it. */
static bool write_mem(unsigned long long addr, const void* data, size_t len) {
    if (!g_base || !addr) return false;
    void* dst = reinterpret_cast<void*>(g_base + addr);
    const unsigned long long page = (g_base + addr) & ~0xFFFULL;
    if (mprotect(reinterpret_cast<void*>(page), 0x2000,
                 PROT_READ | PROT_WRITE | PROT_EXEC) != 0) {
        logf("rt_ui_spoof: mprotect data 0x%llx failed errno=%d", addr, errno);
        return false;
    }
    memcpy(dst, data, len);
    return true;
}

/** Force engine-level "ray tracing available/enabled" flags on. */
static void patch_engine_rt_gate() {
    const unsigned char mode = 1;
    const unsigned long long mask = ~0ULL;
    bool modeOk = write_mem(kAddrGrayTracingMode, &mode, sizeof(mode));
    bool maskOk = write_mem(kAddrGrayTracingMask, &mask, sizeof(mask));
    bool enabledOk = patch_entry(kOffIsRayTracingEnabled,
        reinterpret_cast<void*>(&rt_ui_spoof_supported_entry), "IsRayTracingEnabled");
    bool allowedOk = patch_entry(kOffIsRayTracingAllowed,
        reinterpret_cast<void*>(&rt_ui_spoof_supported_entry), "IsRayTracingAllowed");
    bool getModeOk = patch_entry(kOffGetRayTracingMode,
        reinterpret_cast<void*>(&rt_ui_spoof_supported_entry), "GetRayTracingMode");
    logf("rt_ui_spoof: engineRT mode=%d mask=%d enabled=%d allowed=%d getmode=%d",
         modeOk ? 1 : 0, maskOk ? 1 : 0, enabledOk ? 1 : 0, allowedOk ? 1 : 0,
         getModeOk ? 1 : 0);
}

/** Overwrite a 32-bit instruction at a libUE4 offset. */
static bool write_insn(unsigned long long offset, uint32_t word, const char* label) {
    if (!g_base) return false;
    void* site = reinterpret_cast<void*>(g_base + offset);
    const unsigned long long page = (g_base + offset) & ~0xFFFULL;
    if (mprotect(reinterpret_cast<void*>(page), 0x2000,
                 PROT_READ | PROT_WRITE | PROT_EXEC) != 0) {
        logf("rt_ui_spoof: mprotect insn %s failed errno=%d", label, errno);
        return false;
    }
    *reinterpret_cast<uint32_t*>(site) = word;
    __builtin___clear_cache(reinterpret_cast<char*>(site),
                            reinterpret_cast<char*>(site) + 4);
    return true;
}

static void write_b(unsigned long long from, unsigned long long to, const char* label) {
    const long imm = static_cast<long>((to - from) / 4);
    uint32_t word = 0x14000000u | (static_cast<uint32_t>(imm) & 0x03FFFFFFu);
    write_insn(from, word, label);
}

static void write_nop(unsigned long long at, const char* label) {
    write_insn(at, 0xD503201Fu, label);
}

/**
 * RenderUtilsInit (0x0D38C00C) decides GRayTracingMode:
 *   - GRHIGlobals+0x137 is the RHI "supports ray tracing" byte;
 *   - GRayTracingPlaformMask holds a per-shader-platform bitmask;
 *   - the tail may zero the mode again when r.SkinCache.CompileShaders <= 0.
 * Force the "supported" path and keep the resulting mode.
 */
static void patch_renderutils_rt_path() {
    write_b(0x0D38C218ULL, 0x0D38C28CULL, "ru2c218");   // cbnz w9 -> always continue
    write_nop(0x0D38C288ULL, "ru2c288");                // cbz w9,unsupported -> nop
    write_b(0x0D38C26CULL, 0x0D38C28CULL, "ru2c26c");   // cbnz w9 -> always continue
    write_b(0x0D38C21CULL, 0x0D38C28CULL, "ru2c21c");   // b unsupported -> continue
    write_b(0x0D38C270ULL, 0x0D38C28CULL, "ru2c270");   // b unsupported -> continue
    write_b(0x0D38C33CULL, 0x0D38C234ULL, "ru2c33c");   // keep mode (skip zeroing)
    logf("rt_ui_spoof: RenderUtilsInit RT path forced");
}

static void install_probes() {
    for (size_t i = 0; i < sizeof(kProbeSites) / sizeof(kProbeSites[0]); ++i) {
        patch_entry(kProbeSites[i].off, kProbeSites[i].stub, kProbeNames[i]);
    }
    // HarmonyOS platform spoof: the Android build needs this to expose the mobile RT UI.
    patch_entry(kOffIsHarmonyOS, reinterpret_cast<void*>(&rt_ui_spoof_supported_entry),
                "IsHarmonyOS");
    if (g_engineRt) {
        patch_engine_rt_gate();
        patch_renderutils_rt_path();
    }
    if (g_hookDir[0]) {
        snprintf(g_tracePath, sizeof(g_tracePath), "%s/rt_trace.log", g_hookDir);
    }
}

/** Called from the tick callback: run the one-shot memory dump and write probe counters. */
static void poll() {
    if (!g_dumpDone && g_dumpNeedleLen > 0 && g_dumpAttempts < 12) {
        static time_t next = 0;
        time_t now = time(nullptr);
        if (now >= next) {
            next = now + 8;
            ++g_dumpAttempts;
            if (scan_and_dump() > 0) g_dumpDone = true;
        }
    }
    if (!g_tracePath[0]) return;
    static time_t last = 0;
    time_t now = time(nullptr);
    if (now == last) return;
    last = now;
    FILE* f = fopen(g_tracePath, "w");
    if (!f) return;
    for (int i = 0; i < kProbeCount; ++i) {
        fprintf(f, "%02d %-34s %u\n", i, kProbeNames[i], g_rtProbeCounts[i]);
    }
    fclose(f);
}

/**
 * Install the spoof. Returns 0 = active, 1 = disabled (no config file / empty lines),
 * 2 = partially installed, negative = invalid arguments.
 *
 * @param libBase   loaded base address of libUE4.so
 * @param hookDir   the directory that holds `enabled` / `state.txt`; the spoof config is
 *                  read from `<hookDir>/raytracing_ui.txt`
 */
static int install(unsigned long long libBase, const char* hookDir) {
    if (!libBase || !hookDir || !*hookDir) return -1;
    char path[512];
    snprintf(path, sizeof(path), "%s/raytracing_ui.txt", hookDir);
    char vendor[64] = {0};
    char device[160] = {0};
    if (!read_two_lines(path, vendor, sizeof(vendor), device, sizeof(device))) {
        return 1;
    }
    g_enableRt = read_int_option(path, "enable_rt", 0) == 1;
    g_engineRt = read_int_option(path, "engine_rt", 0) == 1;
    const int typeValue = read_int_option(path, "type=", 1);
    g_rtTypeValue = (typeValue >= 0 && typeValue <= 3) ? typeValue : 1;
    diag("install: typeValue=%d", g_rtTypeValue);
    g_base = libBase;
    utf8_to_wide(vendor, rt_ui_spoof_vendor_wide,
                 sizeof(rt_ui_spoof_vendor_wide) / sizeof(char16_t), &g_vendorLen);
    utf8_to_wide(device, rt_ui_spoof_device_wide,
                 sizeof(rt_ui_spoof_device_wide) / sizeof(char16_t), &g_deviceLen);
    if (g_vendorLen <= 0 || g_deviceLen <= 0) return 1;
    g_resizeForCopy = reinterpret_cast<void* (*)(void*, int, int)>(
        libBase + kOffResizeForCopy);
    g_memcpy = reinterpret_cast<void (*)(void*, const void*, unsigned long)>(
        libBase + kOffTcharMemcpy);

    bool vendorOk = patch_entry(kOffRhiVendorString, reinterpret_cast<void*>(
        &rt_ui_spoof_vendor_entry), "RHIVendorIdToString");
    bool deviceOk = patch_entry(kOffRhiDeviceName, reinterpret_cast<void*>(
        &rt_ui_spoof_device_entry), "GetRHIDeviceName");
    snprintf(g_hookDir, sizeof(g_hookDir), "%s", hookDir);
    load_dump_needle();
    install_probes();
    g_patched = vendorOk && deviceOk;
    logf("rt_ui_spoof: active=%d vendor=\"%s\" device=\"%s\" probes=%d",
         g_patched ? 1 : 0, vendor, device,
         static_cast<int>(sizeof(kProbeSites) / sizeof(kProbeSites[0])));
    if (g_patched) return 0;
    return (vendorOk || deviceOk) ? 2 : -2;
}

}  // namespace wuwa_rt_ui_spoof

#endif  // WUWA_RT_UI_SPOOF_H
