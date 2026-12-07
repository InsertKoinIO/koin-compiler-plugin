Patch release: a quieter build, top-level functions from other Gradle modules now registered, and `@Monitor` moving to the Kotzilla SDK.

## 🐛 Fixed

- **Top-level functions from another Gradle module are now registered** (#62). A `@Singleton` / `@Factory` function found by a `@ComponentScan` in another module compiled fine, then failed at runtime with `NoDefinitionFoundException`. Rebuild the library with 1.2.4. A type your module already provides stays yours.
- **`@Scope` without a definition annotation, and `@Scoped` without a scope, now warn** (`KOIN-W016`, `KOIN-W017`). Both generated nothing, with no message. In 1.3.0, `@Scope` alone will declare a scoped definition, as in Koin Annotations (KSP).

## 🔧 Changed

- **Compile-safety notes only show with `koinCompiler { userLogs = true }`.** They say what compile safety could not follow, with nothing for you to fix, and no longer fail `allWarningsAsErrors` builds. A default build keeps the real problems: `KOIN-W001`, `W008`, `W016`, `W017`, `P001`, `M002`. When a Koin error fails the build, the notes show anyway.
- **`@Monitor` moves to the Kotzilla SDK 3.1+.** The Koin compiler plugin no longer processes it. Without the Kotzilla Gradle plugin 3.1+, `KOIN-M002` tells you the code is not traced. Until SDK 3.1 is out, `@Monitor` code is not traced.
- **A top-level function nothing registers no longer counts for compile safety:** an `internal` function, one outside the scanned packages, or one from a library built before 1.2.4. You get `KOIN-D001` at build time instead of a crash at runtime.
- The new warnings (`KOIN-W016`, `W017`, `M002`) fail `allWarningsAsErrors` builds.

## ✅ Compatibility

- Koin 4.2.0+
- Kotlin 2.3.20, 2.4.0, 2.4.10, 2.4.20
- `@Monitor`: Kotzilla SDK 3.1+ with its Gradle plugin

## 📦 Install

```kotlin
plugins {
    id("io.insert-koin.compiler.plugin") version "1.2.4"
}
```

## Thanks

@dakatso (#62) for the report and the multi-module reproducer, and @flaringapp for the first fix proposal (#63).

Your feedback is welcome 🙏

Cheers ✌️

**Full changelog:** https://github.com/InsertKoinIO/koin-compiler-plugin/compare/1.2.3...1.2.4
