import org.gradle.api.artifacts.ProjectDependency

plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(catalogVersion("java"))
    }
}

kotlin {
    compilerOptions {
        freeCompilerArgs.add("-Xjsr305=strict")
    }
}

dependencies {
    testImplementation(platform(catalogLibrary("spring-boot-dependencies")))
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit5")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    // Security floors for libraries pulled in by others (kafka-clients → lz4-java, snappy-java; 보안 점검 S-14).
    // A constraint only raises a version that is already in the graph; it adds nothing where Kafka is not used.
    constraints {
        implementation(catalogLibrary("lz4-java")) { because("GHSA-mcr4-qmvw-px4g and others: fixed in 1.11.4") }
        implementation(catalogLibrary("snappy-java")) { because("GHSA-gwq9-9ffj-mvrv, GHSA-q233-g92q-qxp6: fixed in 1.1.10.9") }
    }
}

// Tests resolve host names only from this file, so no automated test can reach a real broker server.
val offlineHosts = rootProject.layout.projectDirectory.file("gradle/test-hosts")
tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    systemProperty("jdk.net.hosts.file", offlineHosts.asFile.absolutePath)
}

val verifyModuleDependencies = tasks.register<VerifyModuleDependencies>("verifyModuleDependencies") {
    group = "verification"
    description = "Fails when a module depends on a project outside docs/architecture/01-공통-인프라.md 3.3."
    modulePath = project.path
    projectDependencies = provider {
        configurations.flatMap { configuration ->
            configuration.dependencies.withType<ProjectDependency>().map { it.path }
        }.toSet()
    }
}

tasks.named("check") {
    dependsOn(verifyModuleDependencies)
}
