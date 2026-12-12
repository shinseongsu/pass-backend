// Quotes (04-시세.md): current price through ordered quote sources with fallback, Redis latest values.
// Port 8083. No MySQL (04 4장). Stage 7: REST current price, broker.quote → Redis → SSE → market.quote, freshness.
plugins {
    id("pass.spring-mvc-app")
    id("pass.integration-test")
}

dependencies {
    implementation(project(":libs:contracts"))
    implementation(project(":libs:support-internal-api"))
    implementation(project(":libs:support-kafka"))
    implementation("org.springframework.boot:spring-boot-starter-kafka")
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation("tools.jackson.module:jackson-module-kotlin")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    // The Redis client runs on Netty, which logs a misleading DNS warning on macOS without this.
    runtimeOnly("io.netty:netty-resolver-dns-native-macos::osx-aarch_64")
    runtimeOnly("io.netty:netty-resolver-dns-native-macos::osx-x86_64")
    testImplementation(testFixtures(project(":libs:contracts")))
    "integrationTestImplementation"("org.springframework.boot:spring-boot-testcontainers")
    "integrationTestImplementation"("org.testcontainers:testcontainers-kafka")
    "integrationTestImplementation"("org.testcontainers:testcontainers-junit-jupiter")
}
