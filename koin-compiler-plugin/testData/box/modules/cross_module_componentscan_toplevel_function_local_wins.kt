// A scan that reaches both a local top-level function and another Gradle module's orphan function
// providing the same type and qualifier registers the local one only. Registering both let the
// dependency's, emitted last, silently win at runtime.

// MODULE: lib
// FILE: lib/Lib.kt
package lib

import org.koin.core.annotation.Singleton

interface Logger
class DefaultLogger : Logger

@Singleton
fun provideDefaultLogger(): Logger = DefaultLogger()

// MODULE: app(lib)
// FILE: app/App.kt
package app

import org.koin.core.annotation.Singleton

class AppLogger : lib.Logger

@Singleton
fun provideAppLogger(): lib.Logger = AppLogger()

// FILE: appmodule.kt
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Module

@Module
@ComponentScan("lib", "app")
class AppModule

// FILE: test.kt
import org.koin.dsl.koinApplication

fun box(): String {
    val koin = koinApplication {
        modules(AppModule().module())
    }.koin
    val logger = koin.get<lib.Logger>()
    return if (logger is app.AppLogger) "OK" else "FAIL: resolved ${logger::class.simpleName}"
}
