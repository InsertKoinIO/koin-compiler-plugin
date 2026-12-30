// RUN_PIPELINE_TILL: BACKEND
// feature registers lib's orphan top-level functions through its scan and re-publishes them for app.
// Only the requirements that need a provider travel with them: an @InjectedParam, nullable, List,
// default-valued or @Provided parameter needs none, so app must not report it missing.
//
// EXPECTED: no diagnostics.

// MODULE: lib
// FILE: lib/Lib.kt
package lib

import org.koin.core.annotation.Factory
import org.koin.core.annotation.InjectedParam
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Singleton

class Cfg
class Ext
class Label(val v: String)
class Svc(val cfg: Cfg?, val n: Int)
class Holder(val all: List<Cfg>, val ext: Ext)

@Factory
fun provideLabel(@InjectedParam v: String): Label = Label(v)

@Singleton
fun provideSvc(cfg: Cfg?, n: Int = 42): Svc = Svc(cfg, n)

@Singleton
fun provideHolder(all: List<Cfg>, @Provided ext: Ext): Holder = Holder(all, ext)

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

import org.koin.core.annotation.KoinApplication
import org.koin.plugin.module.dsl.startKoin

@KoinApplication(modules = [feature.FeatureModule::class])
object MyApp

fun main() {
    startKoin<MyApp> {}
}

/* GENERATED_FIR_TAGS: classDeclaration, classReference, collectionLiteral, functionDeclaration, integerLiteral,
lambdaLiteral, nullableType, objectDeclaration, primaryConstructor, propertyDeclaration, stringLiteral */
