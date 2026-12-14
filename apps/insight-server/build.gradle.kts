// 정보 (07 C, 17단계): filings from DART (국내) and SEC EDGAR (미국) for the listed stocks of instrument-server, kept in
// MongoDB (원문), searched in Elasticsearch (BM25, no vectors), related in Neo4j (stock ↔ company ↔ filing ↔ sector,
// 권리 일정 from `corporate-action.schedule`), ranked by filing counts. No AI (요약·임베딩 보류, 사용자 결정). Never in the
// order path. Port 8093, schema `insight`.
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
    implementation("org.springframework.boot:spring-boot-starter-data-mongodb")
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation("org.neo4j.driver:neo4j-java-driver")
    implementation("tools.jackson.module:jackson-module-kotlin")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    // The Redis client runs on Netty, which logs a misleading DNS warning on macOS without this.
    runtimeOnly("io.netty:netty-resolver-dns-native-macos::osx-aarch_64")
    runtimeOnly("io.netty:netty-resolver-dns-native-macos::osx-x86_64")
    testImplementation(testFixtures(project(":libs:contracts")))
    "integrationTestImplementation"(testFixtures(project(":libs:contracts")))
    "integrationTestImplementation"("org.springframework.boot:spring-boot-testcontainers")
    "integrationTestImplementation"("org.testcontainers:testcontainers-mysql")
    "integrationTestImplementation"("org.testcontainers:testcontainers-mongodb")
    "integrationTestImplementation"("org.testcontainers:testcontainers-neo4j")
    "integrationTestImplementation"("org.testcontainers:testcontainers-junit-jupiter")
}
