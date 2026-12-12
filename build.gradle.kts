// Each module applies a convention plugin from build-logic (pass.library, pass.spring-library, pass.spring-app).
plugins {
    `jvm-toolchains`
}

group = "com.pass"
version = "0.0.1-SNAPSHOT"

subprojects {
    group = rootProject.group
    version = rootProject.version
}

// scripts/dev.mjs runs the server jars with the same Java the build uses (the shell's `java` may be older).
val javaLauncher = javaToolchains.launcherFor {
    languageVersion = JavaLanguageVersion.of(libs.versions.java.get())
}
tasks.register("printJavaLauncher") {
    description = "Prints the java executable of the project toolchain."
    val path = javaLauncher.map { it.executablePath.asFile.absolutePath }
    doLast { println(path.get()) }
}
