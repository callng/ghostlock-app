#include "session/manager_handoff.hpp"

#include "session/runtime_config.h"

#include <sys/stat.h>
#include <unistd.h>

#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <string_view>
#include <sys/utsname.h>
#include <utility>

namespace lsprivilege::session {
    namespace {
        std::string shell_quote(std::string_view value) {
            std::string out;
            out.reserve(value.size() + 2);
            out.push_back('\'');
            for (const char ch : value) {
                if (ch == '\'') out += "'\\''";
                else out.push_back(ch);
            }
            out.push_back('\'');
            return out;
        }

        std::string kernel_kmi() {
            struct utsname uts {};
            if (uname(&uts) != 0) return "android15-6.6";
            const char *android = std::strstr(uts.release, "android");
            int major = 0;
            int minor = 0;
            if (android == nullptr ||
                std::sscanf(uts.release, "%d.%d", &major, &minor) != 2) {
                return "android15-6.6";
            }
            char level[8] = {};
            int n = 0;
            for (const char *p = android + 7; n < 7 && *p >= '0' && *p <= '9'; p++) {
                level[n++] = *p;
            }
            char kmi[32];
            std::snprintf(kmi, sizeof(kmi), "android%s-%d.%d", level, major, minor);
            return kmi;
        }

        std::string package_from_daemon(std::string_view daemon, bool apatch) {
            const std::string_view app_root = "/data/app/";
            const std::size_t at = daemon.find(app_root);
            if (at != std::string_view::npos) {
                const std::size_t begin = at + app_root.size();
                const std::size_t slash = daemon.find('/', begin);
                if (slash != std::string_view::npos) {
                    const std::size_t name = slash + 1;
                    const std::size_t dash = daemon.find('-', name);
                    const std::size_t end =
                            dash == std::string_view::npos ? daemon.find('/', name) : dash;
                    if (end != std::string_view::npos && end > name) {
                        return std::string(daemon.substr(name, end - name));
                    }
                }
            }
            return apatch ? "me.bmax.apatch" : "me.weishu.kernelsu";
        }

        bool is_apatch_daemon(std::string_view daemon) {
            return daemon.ends_with("libapd.so") || daemon.ends_with("/apd");
        }

        bool readable_file(const std::string &path) {
            struct stat st {};
            return ::access(path.c_str(), R_OK) == 0 && ::stat(path.c_str(), &st) == 0 &&
                   st.st_size > 0;
        }

        std::optional<std::string> apatch_module(const ManagerTarget &target) {
            std::string extracted =
                    "/data/data/" + target.package + "/files/kernelpatch.ko";
            if (readable_file(extracted)) return extracted;

            const std::string_view suffix = "/lib/arm64/libapd.so";
            if (!target.daemon.ends_with(suffix)) return std::nullopt;
            const std::string apk =
                    target.daemon.substr(0, target.daemon.size() - suffix.size()) + "/base.apk";
            if (!readable_file(apk)) return std::nullopt;

            const std::string kmi = kernel_kmi();
            std::string output =
                    config::runtime_config_snapshot().home_dir + "/.lsprivilege_kpatch.ko";
            const std::string command = "unzip -p " + shell_quote(apk) + " " +
                                        shell_quote("assets/" + kmi + "_kernelpatch.ko") +
                                        " > " + shell_quote(output);
            if (std::system(command.c_str()) != 0 || !readable_file(output)) {
                return std::nullopt;
            }
            return output;
        }
    } // namespace

    std::optional<ManagerTarget> resolve_manager_target() noexcept {
        const config::RuntimeConfig &runtime = config::runtime_config_snapshot();
        std::string daemon = runtime.ksud_path_raw;
        if (daemon.empty()) daemon = "/data/adb/ksu/bin/ksud";
        const bool apatch = is_apatch_daemon(daemon);
        std::string package = runtime.manager_package;
        if (package.empty()) package = package_from_daemon(daemon, apatch);
        if (package.empty()) return std::nullopt;
        for (const char ch : package) {
            const bool valid = (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z') ||
                               (ch >= '0' && ch <= '9') || ch == '.' || ch == '_';
            if (!valid) return std::nullopt;
        }
        return ManagerTarget{.daemon = std::move(daemon), .package = std::move(package),
                             .apatch = apatch};
    }

    std::optional<std::string> manager_late_load_command(
        const ManagerTarget &target) noexcept {
        const std::string kmi = kernel_kmi();
        if (target.apatch) {
            const std::optional<std::string> module = apatch_module(target);
            if (!module) return std::nullopt;
            return shell_quote(target.daemon) + " late-load --module " +
                   shell_quote(*module) + " --kmi " + kmi + " --package-name " +
                   target.package;
        }
        return shell_quote(target.daemon) + " late-load --kmi " + kmi +
               " --allow-shell --package-name " + target.package;
    }
} // namespace lsprivilege::session
