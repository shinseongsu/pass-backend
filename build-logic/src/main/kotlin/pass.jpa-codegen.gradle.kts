// JPA entity support for Kotlin (no-arg/open classes) + QueryDSL Q-class generation with KSP.
plugins {
    id("org.jetbrains.kotlin.plugin.jpa")
    id("com.google.devtools.ksp")
}

dependencies {
    "ksp"(catalogLibrary("querydsl-ksp-codegen"))
}
