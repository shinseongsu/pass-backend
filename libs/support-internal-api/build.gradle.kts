plugins {
    id("pass.spring-library")
}

dependencies {
    api(project(":libs:contracts"))
    api(project(":libs:support-logging"))
    api("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-autoconfigure")
    compileOnly("org.springframework.boot:spring-boot-starter-webmvc")
    compileOnly("io.micrometer:micrometer-core")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc")
    testImplementation("io.micrometer:micrometer-core")
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("tools.jackson.module:jackson-module-kotlin")
}

// 업무 계층 허용표 검사 (C-12) reads every app's application.yaml.
tasks.named<Test>("test") {
    val apps = rootProject.layout.projectDirectory.dir("apps")
    systemProperty("pass.apps-dir", apps.asFile.absolutePath)
    inputs.files(fileTree(apps) { include("*/src/main/resources/application.yaml") }).withPropertyName("appConfigs")
}
