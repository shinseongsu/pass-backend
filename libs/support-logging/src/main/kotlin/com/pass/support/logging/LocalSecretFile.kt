package com.pass.support.logging

import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions

/**
 * Local-only generated secrets in `backend/.pass/` (git-ignored), used when the real environment variable is not set.
 * Lets local development run without new .env values; deployments always set the variable.
 */
object LocalSecretFile {
    /** Reads `backend/.pass/<name>`, creating it with [generate] first. Null when the backend folder is not found. */
    fun readOrCreate(name: String, generate: () -> String, start: Path = Path.of(System.getProperty("user.dir"))): String? {
        val root = EnvFileLocator.backendRoot(start) ?: return null
        val file = root.resolve(".pass").resolve(name)
        if (!Files.exists(file)) create(file, generate())
        return Files.readString(file).trim()
    }

    // Written to a temporary file first and linked into place, so two servers starting together agree on one value.
    private fun create(file: Path, value: String) {
        Files.createDirectories(file.parent)
        val temp = Files.createTempFile(file.parent, "secret", ".tmp")
        try {
            runCatching { Files.setPosixFilePermissions(temp, PosixFilePermissions.fromString("rw-------")) }
            Files.writeString(temp, value)
            try {
                Files.createLink(file, temp)
            } catch (_: FileAlreadyExistsException) {
                // Another server created it first; use theirs.
            }
        } finally {
            Files.deleteIfExists(temp)
        }
    }
}
