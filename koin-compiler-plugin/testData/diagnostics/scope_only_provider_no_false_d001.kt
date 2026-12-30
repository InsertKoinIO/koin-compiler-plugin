// RUN_PIPELINE_TILL: BACKEND
// `@Scope` alone provides its type inside its scope: a class, a @Module function, a top-level
// function, typed and string-named scopes. Before 1.3.0 none of them was a definition, so every
// consumer below got a KOIN-D001 (and every provider a KOIN-W016).
//
// EXPECTED: empty .errors.txt.
// FILE: test.kt
package testpkg

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.KoinApplication
import org.koin.core.annotation.Module
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped
import org.koin.plugin.module.dsl.startKoin

class MyScope
class Clock
class Ticker

@Scope(MyScope::class)
class Provided

@Scope(name = "session")
class NamedProvided

@Scope(MyScope::class)
fun ticker(): Ticker = Ticker()

@Module
@ComponentScan("testpkg")
class AppModule {
    @Scope(MyScope::class)
    fun clock(): Clock = Clock()
}

@Scope(MyScope::class)
@Scoped
class Consumer(val provided: Provided, val clock: Clock, val ticker: Ticker)

@Scope(name = "session")
@Scoped
class NamedConsumer(val provided: NamedProvided)

@KoinApplication(modules = [AppModule::class])
object MyApp

fun main() {
    startKoin<MyApp> {}
}

/* GENERATED_FIR_TAGS: classDeclaration, classReference, collectionLiteral, functionDeclaration, lambdaLiteral,
objectDeclaration, primaryConstructor, propertyDeclaration, stringLiteral */
