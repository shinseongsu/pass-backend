import org.springframework.boot.gradle.tasks.bundling.BootJar
import org.springframework.boot.gradle.tasks.run.BootRun

plugins {
    id("pass.kotlin-base")
    id("org.jetbrains.kotlin.plugin.spring")
    id("org.springframework.boot")
}

dependencies {
    implementation(platform(catalogLibrary("spring-boot-dependencies")))
    implementation(project(":libs:core-enum"))
    implementation(project(":libs:support-logging"))
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    runtimeOnly("io.micrometer:micrometer-registry-prometheus")
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation(catalogLibrary("archunit-junit5"))
}

// Run from backend/ so every server finds backend/.env the same way (01-공통-인프라.md 3.2).
// A fixed jar name, so scripts/dev.mjs and deployment commands do not depend on the version string.
tasks.named<BootJar>("bootJar") {
    archiveFileName = "${project.name}.jar"
    // Java 25 warns (and will later refuse) when a library loads native code without this opt-in.
    // Netty loads its macOS DNS resolver this way in the gateway and auth-server (Redis client).
    manifest { attributes("Enable-Native-Access" to "ALL-UNNAMED") }
}

// bootRun is for local development, so it uses the `local` profile unless SPRING_PROFILES_ACTIVE says otherwise.
val activeProfiles = providers.environmentVariable("SPRING_PROFILES_ACTIVE").orElse("local")
tasks.named<BootRun>("bootRun") {
    workingDir = rootProject.projectDir
    systemProperty("spring.profiles.active", activeProfiles.get())
}

val generateArchitectureTest = tasks.register<GenerateArchitectureTest>("generateArchitectureTest") {
    outputDirectory = layout.buildDirectory.dir("generated/architecture-test/kotlin")
}

kotlin {
    sourceSets.named("test") {
        kotlin.srcDir(generateArchitectureTest)
    }
}
