import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.TaskAction

// The single source of the module dependency table (docs/architecture/01-공통-인프라.md 3.3).
object ModuleRules {
    private const val CORE = ":libs:core-enum"
    private const val CONTRACTS = ":libs:contracts"
    private const val LOGGING = ":libs:support-logging"
    private val supports = setOf(LOGGING, ":libs:support-kafka", ":libs:support-internal-api", ":libs:support-persistence", ":libs:support-auth-token",
        ":libs:support-concurrency")
    private val allLibs = setOf(CORE, CONTRACTS) + supports

    fun allowed(module: String): Set<String> = when {
        module == CORE -> emptySet()
        module == CONTRACTS -> setOf(CORE)
        module == LOGGING -> setOf(CORE, CONTRACTS)
        module in supports -> allLibs - module
        module.startsWith(":clients:") -> setOf(CORE, LOGGING)
        module == ":apps:broker-kis-server" -> allLibs + ":clients:client-kis"
        module == ":apps:broker-kiwoom-server" -> allLibs + ":clients:client-kiwoom"
        module == ":apps:broker-toss-server" -> allLibs + ":clients:client-toss"
        module == ":apps:broker-upbit-server" -> allLibs + ":clients:client-upbit"
        module == ":apps:broker-bithumb-server" -> allLibs + ":clients:client-bithumb"
        module.startsWith(":apps:") -> allLibs
        module.startsWith(":data:") -> setOf(CORE, CONTRACTS)
        else -> emptySet()
    }

    fun violations(module: String, dependencies: Set<String>): Set<String> =
        dependencies - module - allowed(module)
}

abstract class VerifyModuleDependencies : DefaultTask() {
    @get:Input abstract val modulePath: Property<String>
    @get:Input abstract val projectDependencies: SetProperty<String>

    @TaskAction
    fun verify() {
        val module = modulePath.get()
        val violations = ModuleRules.violations(module, projectDependencies.get())
        if (violations.isNotEmpty()) {
            throw GradleException(
                "$module may not depend on ${violations.sorted()}. " +
                    "Allowed: ${ModuleRules.allowed(module).sorted()} (docs/architecture/01-공통-인프라.md 3.3)",
            )
        }
    }
}
