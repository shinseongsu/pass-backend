// Toss Securities connection, read-only (06-증권사-연결.md 6-13). The only server holding the Toss key: one valid token
// per client, and re-issuing cancels the old one, so no other server may ask for tokens. Port 8095.
plugins {
    id("pass.spring-mvc-app")
}

dependencies {
    implementation(project(":libs:contracts"))
    implementation(project(":libs:support-internal-api"))
    implementation(project(":clients:client-toss"))
    implementation("tools.jackson.module:jackson-module-kotlin")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    testImplementation(testFixtures(project(":libs:contracts")))
}
