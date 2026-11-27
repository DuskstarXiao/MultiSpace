#include "path_mapper.h"

#include <algorithm>
#include <cstring>

namespace multispace {

namespace {

bool startsWithPath(const char* path, const std::string& prefix) {
    const size_t pLen = prefix.size();
    if (pLen == 0) return false;
    if (std::strncmp(path, prefix.c_str(), pLen) != 0) return false;
    // Match exact prefix or boundary '/'
    return path[pLen] == '\0' || path[pLen] == '/' || prefix.back() == '/';
}

std::string normalizePrefix(std::string p) {
    while (p.size() > 1 && p.back() == '/') {
        p.pop_back();
    }
    return p;
}

} // namespace

PathMapper::PathMapper() {
    whitelist_ = {
        "/system",
        "/vendor",
        "/apex",
        "/product",
        "/system_ext",
        "/hw_product",
        "/odm",
        "/my_product",
        "/cust",
        "/version",
        "/chip_prod",
        "/sys_prod",
        "/dev",
        "/proc",
        "/sys/fs",
        "/sys/kernel",
        "/sys/devices"
    };
}

PathMapper& PathMapper::instance() {
    static PathMapper inst;
    return inst;
}

void PathMapper::clearAll() {
    std::unique_lock<std::shared_mutex> lock(mutex_);
    rules_.clear();
}

void PathMapper::addRedirectRule(const std::string& srcPrefix, const std::string& dstPrefix) {
    if (srcPrefix.empty() || dstPrefix.empty()) return;
    std::string normSrc = normalizePrefix(srcPrefix);
    std::string normDst = normalizePrefix(dstPrefix);
    std::unique_lock<std::shared_mutex> lock(mutex_);
    for (auto& kv : rules_) {
        if (kv.first == normSrc) {
            kv.second = normDst;
            return;
        }
    }
    rules_.emplace_back(std::move(normSrc), std::move(normDst));
    // Longer prefixes first for most-specific match
    std::sort(rules_.begin(), rules_.end(),
              [](const auto& a, const auto& b) { return a.first.size() > b.first.size(); });
}

void PathMapper::addWhitelistPrefix(const std::string& prefix) {
    if (prefix.empty()) return;
    std::string norm = normalizePrefix(prefix);
    std::unique_lock<std::shared_mutex> lock(mutex_);
    if (std::find(whitelist_.begin(), whitelist_.end(), norm) == whitelist_.end()) {
        whitelist_.push_back(std::move(norm));
    }
}

const char* PathMapper::redirect(const char* inputPath, std::string& outBuffer) const {
    if (inputPath == nullptr || inputPath[0] != '/') {
        return inputPath;
    }
    std::shared_lock<std::shared_mutex> lock(mutex_);
    if (rules_.empty()) {
        return inputPath;
    }
    for (const auto& wl : whitelist_) {
        if (startsWithPath(inputPath, wl)) {
            return inputPath;
        }
    }
    for (const auto& rule : rules_) {
        if (startsWithPath(inputPath, rule.first)) {
            outBuffer.clear();
            outBuffer.reserve(rule.second.size() + std::strlen(inputPath) - rule.first.size() + 2);
            outBuffer.append(rule.second);
            outBuffer.append(inputPath + rule.first.size());
            return outBuffer.c_str();
        }
    }
    return inputPath;
}

bool PathMapper::reverseRedirect(const char* realPath, std::string& outVirtualPath) const {
    if (realPath == nullptr || realPath[0] != '/') return false;
    std::shared_lock<std::shared_mutex> lock(mutex_);
    for (const auto& rule : rules_) {
        if (startsWithPath(realPath, rule.second)) {
            outVirtualPath.assign(rule.first);
            outVirtualPath.append(realPath + rule.second.size());
            return true;
        }
    }
    return false;
}

PropertyMapper& PropertyMapper::instance() {
    static PropertyMapper inst;
    return inst;
}

void PropertyMapper::clearAll() {
    std::unique_lock<std::shared_mutex> lock(mutex_);
    overrides_.clear();
}

void PropertyMapper::setOverride(const std::string& key, const std::string& value) {
    if (key.empty()) return;
    std::unique_lock<std::shared_mutex> lock(mutex_);
    overrides_[key] = value;
}

bool PropertyMapper::lookup(const char* key, std::string& outValue) const {
    if (key == nullptr) return false;
    std::shared_lock<std::shared_mutex> lock(mutex_);
    auto it = overrides_.find(key);
    if (it == overrides_.end()) return false;
    outValue = it->second;
    return true;
}

} // namespace multispace
