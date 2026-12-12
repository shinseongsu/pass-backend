// `integrationTest`: tests that need Docker (Testcontainers). `./gradlew test` and `check` stay Docker-free
// (01-공통-인프라.md 3.2); run these with `./gradlew integrationTest`.
plugins {
    id("pass.kotlin-base")
}

val sourceSets = the<SourceSetContainer>()
val integrationTest = sourceSets.create("integrationTest") {
    compileClasspath += sourceSets["main"].output + sourceSets["test"].output
    runtimeClasspath += sourceSets["main"].output + sourceSets["test"].output
}

configurations[integrationTest.implementationConfigurationName].extendsFrom(configurations["testImplementation"])
configurations[integrationTest.runtimeOnlyConfigurationName].extendsFrom(configurations["testRuntimeOnly"])

val offlineHosts = rootProject.layout.projectDirectory.file("gradle/test-hosts")
tasks.register<Test>("integrationTest") {
    description = "Runs tests that start real infrastructure in Docker."
    group = "verification"
    testClassesDirs = integrationTest.output.classesDirs
    classpath = integrationTest.runtimeClasspath
    useJUnitPlatform()
    systemProperty("jdk.net.hosts.file", offlineHosts.asFile.absolutePath)
    // Lets tests reuse infra files (e.g. infra/mysql/my.cnf) so test containers match local compose.
    systemProperty("pass.root-dir", rootProject.projectDir.absolutePath)
    // Run in a non-UTC zone on purpose: stored times must still be UTC.
    systemProperty("user.timezone", "Asia/Seoul")
    shouldRunAfter(tasks.named("test"))
}
