// For servers that own a MySQL schema: JPA + Flyway + QueryDSL (OpenFeign fork) via libs/support-persistence.
// JPA is the default; QueryDSL is for the harder queries only (서버구성_아키텍처.md 20장).
plugins {
    id("pass.jpa-codegen")
}

dependencies {
    "implementation"(project(":libs:support-persistence"))
}
