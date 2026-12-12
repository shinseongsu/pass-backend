// Upbit connection, public quotes only (06-증권사-연결.md 6-14). No key, no order, no withdrawal. Port 8096.
// The only server that talks to Upbit, so one place keeps Upbit's per-IP limits (10 per second per group).
plugins {
    id("pass.spring-mvc-app")
}

dependencies {
    implementation(project(":libs:contracts"))
    implementation(project(":libs:support-internal-api"))
    implementation(project(":clients:client-upbit"))
    // 19-d: realtime ticker → `broker.quote` (06 6-14, 04 7.1), sent straight to Kafka like broker-kis.
    implementation(project(":libs:support-kafka"))
    implementation("org.springframework.boot:spring-boot-starter-kafka")
    implementation("tools.jackson.module:jackson-module-kotlin")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    testImplementation(testFixtures(project(":libs:contracts")))
}
