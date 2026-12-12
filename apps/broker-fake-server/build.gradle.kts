// Development and test only. Never deployed (서버구성_아키텍처.md 16장).
plugins {
    id("pass.spring-mvc-app")
}

dependencies {
    implementation("tools.jackson.module:jackson-module-kotlin")
    // Imitates the KIS realtime WebSocket (06-증권사-연결.md 12-1).
    implementation("org.springframework.boot:spring-boot-starter-websocket")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
}
