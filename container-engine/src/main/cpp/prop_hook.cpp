#include "path_mapper.h"

#include <android/log.h>
#include <bytehook.h>
#include <cstring>
#include <sys/system_properties.h>

#define LOG_TAG "MS_PropHook"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

namespace multispace {

namespace {

bool g_propHooksInstalled = false;

using PropCallbackFn = void (*)(void* cookie, const char* name, const char* value, uint32_t serial);

struct PropCallbackWrap {
    PropCallbackFn origCb;
    void* origCookie;
};

int proxy_system_property_get(const char* name, char* value) {
    BYTEHOOK_STACK_SCOPE();
    std::string fake;
    if (name != nullptr && value != nullptr && PropertyMapper::instance().lookup(name, fake)) {
        const size_t maxLen = PROP_VALUE_MAX - 1;
        const size_t copyLen = std::min(fake.size(), maxLen);
        std::memcpy(value, fake.data(), copyLen);
        value[copyLen] = '\0';
        return static_cast<int>(copyLen);
    }
    return BYTEHOOK_CALL_PREV(proxy_system_property_get, name, value);
}

void trampoline_prop_callback(void* cookie, const char* name, const char* value, uint32_t serial) {
    auto* wrap = static_cast<PropCallbackWrap*>(cookie);
    std::string fake;
    if (name != nullptr && PropertyMapper::instance().lookup(name, fake)) {
        wrap->origCb(wrap->origCookie, name, fake.c_str(), serial);
    } else {
        wrap->origCb(wrap->origCookie, name, value, serial);
    }
}

void proxy_system_property_read_callback(
    const prop_info* pi,
    PropCallbackFn callback,
    void* cookie
) {
    BYTEHOOK_STACK_SCOPE();
    if (callback == nullptr) {
        BYTEHOOK_CALL_PREV(proxy_system_property_read_callback, pi, callback, cookie);
        return;
    }
    PropCallbackWrap wrap{callback, cookie};
    BYTEHOOK_CALL_PREV(proxy_system_property_read_callback, pi, trampoline_prop_callback, &wrap);
}

} // namespace

void installPropertyHooks() {
    if (g_propHooksInstalled) return;
    g_propHooksInstalled = true;

    bytehook_hook_all(nullptr, "__system_property_get",
                      reinterpret_cast<void*>(proxy_system_property_get), nullptr, nullptr);
    bytehook_hook_all(nullptr, "__system_property_read_callback",
                      reinterpret_cast<void*>(proxy_system_property_read_callback), nullptr, nullptr);

    LOGI("ByteHook system property hooks installed.");
}

} // namespace multispace
