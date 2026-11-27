package com.ghostlock.plugin.api.v2

@MustBeDocumented
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.CLASS)
annotation class GhostLockOperationSurface(
    val localId: String,
    val displayNameKey: String,
)

@MustBeDocumented
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.FUNCTION)
annotation class GhostLockOperation(
    val localId: String,
    val displayNameKey: String,
    val domains: Array<ExecutionDomain>,
)
