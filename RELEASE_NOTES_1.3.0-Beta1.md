First beta of 1.3.0. It opens Kotlin 2.5.0 and verifies Kotlin 2.4.21.

## ✨ Added

- **Kotlin 2.5.0 support, Kotlin 2.4.21 verified** (#152, #148).
  - Kotlin 2.4.21 no longer prints the "not among the verified versions" warning.
  - On Kotlin 2.5.0, with 1.2.4 and earlier:
    - a module with a `@Module` class crashed the compiler with `NoSuchMethodError: IrUtilsKt.hasDefaultValue` (#152)
    - `single { create(::provideService) }` compiled, then threw "Koin Compiler plugin is missing" at runtime (#148)
    - `singleOf(::T)`, `factoryOf(::T)`, `scopedOf(::T)` and `viewModelOf(::T)` definitions were not seen by compile safety, which gave false `KOIN-D001` / `KOIN-D002`

## 🔧 Changed

- **`create()` without a function reference now fails the build** (`KOIN-S002`). `create(someFunctionValue)` or `create(fun(): T = ...)` compiled, then threw when the definition was resolved. Pass a reference: `create(::MyService)`. Your own `create` extension on `Scope` does not get this error.

## ✅ Compatibility

- Koin 4.2.0+
- Kotlin 2.3.20, 2.4.0, 2.4.10, 2.4.20, 2.4.21, 2.5.0

## 📦 Install

```kotlin
plugins {
    id("io.insert-koin.compiler.plugin") version "1.3.0-Beta1"
}
```

## Thanks

@richmenaft (#152) and @emartynov (#148) for the reports and the reproducer, @jj-netplus for the check of the remaining compiler breaks, @jacobras and @rfermontero for confirming on the final Kotlin 2.5.0, and @dan9112 for the feedback on Kotlin 2.4.21.

This is a beta: your feedback on Kotlin 2.5.0 is welcome 🙏

**Full changelog:** https://github.com/InsertKoinIO/koin-compiler-plugin/compare/1.2.4...1.3.0-Beta1
