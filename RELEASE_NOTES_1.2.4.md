Patch release: a quieter default build, top-level functions from another Gradle module now registered, and `@Monitor` handed over to the Kotzilla SDK.

## 🐛 Fixed

- **A top-level function found by a `@ComponentScan` in another Gradle module was never registered.** The build was green, then the app failed with `NoDefinitionFoundException`. The scanning module now registers public `@Singleton` / `@Factory` top-level functions, as it does for classes. A type the module already provides, a binding included, stays its own. Rebuild the library with 1.2.4; a manual registration added as a workaround can go (#62).
- **`@Scope` without a definition annotation, and `@Scoped` without a scope, produced no definition and no message.** They now report `KOIN-W016` and `KOIN-W017` on the declaration, with the annotation to add. Generated code is unchanged. In 1.3.0, `@Scope` alone will declare a scoped definition, as in Koin Annotations (KSP).

## 🔧 Changed

- **Compile-safety notes show only with `koinCompiler { userLogs = true }`.** `KOIN-W003`, `W006`, `W009` to `W015` and "compile-safety validation skipped" say what compile safety could not follow, with nothing to change in your code. Without `userLogs` they are INFO (Gradle `--info`) and no longer fail `allWarningsAsErrors` builds. A default build shows only the runtime risks (`KOIN-W001`, `W016`, `W017`, `P001`, `M002`) and `KOIN-W008`, which says an entry point's graph was not verified at all. When a Koin error fails the build, the notes are shown anyway.
- **`@Monitor` is no longer processed by the Koin compiler plugin.** Kotzilla SDK 3.1+ and its Gradle plugin trace it, Koin's `@Monitor` included; `io.kotzilla.annotation.Monitor` is the one to move to. A module using `@Monitor` without it gets `KOIN-M002`: its code is no longer traced. Until Kotzilla SDK 3.1 is out, `@Monitor` code is not traced. The old rewrite crashed a monitored function called before the SDK was set up. `KOIN-M001` is retired.
- **A top-level function that nothing registers no longer counts for compile safety:** an `internal` function, one whose own package is not scanned, or one from a library built before 1.2.4. A dependency on it reports `KOIN-D001` instead of failing at runtime.
- `KOIN-W016`, `W017` and `M002` fail a build with `allWarningsAsErrors`, like every `KOIN-W` shown by default.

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
