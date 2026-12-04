package org.lsposed.lsprivilege.data.component

/**
 * Component ids carried by the wire, mirroring the native authority
 * (`route/component_catalog.hpp` + `frontend_contract.hpp` / `backend_policy.hpp`).
 * Unknown ids are rejected at decode time; known-but-unavailable components
 * decode but remain unavailable for execution.
 */

/** Frontend component ids; wire values match native `kFrontend*`. */
enum class FrontendKind(val wire: Int, val token: String) {
    RootChild(1, "root_child"),
    UmhForward(2, "umh_forward"),
}

/** Backend (vulnerability primitive) ids; wire values match native `kBackend*`. */
enum class BackendKind(val wire: Int, val token: String) {
    Cve2026_43499(1, "cve_2026_43499"),
    Cve2026_64560(2, "cve_2026_64560"),
    Cve2026_98260(3, "cve_2026_98260"),
}

/** Availability is owned here for the App, mirroring the native catalog. */
object ComponentAvailability {
    fun frontendAvailable(kind: FrontendKind): Boolean = kind == FrontendKind.RootChild
    fun backendAvailable(kind: BackendKind): Boolean =
        kind == BackendKind.Cve2026_43499 || kind == BackendKind.Cve2026_98260
}
