#ifndef LSPRIVILEGE_SESSION_MANAGER_HANDOFF_HPP
#define LSPRIVILEGE_SESSION_MANAGER_HANDOFF_HPP

#include <optional>
#include <string>

namespace lsprivilege::session {
    /* One resolved root-manager handoff. The app selects the package; the
     * daemon path comes from LSPRIVILEGE_KSUD. The backend builds the command
     * once, so the route core never parses APK paths or manager names. */
    struct ManagerTarget final {
        std::string daemon;
        std::string package;
        bool apatch = false;
    };

    /* Resolves the selected manager; std::nullopt means the daemon is missing
     * or the package cannot be determined safely. */
    [[nodiscard]] std::optional<ManagerTarget> resolve_manager_target() noexcept;

    /* Shell command executed by the rooted child after the frontend sends 'G'.
     * std::nullopt means the APatch module could not be located/extracted. */
    [[nodiscard]] std::optional<std::string> manager_late_load_command(
        const ManagerTarget &target) noexcept;
} // namespace lsprivilege::session

#endif
