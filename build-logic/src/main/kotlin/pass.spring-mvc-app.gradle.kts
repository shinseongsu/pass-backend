// Every Spring Web (MVC) server: virtual threads + Kotlin coroutines by default (사용자 결정 2026-12-09,
// 01-공통-인프라.md 3.6). The gateway stays on WebFlux and uses `pass.spring-app` directly.
plugins {
    id("pass.spring-app")
}

dependencies {
    "implementation"("org.springframework.boot:spring-boot-starter-webmvc")
    "implementation"(project(":libs:support-concurrency"))
}
