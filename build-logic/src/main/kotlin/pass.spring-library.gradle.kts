plugins {
    id("pass.library")
}

dependencies {
    api(platform(catalogLibrary("spring-boot-dependencies")))
    // Spring creates Kotlin classes (auto-configurations, post-processors) through kotlin-reflect.
    "runtimeOnly"("org.jetbrains.kotlin:kotlin-reflect")
}
