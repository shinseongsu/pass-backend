// The only server that talks to KIS and holds KIS keys (서버구성_아키텍처.md 6장, 06-증권사-연결.md).
plugins {
    id("pass.spring-mvc-app")
}

dependencies {
    implementation(project(":libs:contracts"))
    implementation(project(":libs:support-internal-api"))
    implementation(project(":clients:client-kis"))
    implementation(project(":libs:support-kafka"))
    implementation("org.springframework.boot:spring-boot-starter-kafka")
    implementation("tools.jackson.module:jackson-module-kotlin")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    testImplementation(testFixtures(project(":libs:contracts")))
}
