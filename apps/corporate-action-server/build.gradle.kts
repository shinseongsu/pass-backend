// 권리 (07 D, 16단계): dividend and split schedules from DART (국내) and SEC EDGAR (미국), and putting them into the virtual
// accounts through broker-virtual's apply API (아키텍처 F-11, 09 4.2-2). Never touches another server's database and never
// sends orders. Events (`corporate-action.schedule`) go out through the outbox. Port 8092, schema `corporate_action`.
plugins {
    id("pass.spring-mvc-app")
    id("pass.jpa")
    id("pass.integration-test")
}

dependencies {
    implementation(project(":libs:contracts"))
    implementation(project(":libs:support-internal-api"))
    implementation(project(":libs:support-kafka"))
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("tools.jackson.module:jackson-module-kotlin")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    testImplementation(testFixtures(project(":libs:contracts")))
    "integrationTestImplementation"(testFixtures(project(":libs:contracts")))
    "integrationTestImplementation"("org.springframework.boot:spring-boot-testcontainers")
    "integrationTestImplementation"("org.testcontainers:testcontainers-mysql")
    "integrationTestImplementation"("org.testcontainers:testcontainers-junit-jupiter")
}
