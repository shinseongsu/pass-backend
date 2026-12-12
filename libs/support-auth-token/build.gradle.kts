// Access-token format shared by auth-server (signs) and the gateway (verifies) (02-입구-인증-관리.md 6.2).
// JDK Ed25519 only, so the gateway does not need any crypto library.
plugins {
    id("pass.spring-library")
}

dependencies {
    api(project(":libs:contracts"))
    api("tools.jackson.core:jackson-databind")
    implementation("tools.jackson.module:jackson-module-kotlin")
    testImplementation("org.springframework.boot:spring-boot-starter-test")
}
