// Anti fade (remove the close camera transparency filter) for 鸣潮 3.8.1 arm64-v8a.
//
// FKuroCharBodyInfo::UpdateAlphaTest makes two decisions for every body:
//   externalAlphaTestRefCount >= 1  -> force Custom Alpha Test, no section mask
//   otherwise                       -> whatever the material switch asks for
// The close camera filter arrives through the first branch, so dropping the count for the
// selected bodies keeps the material switch decision intact: hair and costume cutouts, which
// ask for alpha test on their own, are re-enabled inside the very same call.
//
// Two modes, both off by default and re-read from files while the game runs:
//   anti_fade         1 -> only the character the player controls (follows character switches)
//   anti_fade_global  1 -> every body, including NPCs
#pragma once
#include <cstdio>
#include <cstring>
#include <cstdint>
#include <unistd.h>
#include <sys/mman.h>

namespace anti_fade {

static constexpr uintptr_t OFF_UPDATE_ALPHA_TEST = 0xaca32dc;
static constexpr uintptr_t OFF_WORLD = 0x12d40768;
static constexpr uintptr_t OFF_PLAYER_CONTROLLER = 0xf8309f4;
static constexpr uintptr_t OFF_CONTROLLER_PAWN = 0xa82c28c;
static constexpr uintptr_t OFF_PRIMITIVE_CLASS = 0x9edfd20;
static constexpr uintptr_t OFF_COMPONENTS = 0xebbe5f8;
static constexpr uintptr_t OFF_ARRAY_FREE = 0xca92c74;
static constexpr uintptr_t OFF_BUILD_ID = 0x126025b0;

// Body layout: two skeletal mesh components and the external request counter.
static constexpr size_t OFF_BODY_PRIMARY = 0x88;
static constexpr size_t OFF_BODY_SECONDARY = 0x90;
static constexpr size_t OFF_BODY_EXTERNAL = 0x160;

struct ComponentList {
    void** data;
    int count;
    int capacity;
    ~ComponentList() {}
};

static bool installed = false;
static bool ready = false;
static void (*originalUpdate)(void*) = nullptr;
static void* targets[32]{};
static unsigned targetCount = 0;
static unsigned long long lastPawn = 0;
static bool singleWanted = false;
static bool globalWanted = false;
static unsigned long long suppressed = 0;
static unsigned pollCounter = 0;
static unsigned publishCounter = 0;

template<class T> static T engine(uintptr_t offset) {
    return reinterpret_cast<T>(g_base + offset);
}

static bool readable(const void* p, size_t size) {
    auto address = reinterpret_cast<uintptr_t>(p);
    if (!p || address + size < address) return false;
    FILE* f = fopen("/proc/self/maps", "r");
    if (!f) return false;
    char line[256];
    bool valid = false;
    while (fgets(line, sizeof(line), f)) {
        unsigned long long begin, end;
        char perm;
        if (sscanf(line, "%llx-%llx %c", &begin, &end, &perm) == 3
                && perm == 'r' && begin <= address && address + size <= end) {
            valid = true;
            break;
        }
    }
    fclose(f);
    return valid;
}

static bool expectedEngine() {
    constexpr unsigned char id[] = {
        0x17, 0x3b, 0x66, 0xeb, 0xe9, 0x32, 0x6c, 0x1f, 0xd2, 0x89,
        0x6b, 0xe9, 0xb0, 0xfe, 0x99, 0xa7, 0xf8, 0x72, 0x97, 0xe4
    };
    const auto value = engine<const unsigned char*>(OFF_BUILD_ID);
    return readable(value, sizeof(id)) && memcmp(value, id, sizeof(id)) == 0;
}

static char g_singlePath[512];
static char g_globalPath[512];
static char g_charPath[512];
static char g_currentPath[512];
static char g_listPath[512];
static bool g_paths = false;
static char g_selected[64];
static char g_current[64];

static void preparePaths(const char* statePath) {
    if (!statePath || !statePath[0]) return;
    const char* slash = strrchr(statePath, '/');
    if (!slash) return;
    const size_t prefix = size_t(slash - statePath) + 1;
    if (prefix + 32 >= sizeof(g_singlePath)) return;
    memcpy(g_singlePath, statePath, prefix);
    strcpy(g_singlePath + prefix, "anti_fade");
    memcpy(g_globalPath, statePath, prefix);
    strcpy(g_globalPath + prefix, "anti_fade_global");
    memcpy(g_charPath, statePath, prefix);
    strcpy(g_charPath + prefix, "anti_fade_char");
    memcpy(g_currentPath, statePath, prefix);
    strcpy(g_currentPath + prefix, "current_char");
    memcpy(g_listPath, statePath, prefix);
    strcpy(g_listPath + prefix, "char_list");
    g_paths = true;
}

static bool readFlag(const char* path) {
    if (!path || !path[0]) return false;
    FILE* f = fopen(path, "r");
    if (!f) return false;
    char buf[8] = {0};
    const size_t n = fread(buf, 1, sizeof(buf) - 1, f);
    fclose(f);
    return n > 0 && buf[0] == '1';
}

static void* currentPawn();

// Selected character binding: empty means "follow the controlled pawn".
static void readSelection() {
    g_selected[0] = 0;
    if (!g_charPath[0]) return;
    FILE* f = fopen(g_charPath, "r");
    if (!f) return;
    char buf[64] = {0};
    const size_t n = fread(buf, 1, sizeof(buf) - 1, f);
    fclose(f);
    if (n == 0) return;
    size_t start = 0, end = n;
    while (start < end && (buf[start] == ' ' || buf[start] == '\n' || buf[start] == '\r')) ++start;
    while (end > start && (buf[end - 1] == ' ' || buf[end - 1] == '\n' || buf[end - 1] == '\r')) --end;
    if (end - start == 1 && buf[start] == '-') return;
    if (end - start >= sizeof(g_selected)) end = start + sizeof(g_selected) - 1;
    memcpy(g_selected, buf + start, end - start);
    g_selected[end - start] = 0;
}

static int nameToAscii(const void* field, char* out, size_t cap) {
    if (!readable(field, 0x10)) return 0;
    const uint32_t id = *reinterpret_cast<const uint32_t*>(
        static_cast<const unsigned char*>(field) + 4);
    if (!id) return 0;
    const auto slot = g_base + 0x12ac5900 + 0x40 + ((id >> 13) & 0x7fff8);
    if (!readable(reinterpret_cast<const void*>(slot), 8)) return 0;
    const auto block = *reinterpret_cast<const uintptr_t*>(slot);
    if (!block) return 0;
    const auto entry = block + ((id << 2) & 0x3fffc);
    if (!readable(reinterpret_cast<const void*>(entry), 8)) return 0;
    const uint16_t header = *reinterpret_cast<const uint16_t*>(entry + 4);
    size_t length = header >> 1;
    if (length == 0) return 0;
    if (length >= cap) length = cap - 1;
    const auto chars = reinterpret_cast<const unsigned char*>(entry + 6);
    if (header & 1) {
        if (!readable(chars, length * 2)) return 0;
        for (size_t i = 0; i < length; ++i) out[i] = char(chars[i * 2]);
    } else {
        if (!readable(chars, length)) return 0;
        for (size_t i = 0; i < length; ++i) out[i] = char(chars[i]);
    }
    out[length] = 0;
    return int(length);
}

static bool pawnClassName(char* out, size_t cap) {
    out[0] = 0;
    void* pawn = currentPawn();
    if (!readable(pawn, 0x30)) return false;
    const auto cls = *reinterpret_cast<void* const*>(static_cast<unsigned char*>(pawn) + 0x10);
    if (!readable(cls, 0x30)) return false;
    return nameToAscii(static_cast<unsigned char*>(cls) + 0x18, out, cap) > 0;
}

static void rememberCharacter(const char* name) {
    if (!g_listPath[0] || !name || !name[0]) return;
    FILE* f = fopen(g_listPath, "r");
    if (f) {
        char line[96];
        while (fgets(line, sizeof line, f)) {
            size_t n = strlen(line);
            while (n > 0 && (line[n - 1] == '\n' || line[n - 1] == '\r')) line[--n] = 0;
            if (strcmp(line, name) == 0) {
                fclose(f);
                return;
            }
        }
        fclose(f);
    }
    f = fopen(g_listPath, "a");
    if (!f) {
        f = fopen(g_listPath, "w");
        if (!f) return;
    }
    fputs(name, f);
    fputc('\n', f);
    fclose(f);
}

static void publishCurrent() {
    char name[64] = {0};
    if (!pawnClassName(name, sizeof name)) return;
    if (strncmp(name, "BP_", 3) != 0) return;
    if (strcmp(name, g_current) == 0) return;
    snprintf(g_current, sizeof g_current, "%s", name);
    rememberCharacter(name);
    if (!g_currentPath[0]) return;
    FILE* f = fopen(g_currentPath, "w");
    if (!f) return;
    fputs(name, f);
    fclose(f);
}

static void* currentPawn() {
    void* world = *engine<void**>(OFF_WORLD);
    auto controller = world ? engine<void*(*)(const void*)>(OFF_PLAYER_CONTROLLER)(world) : nullptr;
    return controller ? engine<void*(*)(const void*)>(OFF_CONTROLLER_PAWN)(controller) : nullptr;
}

// Keep the controlled character's primitives; character switches replace the pawn or its mesh set.
static void reportTargets() {
    static unsigned lastCount = 999;
    if (targetCount != lastCount) {
        lastCount = targetCount;
        state("anti_fade: targets=%u", targetCount);
    }
}

static void refreshTargets() {
    targetCount = 0;
    void* pawn = currentPawn();
    lastPawn = reinterpret_cast<unsigned long long>(pawn);
    if (!pawn) {
        reportTargets();
        return;
    }
    if (g_selected[0]) {
        char cls[64] = {0};
        if (pawnClassName(cls, sizeof cls) && strcmp(cls, g_selected) != 0) {
            reportTargets();
            return;
        }
    }
    auto primitiveClass = engine<void*(*)()>(OFF_PRIMITIVE_CLASS)();
    if (!primitiveClass) return;
    auto items = engine<ComponentList(*)(const void*, void*)>(OFF_COMPONENTS)(pawn, primitiveClass);
    if (items.count > 0 && items.count <= 32) {
        for (int i = 0; i < items.count && targetCount < 32; ++i) {
            if (items.data[i]) targets[targetCount++] = items.data[i];
        }
    }
    if (items.data) engine<void(*)(void*)>(OFF_ARRAY_FREE)(items.data);
    reportTargets();
}

static bool inTargets(const void* mesh) {
    for (unsigned i = 0; i < targetCount; ++i) {
        if (targets[i] == mesh) return true;
    }
    return false;
}

static void probe(void* body) {
    if (!ready) {
        originalUpdate(body);
        return;
    }
    bool remove = globalWanted;
    if (!remove) {
        if (targetCount == 0) {
            originalUpdate(body);
            return;
        }
        const auto bytes = static_cast<unsigned char*>(body);
        const auto primary = *reinterpret_cast<void* const*>(bytes + OFF_BODY_PRIMARY);
        const auto secondary = *reinterpret_cast<void* const*>(bytes + OFF_BODY_SECONDARY);
        remove = (primary && inTargets(primary)) || (secondary && inTargets(secondary));
    }
    if (!remove) {
        originalUpdate(body);
        return;
    }
    auto& count = *reinterpret_cast<int32_t*>(static_cast<unsigned char*>(body) + OFF_BODY_EXTERNAL);
    const int32_t before = count;
    if (before > 0) {
        count = 0;
        originalUpdate(body);
        count = before;
        ++suppressed;
        return;
    }
    originalUpdate(body);
}

static bool install() {
    if (installed) return ready;
    installed = true;
    if (!expectedEngine()) return false;
    constexpr uint32_t expected[4] = {0xd10203ff, 0xa9047bfd, 0xf9002bf7, 0xa90657f6};
    auto fn = engine<uint32_t*>(OFF_UPDATE_ALPHA_TEST);
    if (!readable(fn, sizeof(expected)) || memcmp(fn, expected, sizeof(expected)) != 0) return false;
    auto code = static_cast<uint32_t*>(mmap(nullptr, getpagesize(), PROT_READ | PROT_WRITE,
                                            MAP_PRIVATE | MAP_ANONYMOUS, -1, 0));
    if (code == MAP_FAILED) return false;
    memcpy(code, expected, sizeof(expected));
    code[4] = 0x58000050;
    code[5] = 0xd61f0200;
    void* resume = fn + 4;
    memcpy(code + 6, &resume, sizeof(resume));
    __builtin___clear_cache(reinterpret_cast<char*>(code), reinterpret_cast<char*>(code + 8));
    if (mprotect(code, getpagesize(), PROT_READ | PROT_EXEC) != 0 ||
        !make_text_accessible(fn, sizeof(expected))) {
        munmap(code, getpagesize());
        return false;
    }
    originalUpdate = reinterpret_cast<void(*)(void*)>(code);
    const uint32_t jump[] = {0x58000050, 0xd61f0200};
    void (*hook)(void*) = probe;
    memcpy(fn, jump, sizeof(jump));
    memcpy(fn + 2, &hook, sizeof(hook));
    __builtin___clear_cache(reinterpret_cast<char*>(fn), reinterpret_cast<char*>(fn + 4));
    ready = true;
    return true;
}

// Called from the engine tick on the game thread: poll the switches, follow the pawn.
static void update() {
    if (!g_paths) return;
    const bool single = readFlag(g_singlePath);
    const bool global = readFlag(g_globalPath);
    if (++publishCounter % 8 == 0) {
        readSelection();
        publishCurrent();
    }
    if (single != singleWanted || global != globalWanted) {
        singleWanted = single;
        globalWanted = global;
        if (single || global) {
            if (!install()) {
                state("anti_fade: unavailable on this build");
                singleWanted = globalWanted = false;
                return;
            }
            readSelection();
            publishCurrent();
            refreshTargets();
            state("anti_fade: single=%d global=%d targets=%u char=%s",
                  single, global, targetCount, g_selected[0] ? g_selected : "-");
            pollCounter = 0;
        } else if (ready) {
            state("anti_fade: off (suppressed=%u)", suppressed);
        }
    }
    if (!ready) return;
    if (!singleWanted && !globalWanted) return;
    if (singleWanted && !globalWanted) {
        if (pollCounter++ % 2 == 0) refreshTargets();
    }
}

}
