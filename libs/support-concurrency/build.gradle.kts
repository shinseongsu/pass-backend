// Virtual threads + Kotlin coroutines for every Spring MVC server (01-공통-인프라.md 3.6).
// Applied through the `pass.spring-mvc-app` convention plugin; the WebFlux gateway does not use it.
plugins {
    id("pass.spring-library")
}

dependencies {
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core")
    // MDCContext: carries MDC (traceId, userId) into coroutines.
    api("org.jetbrains.kotlinx:kotlinx-coroutines-slf4j")
    // PropagationContextElement (spring-core) restores the current Micrometer observation, so RestClient
    // calls made inside a coroutine still send the same `traceparent`.
    api("io.micrometer:context-propagation")
    implementation("org.springframework:spring-core")
    implementation("org.springframework.boot:spring-boot")
    testImplementation(project(":libs:support-logging"))
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc")
    testImplementation("org.springframework.boot:spring-boot-starter-actuator")
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-starter-restclient")
    testImplementation("tools.jackson.module:jackson-module-kotlin")
}
