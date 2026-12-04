package org.lsposed.lsprivilege.data

import java.io.File

/** Owns the names and cleanup of files created for one exploit run. */
internal object RunArtifacts {
    const val ShizukuWorkDir = "/data/local/tmp/lsprivilege"

    private val homePrefixes = listOf(".lsprivilege", "lsprivilege-ksu-")

    /** Removes a Shizuku work directory; returns false when it could not be removed. */
    fun cleanupWorkDir(directory: File): Boolean =
        !directory.exists() || directory.deleteRecursively()

    /** Removes the direct-run dotfiles, leaving app preferences and profiles intact. */
    fun cleanupHome(directory: File): Boolean {
        var ok = true
        directory.listFiles()?.forEach { file ->
            if (homePrefixes.any(file.name::startsWith)) {
                ok = file.deleteRecursively() && ok
            }
        }
        return ok
    }
}
