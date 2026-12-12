package com.pass.support.logging

import java.nio.file.Files
import java.nio.file.Path

// Finds backend/.env by absolute path, whichever module folder the server was started from.
object EnvFileLocator {
    fun locate(explicit: String?, start: Path): Path? {
        if (!explicit.isNullOrBlank()) return Path.of(explicit).toAbsolutePath().normalize()
        return backendRoot(start)?.resolve(".env")
    }

    /** The folder holding settings.gradle.kts and gradlew, searched upwards from [start]. */
    fun backendRoot(start: Path): Path? {
        var dir: Path? = start.toAbsolutePath().normalize()
        while (dir != null) {
            if (isBackendRoot(dir)) return dir
            dir = dir.parent
        }
        return null
    }

    private fun isBackendRoot(dir: Path): Boolean =
        Files.isRegularFile(dir.resolve("settings.gradle.kts")) && Files.isRegularFile(dir.resolve("gradlew"))
}
