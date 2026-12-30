plugins {
    kotlin("multiplatform")
    id("io.insert-koin.compiler.plugin")
}

kotlin {
    jvmToolchain(17)

    iosArm64()

    sourceSets {
        val commonMain by getting {
            dependencies {
                implementation("io.insert-koin:koin-core:4.2.2")
                implementation("io.insert-koin:koin-annotations:4.2.2")
            }
        }
        // No dependsOn(commonMain), on purpose: the iosArm64 compilation has two root source sets.
        val iosMain by creating {
            dependencies {
                implementation("io.insert-koin:koin-core:4.2.2")
                implementation("io.insert-koin:koin-annotations:4.2.2")
            }
        }
        val iosArm64Main by getting { dependsOn(iosMain) }
    }
}
