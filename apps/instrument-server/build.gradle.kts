// Reference data: instruments, tick and price-limit rules, calendar and sessions, exchange rates
// (03-조회-계좌-종목.md). Port 8087, schema `instrument`, search in Elasticsearch, events via the outbox.
plugins {
    id("pass.spring-mvc-app")
    id("pass.jpa")
    id("pass.integration-test")
}

dependencies {
    implementation(project(":libs:contracts"))
    implementation(project(":libs:support-internal-api"))
    implementation(project(":libs:support-kafka"))
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("tools.jackson.module:jackson-module-kotlin")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    // Pre-market preparation workflow (03 9.1). Temporal server: `pnpm infra:up` (workflow profile).
    implementation(libs.temporal.sdk)
    testImplementation(libs.temporal.testing)
    // The Redis client runs on Netty, which logs a misleading DNS warning on macOS without this.
    runtimeOnly("io.netty:netty-resolver-dns-native-macos::osx-aarch_64")
    runtimeOnly("io.netty:netty-resolver-dns-native-macos::osx-x86_64")
    "integrationTestImplementation"(testFixtures(project(":libs:contracts")))
    "integrationTestImplementation"("org.springframework.boot:spring-boot-testcontainers")
    "integrationTestImplementation"("org.testcontainers:testcontainers-mysql")
    "integrationTestImplementation"("org.testcontainers:testcontainers-elasticsearch")
    "integrationTestImplementation"("org.testcontainers:testcontainers-junit-jupiter")
}
