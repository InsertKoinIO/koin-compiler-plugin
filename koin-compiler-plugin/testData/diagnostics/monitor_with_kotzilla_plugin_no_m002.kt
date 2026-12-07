// RUN_PIPELINE_TILL: BACKEND
// KOTZILLA_MONITOR
// FILE: test.kt
// The Kotzilla Gradle plugin 3.1+ is applied to this module (the Koin Gradle plugin passes it on):
// it traces @Monitor, so there is nothing to warn about.
//
// EXPECTED: no KOIN-M002.
package testpkg

import org.koin.core.annotation.Monitor

@Monitor
class MonitoredService {
    fun work(): String = "work"
}

/* GENERATED_FIR_TAGS: classDeclaration, functionDeclaration, stringLiteral */
