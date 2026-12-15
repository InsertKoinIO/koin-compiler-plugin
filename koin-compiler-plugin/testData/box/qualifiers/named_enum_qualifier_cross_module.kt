// Issue #158, enum from another module: IR can't see its entry bodies, so a toString
// override is unknown. The plugin must keep the user's own named(enum) call.

// MODULE: core
// FILE: qualifiers.kt
package com.example.core

enum class Shelf {
    Favorite,
    Custom { override fun toString() = "custom-label" }
}

// MODULE: app(core)
// FILE: test.kt
import com.example.core.Shelf
import org.koin.dsl.module
import org.koin.dsl.koinApplication
import org.koin.plugin.module.dsl.create
import org.koin.core.qualifier.named

class FilterManager

fun box(): String {
    val m = module {
        single(named(Shelf.Favorite)) { create(::FilterManager) }
        single(named(Shelf.Custom)) { create(::FilterManager) }
    }
    val koin = koinApplication { modules(m) }.koin

    val favorite = koin.getOrNull<FilterManager>(named(Shelf.Favorite))
        ?: return "FAIL: no FilterManager for named(Shelf.Favorite)"
    val custom = koin.getOrNull<FilterManager>(named(Shelf.Custom))
        ?: return "FAIL: no FilterManager for named(Shelf.Custom)"
    return if (favorite !== custom) "OK" else "FAIL: two enum entries share one definition"
}
