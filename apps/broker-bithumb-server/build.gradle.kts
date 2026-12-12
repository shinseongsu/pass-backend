// Bithumb connection, public quotes only (06-증권사-연결.md 6-14). No key, no order, no withdrawal. Port 8097.
// The only server that talks to Bithumb, so one place keeps Bithumb's per-IP limits (150 per second per category).
plugins {
    id("pass.spring-mvc-app")
}

dependencies {
    implementation(project(":libs:contracts"))
    implementation(project(":libs:support-internal-api"))
    implementation(project(":clients:client-bithumb"))
    implementation("tools.jackson.module:jackson-module-kotlin")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    testImplementation(testFixtures(project(":libs:contracts")))
}
