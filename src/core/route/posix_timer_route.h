#ifndef LSPRIVILEGE_POSIX_TIMER_ROUTE_H
#define LSPRIVILEGE_POSIX_TIMER_ROUTE_H

#include "memory/address_space.h"
#include "memory/payload_builder.h"
#include "route/route_lifecycle.hpp"
#include "route/posix_timer_core.h"
#include "route/route_status.h"

#include <cstdint>

namespace lsprivilege::route {
    /* One CVE-2026-98260 write. The route owns the trigger, the order-1 spray
     * and the fake-credential payload; the backend provides the target and
     * the write shape. Lifecycle: prepare -> execute -> disarm -> destroy.
     *
     * A plant leaves a stale timerqueue node in the reclaimed page. The node
     * cannot be disarmed or reaped safely, so status stays dirty by design
     * and the process ends without cleanup (reboot is the only reclaim). */
    class PosixTimerRoute final {
    public:
        explicit PosixTimerRoute(const memory::WriteRequest *request) noexcept
            : request_(request) {}

        [[nodiscard]] int32_t prepare() noexcept;

        [[nodiscard]] RouteStatus execute();

        void disarm() noexcept;

        void destroy() noexcept;

        RouteStatus status{};

    private:
        const memory::WriteRequest *request_;
    };

    /* Policy entry point: one write through the ported 98260 core. */
    RouteStatus do_posix_timer_write_route(const memory::WriteRequest *request);

    /* Host-visible geometry validation: every profile value the core needs
     * must be present and the sizes must fit the core's constants. */
    [[nodiscard]] bool posix_timer_geometry_valid(const profile::TargetProfile &profile) noexcept;

    /* Build the ported core's device-fact snapshot from an immutable profile
     * and resolved addresses. Returns false when a required value is absent;
     * the config is then refused before any write. */
    [[nodiscard]] bool posix_timer_build_config(
            const profile::TargetProfile &profile,
            const memory::ResolvedAddresses &addresses,
            struct ptimer_config *config) noexcept;
} // namespace lsprivilege::route

#endif
