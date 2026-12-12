// The single entrance (8080): trace ID, header cleanup, Origin check, login check, rate limit, routing (02-입구-인증-관리.md 6.1).
// Spring Cloud Gateway on WebFlux so long-lived SSE connections do not hold threads.
plugins {
    id("pass.spring-app")
}

dependencies {
    implementation(platform(libs.spring.cloud.dependencies))
    implementation(project(":libs:contracts"))
    implementation(project(":libs:support-internal-api"))
    implementation(project(":libs:support-auth-token"))
    implementation("org.springframework.cloud:spring-cloud-starter-gateway-server-webflux")
    implementation("org.springframework.boot:spring-boot-starter-data-redis-reactive")
    implementation("tools.jackson.module:jackson-module-kotlin")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    implementation("io.projectreactor.kotlin:reactor-kotlin-extensions")
    // Netty's native DNS resolver for macOS; without it Netty logs a misleading ERROR at start-up. Unused elsewhere.
    runtimeOnly("io.netty:netty-resolver-dns-native-macos::osx-aarch_64")
    runtimeOnly("io.netty:netty-resolver-dns-native-macos::osx-x86_64")
    testImplementation("io.projectreactor:reactor-test")
}
