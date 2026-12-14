package com.pass.support.logging

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.jupiter.api.io.TempDir
import org.springframework.boot.SpringApplication
import org.springframework.boot.logging.DeferredLogFactory
import org.springframework.boot.logging.DeferredLogs
import org.springframework.core.env.MapPropertySource
import org.springframework.core.env.StandardEnvironment

class PassEnvironmentPostProcessorTests {
    private val logs: DeferredLogFactory = DeferredLogs()

    private fun environment(vararg properties: Pair<String, Any>) = StandardEnvironment().apply {
        propertySources.addFirst(MapPropertySource("test", mapOf(*properties)))
    }

    private fun process(environment: StandardEnvironment) =
        PassEnvironmentPostProcessor(logs).postProcessEnvironment(environment, SpringApplication())

    @Test
    fun `only allow-listed names from the env file reach Spring`(@TempDir dir: Path) {
        val file = dir.resolve(".env")
        Files.writeString(file, "KIS_APP_KEY=test-key\nPASS_DB_TRADE_PASSWORD=test-password\n")
        val environment = environment("pass.env-file" to file.toString(), "pass.env.allowed[0]" to "KIS_APP_KEY")
        process(environment)
        assertEquals("test-key", environment.getProperty("KIS_APP_KEY"))
        assertNull(environment.getProperty("PASS_DB_TRADE_PASSWORD"))
    }

    @Test
    fun `missing file and disabled loading leave settings untouched but keep logging defaults`(@TempDir dir: Path) {
        val missing = environment("pass.env-file" to dir.resolve("absent.env").toString(), "pass.env.allowed[0]" to "KIS_APP_KEY")
        process(missing)
        assertNull(missing.getProperty("KIS_APP_KEY"))
        assertEquals("ecs", missing.getProperty("logging.structured.format.console"))
        val disabled = environment("pass.env.enabled" to "false")
        process(disabled)
        assertEquals(false, disabled.propertySources.contains(PassEnvironmentPostProcessor.DOTENV))
    }

    @Test
    fun `spans are exported only when the OTLP endpoint is set, from the env file too`(@TempDir dir: Path) {
        val none = environment("pass.env.enabled" to "false")
        process(none)
        assertEquals("false", none.getProperty("management.tracing.export.otlp.enabled"))
        assertNull(none.getProperty("management.opentelemetry.tracing.export.otlp.endpoint"))
        val file = dir.resolve(".env")
        Files.writeString(file, "PASS_OTLP_ENDPOINT=http://127.0.0.1:4318/v1/traces\n")
        val set = environment("pass.env-file" to file.toString())
        process(set)
        assertEquals("true", set.getProperty("management.tracing.export.otlp.enabled"))
        assertEquals("http://127.0.0.1:4318/v1/traces", set.getProperty("management.opentelemetry.tracing.export.otlp.endpoint"))
        // 15단계: logs follow the spans to the same collector, at its logs path; without an endpoint both stay off.
        assertEquals("http://127.0.0.1:4318/v1/logs", set.getProperty("management.opentelemetry.logging.export.otlp.endpoint"))
        assertEquals("false", none.getProperty("management.logging.export.otlp.enabled"))
    }

    @Test
    fun `backend root is found from a module folder`(@TempDir dir: Path) {
        Files.writeString(dir.resolve("settings.gradle.kts"), "")
        Files.writeString(dir.resolve("gradlew"), "")
        val module = Files.createDirectories(dir.resolve("apps/account-server"))
        assertEquals(dir.resolve(".env").toAbsolutePath().normalize(), EnvFileLocator.locate(null, module))
        assertEquals(dir.resolve("x.env").toAbsolutePath().normalize(), EnvFileLocator.locate(dir.resolve("x.env").toString(), module))
    }
}
