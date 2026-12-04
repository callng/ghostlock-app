package org.lsposed.lsprivilege.data.route

/** One profile field and its unsigned width. */
data class RouteFieldSpec(val name: String, val wide: Boolean)

/** Preserves optional native `route.posix_timer_uaf` fields without deriving layout values. */
data class PosixTimerConfig(
    val timerCreateLow: ULong? = null,
    val timerSiteOffset: ULong? = null,
    val timerAllocSize: UInt? = null,
    val credReqSize: UInt? = null,
    val credAllocSize: UInt? = null,
    val taskAllocSize: UInt? = null,
    val copyProcessLow: ULong? = null,
    val panicOnWarn: ULong? = null,
    val rootUser: ULong? = null,
    val initUserNs: ULong? = null,
    val initUcounts: ULong? = null,
    val initGroups: ULong? = null,
) : RouteConfig {
    override fun entries(): List<Pair<String, ULong>> = buildList {
        timerCreateLow?.let { add("timer_create_low" to it) }
        timerSiteOffset?.let { add("timer_site_offset" to it) }
        timerAllocSize?.let { add("timer_alloc_size" to it.toULong()) }
        credReqSize?.let { add("cred_req_size" to it.toULong()) }
        credAllocSize?.let { add("cred_alloc_size" to it.toULong()) }
        taskAllocSize?.let { add("task_alloc_size" to it.toULong()) }
        copyProcessLow?.let { add("copy_process_low" to it) }
        panicOnWarn?.let { add("panic_on_warn" to it) }
        rootUser?.let { add("root_user" to it) }
        initUserNs?.let { add("init_user_ns" to it) }
        initUcounts?.let { add("init_ucounts" to it) }
        initGroups?.let { add("init_groups" to it) }
    }

    override fun apply(key: String, value: ULong): RouteConfig = when (key) {
        "timer_create_low" -> copy(timerCreateLow = value)
        "timer_site_offset" -> copy(timerSiteOffset = value)
        "timer_alloc_size" -> copy(timerAllocSize = value.toUIntChecked())
        "cred_req_size" -> copy(credReqSize = value.toUIntChecked())
        "cred_alloc_size" -> copy(credAllocSize = value.toUIntChecked())
        "task_alloc_size" -> copy(taskAllocSize = value.toUIntChecked())
        "copy_process_low" -> copy(copyProcessLow = value)
        "panic_on_warn" -> copy(panicOnWarn = value)
        "root_user" -> copy(rootUser = value)
        "init_user_ns" -> copy(initUserNs = value)
        "init_ucounts" -> copy(initUcounts = value)
        "init_groups" -> copy(initGroups = value)
        else -> this
    }

    companion object {
        val EMPTY = PosixTimerConfig()

        /** App validation/editor metadata; keep in sync with [entries]. */
        val Fields: List<RouteFieldSpec> = listOf(
            RouteFieldSpec("timer_create_low", true),
            RouteFieldSpec("timer_site_offset", true),
            RouteFieldSpec("timer_alloc_size", false),
            RouteFieldSpec("cred_req_size", false),
            RouteFieldSpec("cred_alloc_size", false),
            RouteFieldSpec("task_alloc_size", false),
            RouteFieldSpec("copy_process_low", true),
            RouteFieldSpec("panic_on_warn", true),
            RouteFieldSpec("root_user", true),
            RouteFieldSpec("init_user_ns", true),
            RouteFieldSpec("init_ucounts", true),
            RouteFieldSpec("init_groups", true),
        )

        fun from(value: (String) -> Long?): PosixTimerConfig = PosixTimerConfig(
            timerCreateLow = value("route.posix_timer_uaf.timer_create_low")?.toULong(),
            timerSiteOffset = value("route.posix_timer_uaf.timer_site_offset")?.toULong(),
            timerAllocSize = value("route.posix_timer_uaf.timer_alloc_size")?.toULong()?.toUIntChecked(),
            credReqSize = value("route.posix_timer_uaf.cred_req_size")?.toULong()?.toUIntChecked(),
            credAllocSize = value("route.posix_timer_uaf.cred_alloc_size")?.toULong()?.toUIntChecked(),
            taskAllocSize = value("route.posix_timer_uaf.task_alloc_size")?.toULong()?.toUIntChecked(),
            copyProcessLow = value("route.posix_timer_uaf.copy_process_low")?.toULong(),
            panicOnWarn = value("route.posix_timer_uaf.panic_on_warn")?.toULong(),
            rootUser = value("route.posix_timer_uaf.root_user")?.toULong(),
            initUserNs = value("route.posix_timer_uaf.init_user_ns")?.toULong(),
            initUcounts = value("route.posix_timer_uaf.init_ucounts")?.toULong(),
            initGroups = value("route.posix_timer_uaf.init_groups")?.toULong(),
        )
    }
}

private fun ULong.toUIntChecked(): UInt {
    require(this <= UInt.MAX_VALUE.toULong()) { "POSIX timer allocation size exceeds UInt range" }
    return toUInt()
}
