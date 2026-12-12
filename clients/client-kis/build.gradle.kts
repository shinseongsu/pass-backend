// KIS protocol only: endpoints, TR IDs, token, transport, paging. Used by broker-kis-server alone (01-공통-인프라.md 3.3).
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
