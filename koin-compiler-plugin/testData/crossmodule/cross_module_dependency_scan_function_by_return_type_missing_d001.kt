// RUN_PIPELINE_TILL: BACKEND
// feature scans "domain". lib's orphan provideRepo() lives in "infra" and returns domain.Repository:
// a scan matches a function on its own package, so feature doesn't register it, and app must not
// count it as provided either.
//
// EXPECTED: KOIN-D001 for domain.Repository, required by app.Consumer.

// MODULE: lib
// FILE: domain/Repository.kt
package domain

interface Repository

// FILE: infra/Infra.kt
package infra

import org.koin.core.annotation.Singleton

@Singleton
fun provideRepo(): domain.Repository = object : domain.Repository {}

// MODULE: feature(lib)
// FILE: feature/Feature.kt
package feature

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Module

@Module
@ComponentScan("domain")
class FeatureModule

// MODULE: app(feature, lib)
// FILE: app/App.kt
package app

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.KoinApplication
import org.koin.core.annotation.Module
import org.koin.core.annotation.Singleton
import org.koin.plugin.module.dsl.startKoin

@Singleton
class Consumer(val repo: domain.Repository)

@Module
@ComponentScan("app")
class AppModule

@KoinApplication(modules = [AppModule::class, feature.FeatureModule::class])
object MyApp

fun main() {
    startKoin<MyApp> {}
}

/* GENERATED_FIR_TAGS: anonymousObjectExpression, classDeclaration, classReference, collectionLiteral,
functionDeclaration, interfaceDeclaration, lambdaLiteral, objectDeclaration, primaryConstructor, propertyDeclaration,
stringLiteral */
