import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

// Flink jobs (01-공통-인프라.md 3.2, 08 3장): no Spring, one jar with every dependency the cluster does not have.
// The main code is compiled for Java 21 because the official Flink image runs Java 21; the tests keep the project
// toolchain (Java 25) so they can read libs/contracts (built for 25) and check the event formats against it.
plugins {
    id("pass.kotlin-base")
}

val flinkRelease = 21

tasks.named<KotlinCompile>("compileKotlin") {
    compilerOptions {
        jvmTarget = JvmTarget.fromTarget(flinkRelease.toString())
        freeCompilerArgs.add("-Xjdk-release=$flinkRelease")
    }
}
tasks.named<JavaCompile>("compileJava") {
    options.release = flinkRelease
}

// The cluster provides Flink itself (`flinkProvided`, compile only); everything else goes into flink-jobs-all.jar.
val flinkProvided = configurations.create("flinkProvided")
configurations.named("compileOnly") { extendsFrom(flinkProvided) }
configurations.named("testImplementation") { extendsFrom(flinkProvided) }

val fatJar = tasks.register<Jar>("fatJar") {
    group = "build"
    description = "Builds build/libs/flink-jobs-all.jar for `flink run` (infra/rt/flink-submit.sh)."
    archiveFileName = "flink-jobs-all.jar"
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    from(sourceSets["main"].output)
    val runtime = configurations.named("runtimeClasspath")
    dependsOn(runtime)
    from(runtime.map { classpath -> classpath.map { if (it.isDirectory) it else zipTree(it) } }) {
        // Logging comes from the cluster (its own slf4j and Log4j); signatures of merged jars no longer match.
        exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "META-INF/versions/2*/**", "module-info.class", "org/slf4j/**")
    }
}
tasks.named("assemble") { dependsOn(fatJar) }
