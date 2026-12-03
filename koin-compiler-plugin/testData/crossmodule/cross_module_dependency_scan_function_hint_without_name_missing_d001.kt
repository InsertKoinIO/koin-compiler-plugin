// RUN_PIPELINE_TILL: BACKEND
// lib carries a hint from a plugin before 1.2.4, which doesn't name the function. feature scans lib
// but can't register it, so app, validating FeatureModule, must not count it as provided.
//
// `lib/LegacyHint.kt` is what such a library carries for `@Singleton fun provideClock(): Clock`.
//
// EXPECTED: KOIN-D001 for lib.Clock, required by app.Ticker.

// MODULE: lib
// FILE: lib/Clock.kt
package lib

interface Clock

fun provideClock(): Clock = object : Clock {}

// FILE: lib/LegacyHint.kt
package org.koin.plugin.hints

@Deprecated("Koin compiler plugin internal hint function", level = DeprecationLevel.HIDDEN)
fun definition_function_single(contributed: lib.Clock) {}

// MODULE: feature(lib)
// FILE: feature/Feature.kt
package feature

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Module

@Module
@ComponentScan("lib")
class FeatureModule

// MODULE: app(feature, lib)
// FILE: app/App.kt
package app

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.KoinApplication
import org.koin.core.annotation.Module
import org.koin.core.annotation.Singleton
import org.koin.plugin.module.dsl.startKoin

@Singleton
class Ticker(val clock: lib.Clock)

@Module
@ComponentScan("app")
class AppModule

@KoinApplication(modules = [AppModule::class, feature.FeatureModule::class])
object MyApp

fun main() {
    startKoin<MyApp> {}
}

/* GENERATED_FIR_TAGS: anonymousObjectExpression, classDeclaration, classReference, collectionLiteral,
functionDeclaration, interfaceDeclaration, lambdaLiteral, objectDeclaration, primaryConstructor, propertyDeclaration,
stringLiteral */
