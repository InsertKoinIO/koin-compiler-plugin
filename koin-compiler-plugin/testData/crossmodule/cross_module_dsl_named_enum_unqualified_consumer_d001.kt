// RUN_PIPELINE_TILL: BACKEND
// Cross-module variant of diagnostics/dsl_named_enum_unqualified_consumer_d001: the definition under
// named(enum) lives in a library, so its qualifier reaches the app through the DSL hint.
//
// EXPECTED: KOIN-D001 for the unqualified Service.

// MODULE: lib
// FILE: lib/Lib.kt
package lib

import org.koin.core.qualifier.named
import org.koin.dsl.module
import org.koin.plugin.module.dsl.create

enum class Mode { A }

class Service

val libModule = module {
    single(named(Mode.A)) { create(::Service) }
}

// MODULE: app(lib)
// FILE: app/App.kt
package app

import lib.Service
import lib.libModule
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.koin.plugin.module.dsl.create

class Screen(val service: Service)

val appModule = module {
    single { create(::Screen) }
}

fun main() {
    koinApplication { modules(libModule, appModule) }
}

/* GENERATED_FIR_TAGS: callableReference, classDeclaration, enumDeclaration, enumEntry, functionDeclaration,
lambdaLiteral, primaryConstructor, propertyDeclaration */
