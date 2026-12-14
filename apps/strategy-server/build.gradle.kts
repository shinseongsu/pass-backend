// Strategies per user (07 A, 11단계): price conditions, regular buys and rule strategies. Quotes from Kafka `market.quote`,
// orders only through trade's internal entry signed with the owner's user ID, into the owner's own virtual account.
// Never calls a broker. Port 8090, schema `strategy`.
plugins {
    id("pass.spring-mvc-app")
    id("pass.jpa")
    id("pass.integration-test")
}

dependencies {
    implementation(project(":libs:contracts"))
    implementation(project(":libs:support-internal-api"))
    implementation(project(":libs:support-kafka"))
    implementation("org.springframework.boot:spring-boot-starter-kafka")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("tools.jackson.module:jackson-module-kotlin")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    // 정기 매수 schedules (07 A9). Temporal server: `pnpm infra:up` (workflow profile). Plain SDK like instrument-server.
    implementation(libs.temporal.sdk)
    testImplementation(libs.temporal.testing)
    testImplementation(testFixtures(project(":libs:contracts")))
    "integrationTestImplementation"(testFixtures(project(":libs:contracts")))
    "integrationTestImplementation"("org.springframework.boot:spring-boot-testcontainers")
    "integrationTestImplementation"("org.testcontainers:testcontainers-mysql")
    "integrationTestImplementation"("org.testcontainers:testcontainers-junit-jupiter")
}
