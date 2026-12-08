// RUN_PIPELINE_TILL: BACKEND
// FILE: test.kt
// A project's own `create` extension on a Koin Scope, called with a value, is not the plugin stub.
//
// EXPECTED: no KOIN-S002.
package testpkg

import org.koin.core.scope.Scope
import org.koin.dsl.module

class Client(val tag: String)

fun Scope.create(tag: String): Client = Client(tag)

val appModule = module {
    single { create("primary") }
}

/* GENERATED_FIR_TAGS: classDeclaration, funWithExtensionReceiver, functionDeclaration, lambdaLiteral,
primaryConstructor, propertyDeclaration, stringLiteral */
