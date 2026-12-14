// Real-time jobs (15단계, 08 7.3): market-bar-1m, today-pnl, broker-quality, pipeline-latency, anomaly.
// Main code depends on no project module (it runs on Java 21); the tests check the formats against libs/contracts.
plugins {
    id("pass.flink-job")
}

dependencies {
    "flinkProvided"(libs.flink.streaming.java)
    "flinkProvided"(libs.flink.clients)
    // In flink-dist on the cluster (checked in the 2.3.1 image), so not bundled.
    "flinkProvided"(libs.flink.connector.base)
    implementation(platform(libs.spring.boot.dependencies))
    implementation(libs.flink.connector.kafka) {
        exclude(group = "org.apache.flink", module = "flink-streaming-java")
        exclude(group = "org.apache.flink", module = "flink-connector-base")
    }
    implementation("org.apache.kafka:kafka-clients")
    implementation("tools.jackson.core:jackson-databind")
    implementation("org.jetbrains.kotlin:kotlin-stdlib")

    testImplementation(project(":libs:contracts"))
    testImplementation(testFixtures(project(":libs:contracts")))
    testImplementation("tools.jackson.module:jackson-module-kotlin")
    testImplementation(libs.archunit.junit5)
}
