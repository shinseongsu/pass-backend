// Formats shared between servers. No Spring here (01-공통-인프라.md 3.3).
plugins {
    id("pass.library")
}

dependencies {
    api(project(":libs:core-enum"))
    api(platform(libs.spring.boot.dependencies))
    api("com.fasterxml.jackson.core:jackson-annotations")
    testImplementation("tools.jackson.module:jackson-module-kotlin")
}

// AnalyticsLoadRulesTests reads the lake load rules kept outside this module (13단계).
tasks.test {
    inputs.file(rootProject.file("data/connect/analytics/iceberg-sink-events.json"))
    inputs.file(rootProject.file("infra/lake/tables.sh"))
    inputs.file(rootProject.file("infra/kafka/topics.yaml"))
}
