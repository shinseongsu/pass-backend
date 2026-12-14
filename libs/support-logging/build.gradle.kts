plugins {
    id("pass.spring-library")
}

dependencies {
    api(project(":libs:core-enum"))
    api("org.springframework.boot:spring-boot")
    // Micrometer Tracing puts traceId/spanId into MDC and reads/writes W3C traceparent (01-공통-인프라.md 11.2).
    api("org.springframework.boot:spring-boot-micrometer-tracing-opentelemetry")
    api("io.micrometer:micrometer-tracing-bridge-otel")
    // Spans to Jaeger over OTLP/HTTP (10단계, 08 11.5), only when PASS_OTLP_ENDPOINT is set (PassEnvironmentPostProcessor).
    implementation("io.opentelemetry:opentelemetry-exporter-otlp")
    // 15단계: server logs over OTLP to the ClickStack collector, with the trace ID of the span they were written in (08 11.6).
    implementation(libs.opentelemetry.logback.appender)
    implementation("org.springframework.boot:spring-boot-autoconfigure")
    compileOnly("ch.qos.logback:logback-classic")
    implementation(libs.dotenv.java)
    testImplementation("org.springframework.boot:spring-boot-starter-test")
}
