plugins {
    kotlin("multiplatform")
    id("io.insert-koin.compiler.plugin")
}

kotlin {
    jvmToolchain(17)

    jvm()
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs {
        nodejs()
        binaries.executable()
    }
    iosArm64 {
        binaries.framework { baseName = "ReproApp" }
    }

    sourceSets {
        val commonMain by getting {
            dependencies {
                implementation("io.insert-koin:koin-core:4.2.2")
                implementation("io.insert-koin:koin-annotations:4.2.2")
                implementation(project(":lib-config"))
                implementation(project(":lib-plain"))
                implementation(project(":lib-dsl"))
            }
        }
    }
}

// -PscopeFalsify=true adds a definition that needs what `@Scope` alone does not define: every target MUST report it.
if (providers.gradleProperty("scopeFalsify").orNull == "true") {
    kotlin.sourceSets.getByName("commonMain").kotlin.srcDir("src/scopeFalsify/kotlin")
}

// -PscopeImplicit=true adds a definition that needs a `@Scope`-only function with an implicit return type.
if (providers.gradleProperty("scopeImplicit").orNull == "true") {
    kotlin.sourceSets.getByName("commonMain").kotlin.srcDir("src/scopeImplicit/kotlin")
}
