// Account screens (03): the signed-in user's virtual accounts. 9단계: a per-user copy in Vitess (keyspace `account`,
// vindex user_id) built from trade.order-event and broker.execution, read through `pass.account.read-mode`.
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
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation("tools.jackson.module:jackson-module-kotlin")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    // The Redis client runs on Netty, which logs a misleading DNS warning on macOS without this.
    runtimeOnly("io.netty:netty-resolver-dns-native-macos::osx-aarch_64")
    runtimeOnly("io.netty:netty-resolver-dns-native-macos::osx-x86_64")
    testImplementation(testFixtures(project(":libs:contracts")))
    "integrationTestImplementation"(testFixtures(project(":libs:contracts")))
    "integrationTestImplementation"("org.springframework.boot:spring-boot-testcontainers")
    "integrationTestImplementation"("org.testcontainers:testcontainers-junit-jupiter")
}
