// RUN_PIPELINE_TILL: BACKEND
// The aggregator is its own Gradle module: it rebuilds FeatureModule from its hints and must see
// the same definitions FeatureModule registers. FeatureModule provides Clock (SystemClock binds it),
// so it does not register lib's provideClock(): Clock. Clock is SystemClock, and
// SystemClock -> Ticker -> Clock (= SystemClock) is a runtime cycle.
// EXPECTED: KOIN-D004 at the aggregator.

// MODULE: lib
// FILE: lib/Lib.kt
package lib

import org.koin.core.annotation.Singleton

interface Clock

@Singleton
fun provideClock(): Clock = object : Clock {}

// MODULE: feature(lib)
// FILE: feature/Feature.kt
package feature

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Configuration
import org.koin.core.annotation.Module
import org.koin.core.annotation.Singleton

@Singleton
class SystemClock(val ticker: Ticker) : lib.Clock

@Singleton
class Ticker(val clock: lib.Clock)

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
