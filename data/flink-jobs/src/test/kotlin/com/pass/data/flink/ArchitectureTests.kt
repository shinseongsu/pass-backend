package com.pass.data.flink

import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import kotlin.test.Test

/**
 * The four layers of 08 3장 for the Flink jobs: domain is plain Kotlin (no Flink, Kafka or JSON library), infrastructure
 * does not know the jobs, and only presentation starts them.
 */
class ArchitectureTests {
    private val classes = ClassFileImporter().withImportOption(ImportOption.DoNotIncludeTests()).importPackages("com.pass.data.flink")

    @Test
    fun `domain knows no framework and no outer layer`() {
        noClasses().that().resideInAPackage("..flink.domain..")
            .should().dependOnClassesThat().resideInAnyPackage("org.apache.flink..", "org.apache.kafka..", "tools.jackson..",
                "..flink.application..", "..flink.infrastructure..", "..flink.presentation..")
            .check(classes)
    }

    @Test
    fun `infrastructure does not depend on the jobs and nothing depends on presentation`() {
        noClasses().that().resideInAPackage("..flink.infrastructure..")
            .should().dependOnClassesThat().resideInAnyPackage("..flink.application..", "..flink.presentation..").check(classes)
        noClasses().that().resideOutsideOfPackage("..flink.presentation..")
            .should().dependOnClassesThat().resideInAPackage("..flink.presentation..").check(classes)
    }

    @Test
    fun `the jobs never use the server modules`() {
        noClasses().should().dependOnClassesThat().resideInAnyPackage("com.pass.contracts..", "com.pass.support..", "org.springframework..")
            .check(classes)
    }
}
