// RUN_PIPELINE_TILL: BACKEND
// The aggregator is its own Gradle module: it rebuilds FeatureModule from its hints and must see
// the same definitions FeatureModule registers. FeatureModule provides Clock (SystemClock binds it),
// so it does not register lib's provideClock(ticker): Clock. Ticker gets SystemClock: no cycle.
// EXPECTED: no diagnostic. A KOIN-D004 here would fail a build that runs fine.

// MODULE: lib
// FILE: lib/Lib.kt
package lib

import org.koin.core.annotation.Singleton

interface Clock

@Singleton
class Ticker(val clock: Clock)

@Singleton
fun provideClock(ticker: Ticker): Clock = object : Clock {}

// MODULE: feature(lib)
// FILE: feature/Feature.kt
package feature

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Configuration
import org.koin.core.annotation.Module
import org.koin.core.annotation.Singleton

@Singleton
class SystemClock : lib.Clock

@Module
@Configuration
@ComponentScan("lib", "feature")
class FeatureModule

// MODULE: app(feature, lib)
// FILE: app/App.kt
package app

import org.koin.core.annotation.KoinApplication
import org.koin.plugin.module.dsl.startKoin

@KoinApplication
object MainApplication

fun main() {
    startKoin<MainApplication> {}
}

/* GENERATED_FIR_TAGS: anonymousObjectExpression, classDeclaration, functionDeclaration, interfaceDeclaration,
lambdaLiteral, objectDeclaration, primaryConstructor, propertyDeclaration, stringLiteral */
