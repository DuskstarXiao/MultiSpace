#pragma once

#include <mutex>
#include <shared_mutex>
#include <string>
#include <unordered_map>
#include <utility>
#include <vector>

namespace multispace {

class PathMapper {
public:
    static PathMapper& instance();

    void clearAll();
    void addRedirectRule(const std::string& srcPrefix, const std::string& dstPrefix);
    void addWhitelistPrefix(const std::string& prefix);

    /**
     * Redirects `inputPath` if it matches a configured rule and does not match a whitelist prefix.
     * If redirected, writes the mapped path into `outBuffer` and returns `outBuffer.c_str()`.
     * Otherwise returns `inputPath` unchanged.
     */
    const char* redirect(const char* inputPath, std::string& outBuffer) const;

    /** Reverse-maps an internal sandbox path back to its virtual target path (used for readlink). */
    bool reverseRedirect(const char* realPath, std::string& outVirtualPath) const;

private:
    PathMapper();

    mutable std::shared_mutex mutex_;
    std::vector<std::pair<std::string, std::string>> rules_;
    std::vector<std::string> whitelist_;
};

class PropertyMapper {
public:
    static PropertyMapper& instance();

    void clearAll();
    void setOverride(const std::string& key, const std::string& value);
    bool lookup(const char* key, std::string& outValue) const;

private:
    PropertyMapper() = default;

    mutable std::shared_mutex mutex_;
    std::unordered_map<std::string, std::string> overrides_;
};

} // namespace multispace
