# Koin Compiler Plugin

A native Kotlin Compiler Plugin for [Koin](https://insert-koin.io/) dependency injection. Write `single<T>()` instead of `singleOf(::T)`, use `@Singleton`/`@Factory` annotations - all resolved at compile-time by the Kotlin compiler, no KSP required.

## Setup

```kotlin
// build.gradle.kts
plugins {
    id("io.insert-koin.compiler.plugin") version "1.2.4"
}

dependencies {
    implementation("io.insert-koin:koin-core:4.2.0")
    // If using annotations
    implementation("io.insert-koin:koin-annotations:4.2.0")
}
```

## Usage

### DSL Syntax

> **Important**: Use imports from `org.koin.plugin.module.dsl`, not the classic Koin DSL.

```kotlin
import org.koin.plugin.module.dsl.single
import org.koin.plugin.module.dsl.factory
import org.koin.plugin.module.dsl.viewModel
import org.koin.plugin.module.dsl.worker

val myModule = module {
    single<MyService>()
    factory<MyRepository>()
    viewModel<MyViewModel>()
    worker<MyWorker>()        // Android WorkManager
}
```

### Annotation Syntax

```kotlin
@Module
@ComponentScan
class AppModule

@Singleton
class MyService(val repo: Repository)

@Factory
class MyRepository

@KoinViewModel
class MyViewModel(val service: MyService) : ViewModel()
```

### Module Injection

```kotlin
@KoinApplication(modules = [AppModule::class])
object MyApp

fun main() {
    startKoin<MyApp> {
        printLogger()
    }
}
```

## Features

- **DSL Transformation**: `single<T>()`, `factory<T>()`, `viewModel<T>()`, `worker<T>()`, `scoped<T>()`
- **Annotation Processing**: `@Singleton`, `@Factory`, `@KoinViewModel`, `@Scoped`, `@KoinWorker`
- **Auto Module Injection**: `@KoinApplication(modules = [...])` with `startKoin<App>()`
- **Full KMP Support**: JVM, JS, WASM, iOS, macOS, watchOS, tvOS, Linux, Windows
- **JSR-330 Support**: `@Inject`, `@Named` from `javax.inject` or `jakarta.inject`

## Configuration

```kotlin
// build.gradle.kts
koinCompiler {
    userLogs = true           // Log component detection and compile-safety notes
    debugLogs = true          // Log internal processing (verbose)
    unsafeDslChecks = true    // Validates create() is the only instruction in lambda (default: true)
    skipDefaultValues = true  // Skip injection for parameters with default values (default: true)
    flattenModules = true     // JVM: construct each @Module once per start (default: true)
}
```

## Compatibility

- **Koin**: 4.2.0+
- **Kotlin**: K2 compiler required. One artifact spans **Kotlin 2.3.20 → 2.5.0**.
  Verified versions: `2.3.20`, `2.4.0`, `2.4.10`, `2.4.20`, `2.4.21`, `2.5.0`. Kotlin 2.5.0 needs
  plugin `1.3.0-Beta1` or later: 1.2.4 and earlier do not compile on it. Another patch in one of
  those lines is not assumed compatible — Kotlin ships feature releases in the `.20`
  patch slot — so an unverified version compiles with a warning naming the verified list.
  Annotation-based (`@Module` / `@ComponentScan`) **WASM/JS** requires **Kotlin 2.4.0**
  ([KT-82395](https://youtrack.jetbrains.com/issue/KT-82395)); JVM/Android, iOS/Native, and
  DSL-based WASM/JS work across the range.

## AI Coding Agents

The official [Koin skills](https://github.com/InsertKoinIO/koin-skills) teach your coding agent to use the Compiler Plugin: Compiler Plugin DSL or annotations, compile-time checks, and migration from Koin KSP or another DI framework.

```
# Claude Code
/plugin marketplace add InsertKoinIO/koin-skills
/plugin install koin@koin-skills

# Cursor, Codex, Copilot and other agents
npx skills add InsertKoinIO/koin-skills
```

Both commands install from the [koin-skills repository](https://github.com/InsertKoinIO/koin-skills) on GitHub (`npx skills` needs Node.js 22+). See [AI Agents and Koin Skills](https://insert-koin.io/docs/tooling/ai-agents).

## Documentation

See the [docs/](docs/) folder:

- [MIGRATION_FROM_KSP.md](docs/MIGRATION_FROM_KSP.md) - Migration from Koin Annotations (KSP)
- [CASE_STUDY_NOW_IN_ANDROID.md](docs/CASE_STUDY_NOW_IN_ANDROID.md) - Real-world migration case study
- [DEBUGGING.md](docs/DEBUGGING.md) - Debugging guide and common issues
- [ARCHITECTURE.md](docs/ARCHITECTURE.md) - Project structure and compilation flow
- [TRANSFORMATIONS.md](docs/TRANSFORMATIONS.md) - All transformation examples
- [ROADMAP.md](docs/ROADMAP.md) - Project status and future plans

## Development

```bash
# Build and install to Maven Local
./install.sh

# Run tests
./gradlew :koin-compiler-plugin:test

# Run sample (from test-apps/)
cd test-apps && ./gradlew :sample-app:jvmRun
```

## License

Apache 2.0