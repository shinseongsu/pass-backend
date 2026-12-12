// Shared JPA/Flyway/QueryDSL setup for servers that own a MySQL schema (apply `pass.jpa` in the server).
plugins {
    id("pass.spring-library")
    id("pass.integration-test")
    id("pass.jpa-codegen")
}

dependencies {
    api(project(":libs:core-enum"))
    api("org.springframework.boot:spring-boot-starter-data-jpa")
    api("org.springframework.boot:spring-boot-starter-flyway")
    api(libs.querydsl.jpa)
    runtimeOnly("org.flywaydb:flyway-mysql")
    runtimeOnly("com.mysql:mysql-connector-j")
    implementation("org.springframework.boot:spring-boot-autoconfigure")
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    "integrationTestImplementation"("org.springframework.boot:spring-boot-testcontainers")
    "integrationTestImplementation"("org.testcontainers:testcontainers-mysql")
    "integrationTestImplementation"("org.testcontainers:testcontainers-junit-jupiter")
    "kspIntegrationTest"(libs.querydsl.ksp.codegen)
}
