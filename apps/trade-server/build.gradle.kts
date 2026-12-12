// Orders (05-매매-주문-한도.md): state machine, trade → risk → broker-virtual, trade.order-event (outbox), broker.execution.
// Port 8084, schema `trade`. No Redis (05 5장). Orders go to virtual accounts only (05 0장).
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
    testImplementation(testFixtures(project(":libs:contracts")))
    "integrationTestImplementation"(testFixtures(project(":libs:contracts")))
    "integrationTestImplementation"("org.springframework.boot:spring-boot-testcontainers")
    "integrationTestImplementation"("org.testcontainers:testcontainers-mysql")
    "integrationTestImplementation"("org.testcontainers:testcontainers-junit-jupiter")
}
