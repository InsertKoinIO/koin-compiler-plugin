// RUN_PIPELINE_TILL: BACKEND
// FILE: test.kt
// Since 1.2.4 the Koin compiler plugin leaves @Monitor to the Kotzilla Gradle plugin 3.1+. A module
// that uses @Monitor without it is no longer traced, and nothing else says so.
//
// EXPECTED: one KOIN-M002 for the compilation, at the first @Monitor declaration, counting the rest.
package testpkg

import org.koin.core.annotation.Monitor

@Monitor
class MonitoredService {
    fun work(): String = "work"
}

class Plain {
    @Monitor
    fun traced(): String = "traced"
}

@Monitor
fun monitoredFunction(): String = "monitored"

enum class Mode {
    FAST {
        @Monitor
        override fun label(): String = "fast"
    };

    abstract fun label(): String
}

/* GENERATED_FIR_TAGS: classDeclaration, functionDeclaration, stringLiteral */
