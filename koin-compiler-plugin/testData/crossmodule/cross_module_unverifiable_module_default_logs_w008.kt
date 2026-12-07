// RUN_PIPELINE_TILL: BACKEND
// A default build (userLogs off) must still show KOIN-W008. `feature` is built like a plugin from
// before the completion marker, so the graph of MainApplication is not verified at all: without
// W008 the build is green and `Screen`'s missing dependency only fails at runtime.
//
// EXPECTED: KOIN-W008 for feature.FeatureModule, at WARNING with userLogs off (and no KOIN-D001).

// MODULE: data
// DISABLE_USER_LOGS
// FILE: data/Data.kt
package data

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single

@Single
class Repository

@Module
@ComponentScan("data")
class DataModule

// MODULE: feature(data)
// DISABLE_USER_LOGS
// OMIT_SCAN_COMPLETION_MARKERS
// FILE: feature/Feature.kt
package feature

import data.DataModule
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Module

@Module(includes = [DataModule::class])
@ComponentScan("feature")
class FeatureModule

// MODULE: app(feature, data)
// DISABLE_USER_LOGS
// FILE: app/App.kt
package app

import data.Repository
import feature.FeatureModule
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.KoinApplication
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single
import org.koin.plugin.module.dsl.startKoin

@Single
class Screen(val repository: Repository, val missing: Missing)

class Missing

@Module(includes = [FeatureModule::class])
@ComponentScan("app")
class AppModule

@KoinApplication(modules = [AppModule::class])
object MainApplication

fun main() {
    startKoin<MainApplication> {}
}

/* GENERATED_FIR_TAGS: classDeclaration, classReference, collectionLiteral, functionDeclaration, lambdaLiteral,
objectDeclaration, primaryConstructor, propertyDeclaration, stringLiteral */
