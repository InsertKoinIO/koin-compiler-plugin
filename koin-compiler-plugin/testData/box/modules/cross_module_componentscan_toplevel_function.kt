// A top-level definition function from another Gradle module, picked up by @ComponentScan, is
// registered by the scanning module, as a scanned class from another module is.
//
// `lib` has no @Module, so nothing in `lib` registers provideClock() or provideUtcLabel().
// Before the fix the app's scan counted both for compile safety but never generated them:
// green build, then NoDefinitionFoundException on the first get().
//
// Separate `// MODULE:` units: a single compilation finds the functions locally and skips the hint path.

// MODULE: lib
// FILE: lib/Clock.kt
package lib

import org.koin.core.annotation.Factory
import org.koin.core.annotation.Named
import org.koin.core.annotation.Singleton

interface Clock

class SystemClock(val zone: Zone) : Clock

@Singleton
class Zone

class Label(val value: String)

@Singleton
fun provideClock(zone: Zone): Clock = SystemClock(zone)

@Factory
@Named("utc")
fun provideUtcLabel(): Label = Label("utc")

// MODULE: app(lib)
// FILE: app/Ticker.kt
package app

import org.koin.core.annotation.Singleton

@Singleton
class Ticker(val clock: lib.Clock)

// FILE: appmodule.kt
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Module

@Module
@ComponentScan("lib", "app")
class AppModule

// FILE: test.kt
import app.Ticker
import lib.Clock
import lib.Label
import lib.SystemClock
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication

fun box(): String {
    val koin = koinApplication {
        modules(AppModule().module())
    }.koin

    val ticker = koin.get<Ticker>()
    if (ticker.clock !is SystemClock) return "FAIL: clock=${ticker.clock}"
    if (koin.get<Clock>() !== ticker.clock) return "FAIL: Clock is not a single"

    val label = koin.get<Label>(named("utc"))
    return if (label.value == "utc") "OK" else "FAIL: label=${label.value}"
}
