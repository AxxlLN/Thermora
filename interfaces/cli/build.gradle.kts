plugins {
    kotlin("jvm") version "2.4.21"
    application
}

group = "com.thermora"

val cliVersion = providers.gradleProperty("thermora.cli.version")
val coreVersion = providers.gradleProperty("thermora.core.version")

version = cliVersion.get()

repositories {
    mavenCentral()
}

dependencies {
    implementation(project(":application:core"))
    implementation(project(":infrastructure:serialization"))

    implementation("com.fasterxml.jackson.core:jackson-core:2.22.3")

    testImplementation(kotlin("test"))
}

val generatedBuildMetadataDirectory =
    layout.buildDirectory.dir("generated/sources/buildMetadata/kotlin")

val generateBuildMetadata = tasks.register("generateBuildMetadata") {

    group = "build"
    description = "Generates Thermora CLI build version metadata"

    inputs.property("cliVersion", cliVersion)
    inputs.property("coreVersion", coreVersion)

    outputs.dir(generatedBuildMetadataDirectory)

    doLast {

        val versionPattern = Regex(
            """(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)(-[0-9A-Za-z-]+(\.[0-9A-Za-z-]+)*)?(\+[0-9A-Za-z-]+(\.[0-9A-Za-z-]+)*)?"""
        )

        val resolvedCliVersion = cliVersion.get()
        val resolvedCoreVersion = coreVersion.get()

        require(versionPattern.matches(resolvedCliVersion)) {
            "Invalid Thermora CLI build version"
        }

        require(versionPattern.matches(resolvedCoreVersion)) {
            "Invalid Thermora Core build version"
        }

        val outputFile = generatedBuildMetadataDirectory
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
}

kotlin {
    jvmToolchain(21)

    sourceSets {
        main {
            kotlin.srcDir(generatedBuildMetadataDirectory)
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