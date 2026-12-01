#ifndef NEXBOX_PATH_ROUTE_POLICY_H
#define NEXBOX_PATH_ROUTE_POLICY_H

#include <cstddef>

namespace PathRoutePolicy {

inline bool containsParentComponent(const char *path) noexcept {
    if (path == nullptr) return false;
    const char *component = path;
    for (const char *cursor = path;; ++cursor) {
        if (*cursor != '/' && *cursor != '\0') continue;
        const size_t length = static_cast<size_t>(cursor - component);
        if (length == 2 && component[0] == '.' && component[1] == '.') return true;
        if (*cursor == '\0') return false;
        component = cursor + 1;
    }
}

}

#endif
