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
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries {
            // #146: owner + relayer exported, so the linker binds both KLIBs' declarations.
            framework("Relay") {
                baseName = "RelayKit"
                export(project(":lib-export-core"))
                export(project(":lib-export-feature"))
            }
            // #149: two libraries exported, each declaring the same callsite, dsl_single, dsl_factory and
            // definition_function_ hint shapes, one of them from iosMain.
            framework("Dsl") {
                baseName = "DslKit"
                export(project(":lib-export-dsl-a"))
                export(project(":lib-export-dsl-b"))
            }
        }
    }

    sourceSets {
        val commonMain by getting {
            dependencies {
                implementation("io.insert-koin:koin-core:4.2.2")
                implementation("io.insert-koin:koin-annotations:4.2.2")
                api(project(":lib-export-core"))
                api(project(":lib-export-feature"))
                api(project(":lib-export-dsl-a"))
                api(project(":lib-export-dsl-b"))
            }
        }
    }
}
