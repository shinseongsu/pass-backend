import org.gradle.api.Project
import org.gradle.api.artifacts.MinimalExternalModuleDependency
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.provider.Provider
import org.gradle.kotlin.dsl.getByType

// Precompiled script plugins cannot use the generated `libs` accessor, so read the shared catalog by name.
internal fun Project.catalogLibrary(alias: String): Provider<MinimalExternalModuleDependency> =
    extensions.getByType<VersionCatalogsExtension>().named("libs").findLibrary(alias)
        .orElseThrow { IllegalStateException("gradle/libs.versions.toml has no library '$alias'") }

internal fun Project.catalogVersion(alias: String): String =
    extensions.getByType<VersionCatalogsExtension>().named("libs").findVersion(alias)
        .orElseThrow { IllegalStateException("gradle/libs.versions.toml has no version '$alias'") }.requiredVersion
