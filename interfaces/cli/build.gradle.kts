plugins {
    kotlin("jvm") version "2.4.21"
    application
}

group = "com.thermora"

val cliVersionProperty = providers.gradleProperty("thermora.cli.version")
val coreVersionProperty = providers.gradleProperty("thermora.core.version")

version = cliVersionProperty.get()

repositories {
    mavenCentral()
}

dependencies {
    implementation(project(":application:core"))
    implementation(project(":infrastructure:serialization"))

    implementation("com.fasterxml.jackson.core:jackson-core:2.22.3")

    testImplementation(kotlin("test"))
}

abstract class GenerateBuildMetadata : DefaultTask() {

    @get:Input
    abstract val cliVersion: Property<String>

    @get:Input
    abstract val coreVersion: Property<String>

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val resolvedCliVersion = cliVersion.get()
        val resolvedCoreVersion = coreVersion.get()

        require(isSemanticVersion(resolvedCliVersion)) {
            "Invalid Thermora CLI build version"
        }

        require(isSemanticVersion(resolvedCoreVersion)) {
            "Invalid Thermora Core build version"
        }

        val outputFile = outputDirectory
            .get()
            .file("com/thermora/cli/version/GeneratedBuildMetadata.kt")
            .asFile

        outputFile.parentFile.mkdirs()

        outputFile.writeText(
            """
            package com.thermora.cli.version

            /**
             * Generated build metadata.
             *
             * Do not edit manually.
             */
            internal object GeneratedBuildMetadata {

                const val CLI_VERSION: String = "$resolvedCliVersion"

                const val CORE_VERSION: String = "$resolvedCoreVersion"
            }
            """.trimIndent() + "\n",
            Charsets.UTF_8
        )
    }

    private fun isSemanticVersion(value: String): Boolean {
        val number = """(?:0|[1-9][0-9]*+)"""
        val identifiers = """[0-9A-Za-z-]++(?:\.[0-9A-Za-z-]++)*+"""
        val pattern = Regex("""$number\.$number\.$number(?:-($identifiers))?(?:\+$identifiers)?""")
        val match = pattern.matchEntire(value) ?: return false
        val prerelease = match.groups[1]?.value ?: return true

        return prerelease.splitToSequence('.').none { identifier ->
            identifier.length > 1 && identifier.startsWith('0') &&
                identifier.all { it in '0'..'9' }
        }
    }
}

val generateBuildMetadata = tasks.register<GenerateBuildMetadata>("generateBuildMetadata") {
    group = "build"
    description = "Generates Thermora CLI build version metadata"

    cliVersion.set(cliVersionProperty)
    coreVersion.set(coreVersionProperty)
    outputDirectory.set(layout.buildDirectory.dir("generated/sources/buildMetadata/kotlin"))
}

kotlin {
    jvmToolchain(21)

    sourceSets {
        main {
            kotlin.srcDir(generateBuildMetadata.flatMap { it.outputDirectory })
        }
    }
}

tasks.named("compileKotlin") {
    dependsOn(generateBuildMetadata)
}

application {
    mainClass.set("com.thermora.cli.MainKt")
    applicationName = "thermora"
}

tasks.test {
    useJUnitPlatform()
}

sourceSets {
    named("test") {
        resources.srcDir(
            rootProject.layout.projectDirectory.dir(
                "infrastructure/serialization/src/test/resources"
            )
        )
    }
}
