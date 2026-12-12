// Toss Securities Open API protocol only (06-증권사-연결.md 6-13): allowed read paths, token, transport.
// Used by broker-toss-server alone. Read-only by the user's rule: no order endpoint exists here.
plugins {
    id("pass.spring-library")
}

dependencies {
    api(project(":libs:core-enum"))
    implementation(project(":libs:support-logging"))
    api("org.springframework:spring-web")
    api("tools.jackson.core:jackson-databind")
    testImplementation("org.springframework.boot:spring-boot-starter-test")
}
