// RUN_PIPELINE_TILL: BACKEND
// `@Scope` alone on a declaration the generated module cannot call is not a definition: it keeps
// KOIN-W016, as before `@Scope` alone became a scoped definition. Without it the compiler crashes
// on the extension and the suspend function, and builds a call to a private constructor.
// FILE: test.kt
package testpkg

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Module
import org.koin.core.annotation.Scope

class MyScope
class Prefix
class Label
class Session
class Secret
class Counter

// Extension function: Koin has no receiver to call it on.
@Scope(MyScope::class)
fun Prefix.label(): Label = Label()

// Suspend function: a definition is not built in a coroutine.
@Scope(MyScope::class)
suspend fun loadSession(): Session = Session()

// Private function, private constructor, private class: out of reach of the generated module.
@Scope(MyScope::class)
private fun secret(): Secret = Secret()

@Scope(MyScope::class)
class Hidden private constructor()

@Scope(MyScope::class)
private class Local

@Module
@ComponentScan
class AppModule {
    @Scope(MyScope::class)
    private fun counter(): Counter = Counter()
}

/* GENERATED_FIR_TAGS: classDeclaration, classReference, funWithExtensionReceiver, functionDeclaration,
primaryConstructor, suspend */
