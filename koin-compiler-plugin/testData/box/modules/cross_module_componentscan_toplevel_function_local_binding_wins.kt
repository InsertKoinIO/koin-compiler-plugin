// A scanned top-level function of another Gradle module is not registered for a type the scanning
// module already provides, a binding included: before 1.2.4 the function was never registered, so
// `get<Clock>()` returned the app's SystemClock. A function providing that type under a qualifier
// is still registered, and one that only binds it is registered without that binding.
//
// Separate `// MODULE:` units: a single compilation finds the functions locally and skips the hint path.

// MODULE: lib
// FILE: lib/Clock.kt
package lib

import org.koin.core.annotation.Named
import org.koin.core.annotation.Singleton

interface Clock

class DefaultClock : Clock

class UtcClock : Clock

@Singleton
fun provideClock(): Clock = DefaultClock()

@Singleton(binds = [Clock::class])
fun provideDefaultClock(): DefaultClock = DefaultClock()

@Singleton
@Named("utc")
fun provideUtcClock(): Clock = UtcClock()

// MODULE: app(lib)
// FILE: app/SystemClock.kt
package app

import org.koin.core.annotation.Singleton

@Singleton
class SystemClock : lib.Clock

// FILE: appmodule.kt
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Module

@Module
@ComponentScan("lib", "app")
class AppModule

// FILE: test.kt
import app.SystemClock
import lib.Clock
import lib.DefaultClock
import lib.UtcClock
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication

fun box(): String {
    val koin = koinApplication {
        modules(AppModule().module())
    }.koin

    val clock = koin.get<Clock>()
    if (clock !is SystemClock) return "FAIL: Clock resolved to ${clock::class.simpleName}"
    if (koin.getOrNull<DefaultClock>() == null) return "FAIL: DefaultClock not registered"
    val utc = koin.getOrNull<Clock>(named("utc"))
    return if (utc is UtcClock) "OK" else "FAIL: utc Clock resolved to ${utc?.let { it::class.simpleName }}"
}
