// Operators' API (02-입구-인증-관리.md 6.3, 12단계): the admin screen calls /admin/v1 through the gateway (operator token
// only); admin-server writes two insert-only, hash-chained audit lines per action and calls each server's admin API.
// It never changes another server's database and never sends orders. Port 8091, schema `admin`.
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
