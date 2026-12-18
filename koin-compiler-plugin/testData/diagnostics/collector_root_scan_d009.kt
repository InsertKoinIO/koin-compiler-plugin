// RUN_PIPELINE_TILL: BACKEND
// FILE: Lib.kt
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Module

class Host {
    @Module @ComponentScan("scanpkg") class Net
}

// FILE: Scanned.kt
package scanpkg

import org.koin.core.annotation.Singleton

@Singleton class Scanned

/* GENERATED_FIR_TAGS: classDeclaration, nestedClass, stringLiteral */
