# app-kmp-klib-hints — cross-module hints on KLIB targets

Regression check for #105, #106 and #113: definition hints generated in IR never reached the KLIB
(Kotlin 2.4.20, KT-79565; partly already on 2.4.10 and earlier), so on wasmJs / iosArm64 a downstream entry point saw an
empty graph — false `KOIN-D002`, or a real missing dependency passing silently. `jvm` is the control.

| Module | Shape | Issue |
|---|---|---|
| `:lib-config` | `@ComponentScan` + `@Configuration` in `commonMain`, a second `@Module` in each platform source set | #105 |
| `:lib-plain` | `@ComponentScan` without `@Configuration` | #106 |
| `:lib-dsl` | classic DSL `single<T> { … }` | #113 |
| `:app` | `@KoinApplication` + `startKoin<App> { modules(…) }`, looks up every type above | valid graph |
| `:app-falsify` | entry point over `:lib-config`; `-Pfalsify=true` adds a definition with a missing dependency | must fail with `KOIN-D001` |
| `:lib-wide` / `:app-wide` | one shape per IR-built hint kind (`componentscan_`, `componentscanfunc_`, `funcreqs_`, `annotationincludes_`, `injectedparams_`, `callsite`, `dsl_`, `dslincludes_`) | `./verify-wide.sh <version>`: each KLIB target must report exactly what jvm reports (D001 `Tire`, D003 `AppOnly`, D006 `Greeter`) |
| `:lib-dup` / `:lib-dup-public` | `:lib-dup`: two `internal` types of `commonMain` provided by two inline modules in two test files, and by two `val` modules in one (#144 rows 1-2, the 1.2.2 regression). `:lib-dup-public`: the same public type in two `val` modules (row 5, already crashed on 1.2.1) | `./verify-dup.sh <version>`: every task must PASS. 1.2.2: `:lib-dup` test compilations and `:lib-dup-public` CLASH on wasmJs / iosArm64 (`Different declarations with the same signatures`); 1.2.1: only `:lib-dup-public` |
| `:lib-export-*` / `:app-export` | `:app-export` builds two iOS frameworks. `RelayKit` exports `:lib-export-core` (`@Configuration` + `@ComponentScan`) and `:lib-export-feature`, which includes it, so both KLIBs declare its relayed `componentscan_` / `configuration_default` hints (#146). `DslKit` exports `:lib-export-dsl-a` and `:lib-export-dsl-b`, each with the same `callsite`, `dsl_single` / `dsl_factory` and `definition_function_` shapes (#149), one of them from `iosMain` | `./verify-export.sh <version> [kotlin]`: every task must PASS, on 2.3.20 and on the newest Kotlin. 1.2.2 to 1.2.4 and 1.3.0-Beta1: both frameworks CLASH on iOS (`IrSimpleFunctionSymbolImpl is already bound`); wasmJs and jvm pass |
| `:lib-two-roots` | `iosMain` without `dependsOn(commonMain)`, so one KLIB has two root source sets, each with a definition | compiled by `./verify-export.sh`: must PASS, never `Different declarations with the same signatures` (one KLIB marker per root) |
| `:lib-stale` / `:app-stale` | `-Pstale=true`: dependency pinned to plugin 1.2.1 (no hints in its KLIB) | must warn `KOIN-W008`, never pass silently |

## Run

```bash
# from the repo root: publish the plugin under test
./gradlew publishToMavenLocal --no-configuration-cache -PpluginVersion=<version>

cd playground-apps/app-kmp-klib-hints
./verify.sh <version> 2.3.20 2.4.0 2.4.10 2.4.20
../../gradlew :app:wasmJsNodeDevelopmentRun :app:linkDebugFrameworkIosArm64 -PkoinPluginVersion=<version>   # prints KLIB-HINTS-RUNTIME-OK
```

## Expected

| | 1.2.1 | fixed |
|---|---|---|
| valid graph, wasmJs / iosArm64 | false `KOIN-D002` (`LoggerService`, `Clock`; plus `Counter` on 2.4.20) | PASS |
| broken graph, wasmJs / iosArm64, Kotlin 2.4.20 | silent PASS | `KOIN-D001` |
| jvm, any Kotlin | correct | unchanged |

wasmJs on Kotlin 2.3.20 fails with `No file found for source null` on every plugin version: `@ComponentScan` on wasm
requires Kotlin 2.4.0 (KT-82395).
