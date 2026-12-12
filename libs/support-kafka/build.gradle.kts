// Events between servers (01-공통-인프라.md 3.4, 7·8장): the outbox writer, direct publishing (quotes, broker health),
// reading envelopes against the EventTypes register, and the DLQ. Spring Kafka is compileOnly: a server that talks to
// Kafka adds spring-boot-starter-kafka itself, so outbox-only servers (auth, instrument) do not open Kafka clients.
plugins {
    id("pass.spring-library")
}

dependencies {
    api(project(":libs:contracts"))
    api(project(":libs:support-logging"))
    api("org.springframework:spring-jdbc")
    implementation("org.springframework.boot:spring-boot-autoconfigure")
    implementation("tools.jackson.core:jackson-databind")
    compileOnly("org.springframework.kafka:spring-kafka")
    testImplementation("org.springframework.kafka:spring-kafka")
    testImplementation("tools.jackson.module:jackson-module-kotlin")
    testImplementation("org.springframework.boot:spring-boot-starter-test")
}
