#ifndef LSPRIVILEGE_SESSION_BACKEND_RETRY_STAGE_HPP
#define LSPRIVILEGE_SESSION_BACKEND_RETRY_STAGE_HPP

#include "common.h"
#include "support/status.hpp"

#include <unistd.h>

#include <cstdint>

namespace lsprivilege::session::backend {
    /* One retry sequence shared by every backend stage. The callback owns the
     * writes and any backend-specific preparation; this type owns attempt
     * counting, settle timing, the pre-attempt verify and backoff. */
    struct RetryPolicy final {
        uint32_t attempts = 1;
        useconds_t settle_usec = 0;
        useconds_t write_backoff_usec = 0;
        useconds_t verify_backoff_usec = 0;
        bool pre_verify = false;
        const char *failure_reason = "write failed";
    };

    template <class Attempt, class Verify>
    Status retry_stage(const RetryPolicy &policy, const char *stage,
                       Attempt &&attempt, Verify &&verify) {
        for (uint32_t current = 1; current <= policy.attempts; current++) {
            pr_info("%s attempt %u/%u\n", stage, current, policy.attempts);
            /* A previous attempt's write can land after its verify read. */
            if (policy.pre_verify && current > 1 && verify()) return true;
            if (!attempt(current)) {
                pr_warning("%s attempt %u %s; backing off\n", stage, current,
                           policy.failure_reason);
                if (policy.write_backoff_usec) usleep(policy.write_backoff_usec);
                continue;
            }
            if (policy.settle_usec) usleep(policy.settle_usec);
            if (verify()) return true;
            if (policy.verify_backoff_usec) usleep(policy.verify_backoff_usec);
        }
        return verify();
    }
} // namespace lsprivilege::session::backend

#endif
