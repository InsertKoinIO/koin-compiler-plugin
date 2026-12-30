# Compile-Time Dependency Validation

Detect missing dependencies at compile time instead of runtime crashes.

## The Problem

Without compile-time safety, a missing dependency only surfaces at runtime:

```kotlin
@Module @ComponentScan
class AppModule

@Singleton
class MyService(val repo: Repository)
// Repository is never declared → compiles fine, crashes at runtime:
//   "No definition found for class 'Repository'"
```

## What Gets Validated

| Scenario | Result |
|----------|--------|
| Non-nullable param, no definition | **ERROR** |
| Nullable param (`T?`), no definition | OK — uses `getOrNull()` |
| Param with default value, no definition | OK — uses Kotlin default (when `skipDefaultValues=true`) |
| `@InjectedParam`, no definition | OK — provided at runtime via `parametersOf()` |
| `@Property("key")` param | OK — property injection, not DI validation |
| `List<T>` param | OK — `getAll()` returns empty list if none |
| `Lazy<T>`, no definition for `T` | **ERROR** — unwraps to validate inner type |
| `@Named("x")` param, no matching qualifier | **ERROR** — with hint if unqualified binding exists |
| Scoped dependency from wrong scope | **ERROR** |
| Default value param with `@Named` qualifier | **ERROR** — qualifier forces injection |
| `@Provided` type, no definition | OK — externally provided at runtime |
| Android framework type (e.g. `Context`) | OK — hardcoded whitelist |

## Validation Scopes

**As of 1.1.0, there is exactly one validation pass: the full graph at a Koin entry point (A3),
plus call-site validation (A4).** Earlier versions ran validation per-module too (A1: local +
includes, A2: mutually-visible `@Configuration` siblings) — **both were removed in 1.1.0**. A
module validated in isolation cannot know how it will be wired into a larger app; this stopped
being theoretical when a real cross-module false positive was measured (a dependency genuinely
provided by a peer module, with no Gradle edge between the two — see
`docs/COMPILE_SAFETY_A3_PLAN.md`'s superseded-banner for the full account). `@Module(includes=…)`
and `@Configuration` labels are now purely **module-discovery** mechanisms — they decide which
modules get unioned into the one graph A3 validates, not a separate visibility tier with its own
validation pass.

**Trade-off:** a compilation unit with no Koin entry point of its own (a leaf library, most feature
modules) gets **no compile-time safety diagnostics at all** — not even the isolated, false-positive-
prone checking A1/A2 used to do. This is disclosed via an INFO-severity message, never silent. The
whole graph is verified once, correctly, wherever `startKoin`/`koinApplication`/`@KoinApplication`
actually assembles it.

### A3: startKoin Entry Point (full graph)

When `startKoin<T>()` is used with `@KoinApplication`, the full assembled graph is validated.

```kotlin
@KoinApplication(modules = [CoreModule::class, ServiceModule::class])
object MyApp

startKoin<MyApp> { }
// Validates: ALL definitions from CoreModule + ServiceModule combined
```

### A4: Call-Site Validation

Validates resolution call sites: `get<T>()`, `inject<T>()`, `koinViewModel<T>()`, etc. These are calls outside of module definitions that resolve a type from the DI container at runtime.

```kotlin
// In an Activity or Fragment:
val service: MyService by inject()
// Validates: MyService is available in the assembled graph
```

Call sites are collected during Phase 2 (`KoinDSLTransformer.collectCallSiteIfResolutionFunction`) and validated in Phase 3.5 against the assembled graph, DSL definitions, and dependency hints.

When a call site cannot be resolved locally (e.g., in a feature module without the full graph), it generates a `callsite(required: T)` hint function for deferred validation. The app module discovers and validates these hints in Phase 3.6.

### Phase 3.1: DSL-Only A3

When `startKoin { }` is present but no `startKoin<T>()` or `@KoinApplication` is used, Phase 3.1 performs A3-style validation on DSL definitions only. It validates constructor parameters of the DSL definitions (`single<T>()`, `factory<T>()`, etc.) that the entry point loads — this compilation's own, and those of other Gradle modules reached through `modules(...)` and `includes()` — against all known providers (local DSL + dependency DSL hints + annotation definitions). This catches missing definitions like commenting out `single<Repository>()` that a ViewModel needs.

A definition from another Gradle module has no source file in this compilation, so its KOIN-D001 is anchored at the `modules(...)` call that loads it, and names the `includes()` chain: `loaded by: modules() at App.kt:12 → featureModule → dataModule`.

Only runs in the entry-point module (the one that calls `startKoin { }`) to avoid false positives in leaf modules that don't have the full graph visible.

### Phase 3.5: Pending Call-Site Validation with Deferred Hint Generation

After all definitions are collected and `startKoin` is processed, pending call sites are validated against the combined set of assembled graph types, local DSL definitions, and cross-module DSL hints from dependencies.

Cross-module DSL hints are merged into the call-site known-types set **unconditionally** — including when A3's full graph is already populated. The assembled graph from A3 only covers `@Module` classes' definitions; it doesn't reach DSL `module { … }` properties loaded via `modules(dslModule)` from upstream source sets. See [Mixing `@KoinApplication` with DSL modules](#mixing-koinapplication-with-dsl-modules) for the mixed-scenario case this closes.

Unresolved call sites in modules without a full graph generate `callsite(required: T)` hint functions in `org.koin.plugin.hints`. These hints are synthetic IR functions that encode the required type as a parameter, allowing downstream modules to discover and validate them.

### Phase 3.6: Cross-Module Call-Site Hint Validation

The app module (or any module with all definitions visible) discovers call-site hints from dependency modules via `context.referenceFunctions(callsite)` and validates each required type against the full set of known definitions. This completes the deferred validation started in Phase 3.5.

## Error Messages

Errors report the missing type, which definition needs it, and in which module:

```
[Koin] Missing dependency: Repository
  required by: Service (parameter 'repo')
  in module: ServiceModule
```

When a binding exists with a different qualifier, a hint is shown:

```
[Koin] Missing dependency: NetworkClient (qualifier: @Named("http"))
  required by: ApiService (parameter 'client')
  in module: AppModule
  Hint: Found NetworkClient without qualifier — did you mean to add @Named("http")?
```

For A3 validation, the application name is used:

```
[Koin] Missing dependency: MissingDep
  required by: Service (parameter 'missing')
  in module: MyApp (startKoin)
```

When a module's definitions can't be seen from the entry point's compilation, the full-graph check can't prove anything, so it is skipped. The skip is reported: `KOIN-W008` names the module. Every build shows it, `userLogs` or not: nothing in that graph was checked, and the fix is on your side (see [warnings a default build shows](#warnings-a-default-build-shows-124)).

```
[Koin][KOIN-W008] Graph not verified at compile time for MyApp (startKoin): the definitions of
com.example.data.DataModule are not visible on this classpath (missing hints, or a module class off
the classpath). Compile-time dependency checks are skipped for this entry point.
```

Usual causes: the dependency was built by an older plugin version, or the module sits more than one `implementation` hop away. A `@ComponentScan` that matches nothing is fine: the module publishes that it scanned and found nothing, so validation still runs. A dependency built with an older plugin version can't say so, and still gets this warning. Rebuild the dependency with the same plugin version, or add it as a direct dependency ([hidden Koin dependencies](#hidden-koin-dependencies-122)).

### Which call sites are judged

Every call site is judged against this compilation's graph, except two cases:

| Call site | Judged here when |
|---|---|
| `koin.get()` / `koin.getScope(..).get()` on a `Koin` that comes from outside Koin's API: a function parameter, a `lateinit var`, a property with a custom getter or `by lazy`, a function of your own (`TestFixture().koin`, an overridden `getKoin()`) | never — the same shape holds your app's Koin or a test helper's, so its graph is unknown here |
| `KoinComponent.get()` / `by inject()`, `koinInject()`, `koinViewModel()`, Android `viewModel()`, Ktor | unless every entry point here is a plain `koinApplication { }` (a test fixture, a preview) |

Everything else is judged as before, including `get()` in a definition lambda, `koinApplication { }.koin`, a `val` initialized with `startKoin { }.koin`, `getKoin()` and `with(koin) { }`.

A call site that isn't judged here and whose type nothing in this compilation defines is not an error. It is reported: one `KOIN-W009` per compilation counts them, as a compile-safety note shown with `userLogs`.

```
[Koin][KOIN-W009] 3 call site(s) not validated at compile time (first: get<Clock>()): their type is
not defined in this compilation, and they resolve on a Koin instance whose modules it can't see.
They are only checked at runtime.
```

Known limit: a judged call site is checked against every graph the compilation builds, merged. With two `koinApplication { }` blocks in one compilation, `a.koin.get<T>()` passes when only the other one provides `T`.

### `activityViewModel()` and `parametersOf`

`activityViewModel<T>()` returns the instance the activity created. When `T` has `@InjectedParam` and the call passes no `parametersOf(...)`:

- a call site in the same module creates `T` with `parametersOf(...)` → nothing reported;
- none does → `KOIN-W010` (shown with `userLogs`). The creator may be in another module; if nothing creates `T` first, this call creates it without parameters and fails at runtime.

### Module functions that choose a module at runtime

A module function can return one of several modules:

```kotlin
fun dispatchModule(local: Boolean) = if (local) loggedModule else topicModule
startKoin { modules(dispatchModule(isLocal)) }
```

Compile safety sees the whole tree, not the runtime choice, so every branch counts as loaded. A definition no branch provides is still `KOIN-D001`/`KOIN-D002`. The choice itself is disclosed once per function an entry point loads (shown with `userLogs`):

```
[Koin][KOIN-W011] dispatchModule() loads one of loggedModule / topicModule at runtime (if/when).
Compile safety checked them as if all were loaded: a definition not provided by all of them is not
guaranteed at runtime.
```

Known limit: a binding only some branches provide passes. Branches that throw or return `null` (including the compiler's `else` of an exhaustive `when`) don't count. A function that returns a caller-supplied module (`overrides ?: module { }`), or has a branch the compiler can't read (a member call on an object, for example), makes the loaded set unknown: `KOIN-W003`, as for `modules(if (c) a else b)` written inline.

## Warnings a default build shows (1.2.4)

A default build shows the errors, the warnings that flag a runtime risk in your code, and a graph left unchecked:

| Code | Runtime risk |
|---|---|
| `KOIN-W001` | A module nothing loads: its definitions are missing at runtime |
| `KOIN-W008` | The graph of an entry point is not verified at all: rebuild the named module with this plugin version, or depend on it directly |
| `KOIN-W016` | `@Scope` alone generates no definition (Koin KSP made it `scoped`) |
| `KOIN-W017` | `@Scoped` with no scope generates no definition |
| `KOIN-P001` | `@Property` with no `@PropertyValue` default fails unless `properties()` sets it |
| `KOIN-M002` | `@Monitor` code is no longer traced: apply the Kotzilla Gradle plugin 3.1+, `monitorInstrumentation` on, to keep tracing it |

The other warnings are compile-safety notes: they say what compile safety could not follow or
verify, not what is wrong in your code. They show only with `koinCompiler { userLogs = true }`:
`KOIN-W003`, `W006`, `W009`, `W010`, `W011`, `W012`, `W013`, `W014`, `W015`, and "compile-safety
validation skipped" on a module with no entry point. Without `userLogs` they are reported at INFO, which Gradle shows with `--info`.
With it they follow `logSeverity`.

When a build fails on a Koin error, the notes are shown anyway, with or without `userLogs`: a
`KOIN-W012` is often what explains a `KOIN-D001` on correct code. A failing build drops ordinary
warnings, so they come out as strong warnings.

When the build shows a `KOIN-W001` and notes were hidden, one line says so (a module loaded through an `includes()` or a `modules()` list compile safety could not read also looks unloaded):

```
w: [Koin] 2 compile-safety notes hidden: they may explain the KOIN-W001 above. Show them with koinCompiler { userLogs = true }.
```

Under `logSeverity = "info"`, the line also names Gradle's `--info`, since the notes then come out at INFO.

## DSL shapes compile safety understands

Compile safety recovers the module graph from your DSL code. Annotations are declarations, so the
plugin reads them completely. The DSL is executable Kotlin, so the plugin follows a fixed set of
shapes and says so, on the line, whenever it meets one it cannot follow (shown with `userLogs`). Every such warning names
the shape it can follow instead, so you can choose: rewrite and get verification, or keep the shape
and knowingly lose it.

**Followed (verified):**

| Shape | Example |
|-------|---------|
| Top-level or object-member module `val` | `val dataModule = module { ... }`, `object Modules { val data = module { } }` |
| Module function, with or without parameters | `fun dataModule(): Module = module { ... }`, `fun pick(c: Boolean) = if (c) a else b` (both branches count, `KOIN-W011`) |
| Private helper called with no receiver inside a module body | `private fun Module.beans() { single<Repo>() }`, then `module { beans() }` |
| `includes(...)` inside one of the above, with the same kinds of argument | `module { includes(dataModule, featureModule()) }` |
| `modules(...)` with module vals, module functions, `listOf(...)`, `+`, a local `val`, or a `@Module` class | `modules(appModule, listOf(a) + b)`, `modules(AppModule::class)`, `modules(AppModule().module())` |
| `X().module()` for a `@Module` class `X`, wherever a module is expected: `includes(...)`, `listOf(...)`, the value of a `val`, what a module function returns | `module { includes(dataModule, AppModule().module()) }`, `val app = AppModule().module()` |
| Inline `module { }` passed straight to `modules()` or `includes()` | `modules(module { single<Config>() })` |

A `@Module` class loaded by a DSL module only provides its definitions: what those definitions need is not checked from there. Pass it to `modules()` directly, or list it in `@KoinApplication`, to have its own graph checked. If its definitions can't be seen from the entry point's compilation and a type is not found, `KOIN-W008` names the module instead of reporting the type missing. A library that writes such an `includes()` must be rebuilt with this plugin version for its consumers to follow it.

**Not followed (disclosed on the line, nothing counted silently):**

| Shape | Warning | Rewrite |
|-------|---------|---------|
| `includes()` inside an inline `module { }` or a public `fun Module.x()` helper | `KOIN-W012` | Declare the module as a top-level `val` and load that; when the module only includes others, pass them to `modules()` directly; or make the helper private |
| A `modules()` or `includes()` argument the plugin cannot read: an `if`/`when`, a `var`, a parameter, a call on an object or interface | `KOIN-W003`, anchored at the operand it cannot read (a spread, a `+` or a `listOf()` around it is followed) | Pass module vals, module functions or `X::class` directly, or a `listOf(...)` / `+` of those. A parameter means the callers own the module set: start Koin where the modules are known to get verification |
| An entry point in a module with no DSL definition of its own | `KOIN-W013` | None in 1.2.x: the DSL graph check only runs from a module that declares one (a later release runs it from any entry point) |
| A private helper called on an explicit receiver, from outside a module body, or passed as a function reference | `KOIN-W014` | Call it with no receiver inside the `module { }` that should own its definitions |
| A `module { }` stored anywhere else: `by lazy`, a lambda, a builder returning a list | `KOIN-W015` | Store it in a top-level `val`, or in a function returning `Module` (parameters are fine), and load that; when it only includes others, pass them directly |

Every warning carries `file:line:column`. One warning per block: a wrapper `module { }` that is both untracked and holds an `includes()` gets `KOIN-W015` only. In a compilation that starts no Koin, `KOIN-W012` and `KOIN-W015` stay at INFO severity (Gradle shows them with `--info`) even with `userLogs`, never failing `allWarningsAsErrors`: the consequence they describe lands in the module that starts Koin.

What is lost in each case is stated in the message: a dropped edge makes the included modules look
unloaded (`KOIN-W001`) and the types they provide look missing (`KOIN-D001`); a definition with no module counts
as loaded whatever the entry point loads; an unreadable argument makes that entry point unverified.
`KOIN-W001` and `KOIN-W003` point at the module declaration and at the unreadable argument.

## External Types: `@Provided` and Whitelist

Some types are provided by the platform or framework at runtime (e.g., Android's `Context`, `SavedStateHandle`) and are never declared as Koin definitions. Without special handling, these would trigger false "missing dependency" errors.

Two mechanisms prevent this:

### `@Provided` Annotation

Mark a type or parameter as externally available at runtime. The safety checker skips it during validation.

Can be used on a **class** (all usages of that type are skipped) or on a **parameter** (only that specific parameter is skipped):

```kotlin
// Class-level: all usages of SavedStateHandle skip validation
@Provided
class SavedStateHandle

// Parameter-level: only this specific parameter is skipped
@Singleton
class MyService(@Provided val ctx: PlatformContext)
```

Class-level `@Provided` is collected during Phase 1 annotation scanning and stored in `ProvidedTypeRegistry`.
Parameter-level `@Provided` is detected in `ParameterAnalyzer` and marks the `Requirement` as not requiring validation.

### Hardcoded Framework Whitelist

Common Android framework types are always skipped, without requiring `@Provided`:

| Type | Source |
|------|--------|
| `android.content.Context` | Android core |
| `android.app.Activity` | Android core |
| `android.app.Application` | Android core |
| `androidx.fragment.app.Fragment` | AndroidX |
| `androidx.lifecycle.SavedStateHandle` | AndroidX |
| `androidx.work.WorkerParameters` | AndroidX |

The whitelist is defined in `BindingRegistry.WHITELISTED_TYPES`.

Both `@Provided` and the whitelist are checked before reporting a missing dependency. If either matches, the type is considered satisfied.

`@Provided` is also the required declaration for dependencies that arrive through **runtime module
loading** — see [Runtime Module Loading (`loadKoinModules`)](#runtime-module-loading-loadkoinmodules).

## Special Parameter Handling

### `Scope` Parameter Injection

Parameters of type `org.koin.core.scope.Scope` are injected with the scope receiver itself (not resolved via `scope.get<Scope>()`). Validation is automatically skipped.

```kotlin
@Scope(SessionScope::class)
@Scoped
class ScopedService(val scope: Scope) {
    fun dynamicLookup() = scope.get<SomeDep>()  // Not validated at compile time
}
// Generates: ScopedService(scope)  — passes the scope receiver directly
```

### `@ScopeId` — Named Scope Resolution

Parameters annotated with `@ScopeId` are resolved from a named Koin scope. Validation is skipped since the scope is resolved at runtime.

Supports two forms:
- `@ScopeId(name = "my_scope")` — string-based scope ID
- `@ScopeId(MyScope::class)` — type-based scope ID (uses FQ class name)

```kotlin
@Factory
class ProfileService(@ScopeId(name = "user_session") val session: UserSession)
// Generates: ProfileService(scope.getScope("user_session").get<UserSession>())
```

### `@Property`/`@PropertyValue` Validation

The compiler warns when `@Property("key")` has no matching `@PropertyValue("key")` default in the same compilation unit. This is a **warning** (not error) since properties can be set at runtime via `properties()`.

```kotlin
@PropertyValue("api.timeout")
val defaultTimeout = 30

@Factory
class ApiClient(@Property("api.timeout") val timeout: Int)
// OK — @PropertyValue("api.timeout") provides a default

@Factory
class Other(@Property("missing.key") val value: String)
// WARNING — no @PropertyValue("missing.key") found
```

## Module Load Order and Overrides

Koin is **last-wins** at runtime: when two modules define the same type, the one loaded last takes precedence. The compiler plugin assembles the module list at the `@KoinApplication` root in this order:

1. **Auto-discovered `@Configuration` modules** (this compilation + dependency JARs) — load first
2. **Explicit `@KoinApplication(modules = [A, B, C])`** — load last, **in declaration order**

The rationale: apps customise libraries, not the other way round. So the app's explicit list wins over dependency-provided defaults.

```kotlin
// Dependency JAR — default implementation
@Module @Configuration
class CoreModule {
    @Singleton fun feature(): Feature = DefaultFeature()
}

// App — custom override
@Module
class AppModule {
    @Singleton fun feature(): Feature = AppFeature()
}

@KoinApplication(modules = [AppModule::class])
class MyApp
// Load order: CoreModule (DefaultFeature) → AppModule (AppFeature wins)
```

Within the explicit list, declaration order is preserved:

```kotlin
@KoinApplication(modules = [A::class, B::class, C::class])
// Load order: (@Configuration deps) → A → A.includes → B → B.includes → C → C.includes
// Winner among A/B/C: C (declared last)
```

If a module re-appears in both the explicit list and is also discovered via `@Configuration`, it is loaded once — at its **explicit position** — so the user's declaration order always controls override precedence.

**Escape hatch for fine-grained ordering**: list all participating modules explicitly in `@KoinApplication(modules = [...])` in the desired order. This bypasses classpath-dependent discovery order for `@Configuration` modules.

## Runtime Module Loading (`loadKoinModules`)

`loadKoinModules(...)` loads modules **after** `startKoin` — feature-scoped loading, dynamic
delivery, plugin architectures, test setup. Graphs assembled this way cannot be verified at compile
time, and the reason is fundamental rather than a gap in the implementation:

- the call happens at an arbitrary runtime moment, so the plugin cannot prove a module is loaded
  **before** a given `get<T>()` resolves against it;
- the module may never be loaded at all on some code paths;
- `unloadKoinModules(...)` can remove it again afterwards.

The plugin therefore does not try to prove such a graph correct — it would have to invent knowledge
it does not have. Instead:

> **Dependencies that arrive via runtime module loading must be declared `@Provided`.**

```kotlin
// Arrives at runtime, not at startKoin
@Provided
class Repository

val featureModule = module { single<Repository>() }    // loaded later

val appModule = module { single<Service>() }           // Service(val repo: Repository)

fun main() {
    startKoin { modules(appModule) }
    loadKoinModules(featureModule)                     // runtime load
}
```

Without `@Provided`, `Repository` is reported missing — **correctly**, because at compile time it is
genuinely absent from the assembled graph:

| Diagnostic | Where |
|---|---|
| `KOIN-D001` | `Service`'s constructor dependency on `Repository` |
| `KOIN-D002` / `KOIN-D003` | any `get<Repository>()` / `inject<Repository>()` call site |

`@Provided` is the declaration of intent — *"this type arrives from outside the graph the compiler
can see"* — the same mechanism used for platform types like `Context` (see
[`@Provided`](#provided-annotation) above). Validation steps back and responsibility moves to you:
the type must be there at runtime, or Koin fails at the first resolution.

**Scope it as narrowly as possible.** Prefer parameter-level `@Provided` on the specific injection
point; class-level disables validation for *every* usage of that type:

```kotlin
class Service(@Provided val repo: Repository)   // only this parameter is skipped
```

**Known rough edge.** The runtime-loaded module itself is still reported as unreachable:

```
[KOIN-W001] Module 'featureModule' is not loaded at startKoin — 1 definitions unreachable: Repository
  Add it to modules() or includes() to make these definitions available
```

That advice does not apply to this pattern — adding the module to `modules()` would defeat the point
of loading it on demand. The warning is harmless unless you build with `allWarningsAsErrors`.

## Mixing `@KoinApplication` with DSL modules

`@KoinApplication(modules = […])` only accepts `KClass` references to `@Module`-annotated classes — a DSL `module { … }` property has no class to reference, so it cannot live in that annotation list. The composition is one-way: annotations declare the aggregator on top, DSL modules can be added afterward in the trailing lambda of `startKoin<T> { … }`:

```kotlin
@Module @ComponentScan @Configuration @KoinApplication
class MyApp

@Singleton class A
class B(val a: A)

val dslModule = module {
    single<B>()                    // DSL definition — no @Module class to reference
}

// In test / app entry:
val koin = startKoin<MyApp> {
    modules(dslModule)             // standard KoinApplication.modules(vararg Module)
}.koin
val b = koin.get<B>()              // resolves at runtime; must also resolve at compile time
```

**Coverage**:

| Layer | What's checked | How |
|-------|----------------|-----|
| A3 (full graph) | `@Module`-discovered definitions, this compilation's DSL definitions, and as **providers only** the DSL definitions of other Gradle modules that `modules(...)` / `includes()` reach | Walks `@KoinApplication`-discovered + `@Configuration` modules, then the `dsl_<defType>` hints of the loaded modules |
| A4 (call sites) | A3 graph **+ cross-module DSL hints** | Phase 3.5 unions `dsl_single`/`dsl_factory`/… hints from dependency JARs |

A dependency's DSL definition counts as a root provider when its kind cannot live in a scope block (`single`, `worker`), or when it is a `factory` whose hint says it was declared outside one (`root` marker, 1.2.3). A `factory` inside `scope { }`, `activityScope { }` or any other `ScopeDSL` block stays scoped; `scoped` never counts; `viewModel` is not counted yet. A hint built by a plugin older than 1.2.3 carries no marker, so its factories are not counted until the library is rebuilt.

**What this does not cover**: the requirements *inside* those dependency DSL definitions are not checked against the typed entry's graph (a missing dependency of a library's `single<Service>()` is not reported there). They are validated in the source set that declares the DSL module (Phase 3.1 / A4), which a later release extends to typed entry points.

## Generic DSL Types

Runtime Koin resolves definitions on the **erased raw class** — type parameters are not part of the lookup key. Compile-safety honours that: a `get<Box<X>>()` call is validated against any `Box<*>` provider in the graph, and two `single<Box<A>>()` / `single<Box<B>>()` declarations collide on the same raw class.

```kotlin
val appModule = module {
    single<Navigator<AppKey>>()     // validated as Navigator (raw)
    single<Navigator<MenuKey>>()    // treated as the same definition
}
```

Validating on the raw class is also what makes iOS/Native builds work — emitting the generic type with its free parameter into hint functions used to crash the Kotlin/Native klib signature mangler.

### Discriminating generic instances — use `named<T>()`

When multiple instances of the same generic class must coexist, register a **concrete wrapper type** and key each instance with a type qualifier derived from the generic parameter. This is the pattern used internally by `koin-compose-navigation3`:

```kotlin
// From koin-compose-navigation3
inline fun <reified T : Any> Module.navigation(
    noinline definition: @Composable Scope.(T) -> Unit,
): KoinDefinition<EntryProviderInstaller> {
    // Concrete type EntryProviderInstaller + type qualifier derived from T.
    return _singleInstanceFactory<EntryProviderInstaller>(named<T>(), { ... })
}

// Caller side
module {
    navigation<HomeRoute> { ... }      // keyed by named<HomeRoute>()
    navigation<SettingsRoute> { ... }  // keyed by named<SettingsRoute>()
}

// Resolution uses the same type qualifier
koin.get<EntryProviderInstaller>(named<HomeRoute>())
```

Runtime Koin matches on (raw class + qualifier), and the compile-safety validator respects qualifier matching — so the plugin sees these as two distinct definitions, as expected. Prefer `named<T>()` qualifier-on-concrete-type over `single<Box<X>>()` directly whenever you need to distinguish generic instantiations.

## Configuration

```kotlin
koinCompiler {
    compileSafety = true   // Enable/disable compile-time safety checks (default: true)
    aiAssist = true        // One hint per compilation pointing to the Kotzilla MCP when a Koin diagnostic fires (default: true)
}
```

Safety checks are gated by `KoinPluginLogger.compileSafetyEnabled`, controlled by the `compileSafety` Gradle option.

`aiAssist` appends a single line (once per Kotlin compilation, not per error — a multi-module or
multi-target build can show it more than once) when a `KOIN-…` error or warning is shown (a
compile-safety note hidden without `userLogs` does not count),
pointing to the [Kotzilla MCP Server](https://doc.kotzilla.io/docs/fixIssues/koinMcp), which
classifies Koin errors and walks an AI coding assistant through the fix. Set it to `false` to
suppress the line; it never changes which diagnostics fire.

### Strict safety (incremental compilation bypass)

**Auto-enabled by default** on modules that contain `startKoin`, `koinApplication`, or `@KoinApplication` (the sources the module's compile task compiles, `src/<set>/java` and AGP 9's built-in Kotlin included; in KMP, the target's own source sets, not `commonMain`). The Gradle plugin scans the compilation's source files when the compile task checks whether it is up to date (never at configuration time, so the configuration cache survives source edits), detects the aggregator, and emits a one-line lifecycle log so the decision is visible.

**An explicit value wins (1.2.2).** `strictSafety = true` forces it on everywhere. `strictSafety = false` turns it off, even on a detected aggregator, with a warning: incremental builds may then miss graph changes, while clean and CI builds still validate. A common setup keeps local builds incremental and enforces it on CI:

```kotlin
koinCompiler {
    strictSafety = providers.environmentVariable("CI").isPresent
}
```

`strictSafetyForceOff` is deprecated: from 1.1.0 to 1.2.1, a plain `strictSafety = false` was ignored once an entry point was detected, and this flag was needed to really turn it off.

**Why**: full-graph safety only runs in the aggregator's `compileKotlin`, and Kotlin's IC — today, in K2 with the Build Tools API path that AGP uses — doesn't give the aggregator a reason to re-run when the graph actually changed. Two places where IC's tracking is too coarse for a DI graph:

- **DSL definitions sit inside `module { … }` lambda bodies.** Lambda bodies aren't part of any declaration's ABI, and IC tracks per-declaration changes. So `single<X>() bind I::class` going away produces no signal the aggregator can see — its references to the module class are still valid, IC marks the task UP-TO-DATE, the removed binding goes unverified.

- **`@ComponentScan` works by package, not by source reference.** Adding `@Singleton class NewService` to a scanned package creates a file nothing in the aggregator's source mentions. IC needs a source-level edge to invalidate downstream consumers, and there isn't one — the aggregator never re-scans, never sees the new class.

We already record file-pair links via `ExpectActualTracker` to plug some of this (same primitive Metro uses for its `@BindingContainer` case), but those links only fire when both files participate in a build, and they don't cover newly-introduced files that nothing pointed to before. Forcing the aggregator to re-run is the smallest correct behavior we can produce on top of what K2 IC tells us today — a workaround framed against IC limitations, not a permanent design statement. If K2's IC tracking later grows package-scope edges or surfaces lambda-body changes through a different signal, this auto-enable becomes redundant and we can revisit.

**Cost**: the aggregator's `compileKotlin` task runs every build, which in practice recompiles that whole module every build. On a thin app shell that's seconds; on a large app module it's significant (GH #120). Library and feature modules stay fully incremental. It is also not a full guarantee: when the module list lives in a file other than the entry point, Kotlin IC may still skip the check (GH #117). A dedicated validation task that re-checks the graph without recompiling is planned for 1.3.

| Aggregator style | Detected via |
|---|---|
| DSL (`startKoin { modules(...) }`, `koinApplication { … }`) | `startKoin` / `koinApplication` string in source |
| Annotation (`@KoinApplication`) | `@KoinApplication` string in source |

Not detected: Ktor `install(Koin) { }`, Compose `KoinApplication(configuration = koinConfiguration { })` and `withConfiguration` entry points, which the compiler does treat as authoritative. Set `strictSafety = true` explicitly on those modules.

Has no effect when `compileSafety = false`. See: https://github.com/InsertKoinIO/koin-compiler-plugin/issues/32

### Hidden Koin dependencies (1.2.2)

**The rule: the module that starts Koin depends directly on every module that contributes definitions.** Compile safety validates the graph from what the entry module's compilation can see, which is its compile classpath. A module reached only through an `implementation` dependency of a dependency is on the runtime classpath, not the compile one: its definitions are known only indirectly, through the modules in between, and problems in them can go unreported. Metro sets the same rule for its graphs.

The check is opt-in in 1.2.2. Once enabled, after each JVM and Android Kotlin compile, a `check<Target><Compilation>KoinHiddenDependencies` task compares the compile and runtime dependency graphs and looks for Koin hints in the modules that are only on the runtime classpath (projects, jars and AARs). It reports when the compilation starts Koin: its sources, shared KMP source sets included, contain `startKoin`, `koinApplication` or `@KoinApplication`. Test compilations are checked too.

```
[Koin] :app (debug) starts Koin, but these modules contribute to its Koin graph without being on its compile classpath, so compile safety can't fully check them.
  - project(":core:database")  (via project :app -> project :core:data -> project :core:database)
  Put each on this compilation's compile classpath: a direct implementation dependency (not runtimeOnly), or api(...) on the way.
  hiddenDependencyCheck = "error" in koinCompiler { } fails the build instead; "none" turns this off.
```

```kotlin
koinCompiler {
    hiddenDependencyCheck = "warning" // opt-in; "error" fails the build, "none" (default) leaves it off
}
```

The warning repeats on every build until the dependency is declared. The report is also written to `build/reports/koin/<compilation>/hidden-dependencies.txt` (`<target>/<compilation>` in KMP projects), empty when the check passes. Native, JS and wasm compilations are not checked: KLIB compilations already see their transitive dependencies. Local jars added with `files(...)` or `fileTree(...)` are not checked either: they have no module identity to compare. Off when `compileSafety = false`; any other value than `warning`, `error` or `none` fails the build.

Not detected, so not checked: an entry point the source scan doesn't see, such as Ktor `install(Koin) { }`, Compose `KoinApplication(configuration = koinConfiguration { })`, or a helper in another module that calls `startKoin` for you.

Why opt-in: the check resolves each compilation's compile and runtime classpaths while Gradle plans the build. Without the configuration cache, AGP reports that as "Configuration '…' was resolved during configuration time", and `android.dependencyResolutionAtConfigurationTime.disallow=true` fails the build. A bare `compileKotlin` also needs every module's runtime classpath to resolve, and builds the runtime jars of runtime-only modules (an `assemble` or test run builds them anyway). On a 15-module Android app, a build with no change takes 0.2 to 0.8 s longer. A later version is meant to remove the configuration-time resolution and turn the check on by default. Enable it on the module that starts Koin, or on CI:

```kotlin
koinCompiler {
    hiddenDependencyCheck = providers.environmentVariable("CI").map { "error" }.orElse("none")
}
```

The mechanism is adapted from Metro's hidden-dependency check (Apache 2.0).

---

# Implementation

## Architecture Overview

Validation runs in two IR phases: A3 in Phase 3/3.1, A4 in Phase 3.5/3.6. Phase 1b **collects**
definitions and generates module bodies only — it does not validate (A1/A2 per-module validation
was removed in 1.1.0; see the Validation Scopes section above).

```
IR Phase 0: KoinHintTransformer
  └── Generate bodies for FIR-created hint functions

IR Phase 1: KoinAnnotationProcessor.collectAnnotations()
  └── Discover @Module, @Singleton, @Provided, etc.

IR Phase 1b: KoinAnnotationProcessor.generateModuleExtensions()
  ├── For each module:
  │   ├── collect local definitions
  │   ├── collect cross-module definitions (hints)
  │   └── generate module() function body
  └── expose: collectedModuleClasses, getDefinitionsForModule()

IR Phase 2: KoinDSLTransformer
  ├── Transform single<T>() → single(T::class, null) { T(get()) }
  ├── Collect DslDef definitions for safety graph
  └── Collect PendingCallSiteValidation for A4

IR Phase 2.5: generateDslDefinitionHints()
  └── Generate dsl_single/dsl_factory/... hint functions for cross-module DSL discovery

IR Phase 3: KoinStartTransformer
  ├── visitCall(startKoin<T>)           → extract @KoinApplication modules
  ├── A3: validateFullGraph()           → validate ALL modules combined (incl. DSL definitions)
  └── transform to startKoinWith(modules, lambda)

IR Phase 3.1: validateDslDefinitionGraph()
  └── DSL-only A3 — when startKoin{} exists but no startKoin<T>() / @KoinApplication

IR Phase 3.5: validatePendingCallSites()
  ├── A4: validate get<T>(), inject<T>(), koinViewModel<T>() call sites
  └── Generate callsite(required: T) hints for unresolved types (deferred validation)

IR Phase 3.6: validateCallSiteHintsFromDependencies()
  └── Discover and validate call-site hints from dependency modules
```

## Key Components

### BindingRegistry (`ir/BindingRegistry.kt`)

The validation engine. `validateModule()` is self-contained — it builds provided types from the definitions passed in, so it can be called per-module or on a combined graph.

**Data types:**

```kotlin
// Identifies a type in the DI container
data class TypeKey(
    val classId: ClassId?,    // for cross-module matching
    val fqName: FqName?       // for display and fallback matching
)

// A parameter that needs a dependency
data class Requirement(
    val typeKey: TypeKey,
    val paramName: String,
    val isNullable: Boolean,
    val hasDefault: Boolean,
    val isInjectedParam: Boolean,
    val isLazy: Boolean,
    val isList: Boolean,
    val isProperty: Boolean,
    val qualifier: QualifierValue?
)

// A definition that provides a type
data class ProvidedBinding(
    val typeKey: TypeKey,
    val qualifier: QualifierValue?,
    val scopeClass: IrClass?,
    val bindings: List<TypeKey>,      // auto-bound interfaces
    val requirements: List<Requirement>,
    val sourceName: String
)
```

**Core method — `validateModule()`:**

```
validateModule(moduleName, definitions, parameterAnalyzer, qualifierExtractor)
  │
  ├── 1. Build provided types set
  │   For each definition:
  │     ├── add definition's own type (e.g. Repository)
  │     └── add auto-bound interfaces (e.g. IRepository)
  │
  ├── 2. Validate each definition's requirements
  │   For each definition → for each constructor parameter:
  │     ├── ParameterAnalyzer classifies it as Requirement
  │     ├── Requirement.requiresValidation() filters out safe params
  │     ├── skip if @Provided (ProvidedTypeRegistry) or whitelisted (WHITELISTED_TYPES)
  │     └── findProvider() searches the provided set
  │         ├── match by FqName or ClassId
  │         ├── match qualifier (StringQualifier or TypeQualifier)
  │         └── check scope visibility
  │
  └── 3. Report missing dependencies
      └── reportMissingDependency() with hints for similar bindings
```

**Scope visibility rules:**
- Root-scope providers (no `@Scope`) → visible to all consumers
- Same-scope providers → visible within their scope
- Cross-scope → **not visible** (ERROR)

### ParameterAnalyzer (`ir/ParameterAnalyzer.kt`)

Converts IR function/constructor parameters into `Requirement` objects. Mirrors `KoinArgumentGenerator` logic but produces data instead of IR code.

Classification rules:
- `@InjectedParam` → `isInjectedParam=true` → skip validation
- `@Property("key")` → `isProperty=true` → skip validation
- `Lazy<T>` → `isLazy=true`, unwraps to `T` for type matching
- `List<T>` → `isList=true` → skip validation
- `T?` → `isNullable=true` → skip validation
- Default value + no qualifier + `skipDefaultValues` → skip validation
- Everything else → **requires validation**

### ProvidedTypeRegistry (`ProvidedTypeRegistry.kt`)

Stores FQ names of types annotated with `@Provided`. Checked during validation alongside the hardcoded whitelist. Populated during Phase 1 (`collectAnnotations()`), cleared between compilation units.

### QualifierExtractor (`ir/QualifierExtractor.kt`)

Reads qualifier annotations from parameters and definitions. Returns `QualifierValue`:

```kotlin
sealed class QualifierValue {
    data class StringQualifier(val name: String)   // @Named("x"), @Qualifier(name="x")
    data class TypeQualifier(val irClass: IrClass)  // @Qualifier(MyType::class)
}
```

Supports: `@Named` (Koin, jakarta, javax), `@Qualifier` (Koin), and custom qualifier annotations.

### ConfigurationUtils (`ir/ConfigurationUtils.kt`)

`hasConfigurationAnnotation(irClass: IrClass): Boolean` — checks whether a module class carries
`@Configuration`, for module-discovery purposes (`KoinStartTransformer`). The label-extraction
helper this doc used to show here (`extractConfigurationLabels`) was deleted in 1.1.0 along with
the per-module A2 validation it only existed to feed.

### AnnotationModels (`ir/AnnotationModels.kt`)

Unified `Definition` sealed class enables polymorphic handling:

```kotlin
sealed class Definition {
    class ClassDef(val irClass: IrClass, ...)              // annotated class
    class FunctionDef(val irFunction: IrSimpleFunction, ...) // annotated function in @Module
    class TopLevelFunctionDef(val irFunction: IrSimpleFunction, ...) // annotated top-level function
    class DslDef(val irClass: IrClass, ...)                // DSL definition (single<T>, factory<T>)
    class ExternalFunctionDef(...)                          // cross-module function from hints

    abstract val definitionType: DefinitionType
    abstract val returnTypeClass: IrClass   // the provided type
    abstract val bindings: List<IrClass>    // auto-bound interfaces
    abstract val scopeClass: IrClass?       // scope, if scoped
}
```

- **DslDef** — collected during Phase 2 (`KoinDSLTransformer`) when DSL calls like `single<T>()` or `factory<T>()` are transformed. Participates in A3 (Phase 3/3.1) and A4 (Phase 3.5) validation as both provider and consumer.
- **ExternalFunctionDef** — provider-only: a tagged top-level function (`@Singleton fun provide...()`) that another module's `module()` registers, read from that module's hints. Only contributes to the provided types set. An orphan function a `@ComponentScan` reaches in another Gradle module is a `TopLevelFunctionDef` instead (since 1.2.4): the scanning module registers it and reads its requirements off the function.

## `@Configuration` Label Discovery (module discovery, not a validation pass)

`@Configuration`-labeled modules are auto-discovered and unioned into the entry point's module set
in `KoinStartTransformer` — this is the same mechanism that used to *also* expand per-module
validation visibility (the deleted A2). `KoinConfigurationRegistry` is a System property-based
registry populated during FIR phase, mapping labels to module FQ names across the FIR/IR classloader
boundary; `KoinStartTransformer` reads it to assemble the full module list, which then goes through
the single A3 full-graph validation below — there is no separate sibling-visibility validation step
anymore.

## A3: startKoin Full-Graph Validation

In `KoinStartTransformer.visitCall()`, after discovering all modules from `@KoinApplication`:

```kotlin
if (KoinPluginLogger.compileSafetyEnabled && moduleClasses.isNotEmpty() && annotationProcessor != null) {
    validateFullGraph(appClass, moduleClasses)
}
```

`validateFullGraph()` collects ALL definitions from ALL modules via `annotationProcessor.getDefinitionsForModule()`, includes DSL definitions (`DslDef`) passed from Phase 2, and runs `BindingRegistry.validateModule()` on the union.

The `annotationProcessor` reference is passed from `KoinIrExtension` (Phase 1 → Phase 3).

## Hints on KLIB targets (Native, wasm, JS)

Most hints (`componentscan_*`, `dsl_*`, `injectedparams_*`, `callsite`, `funcreqs_*`) are built in IR and registered with `registerFunctionAsMetadataVisible`. KLIB metadata only carries such a declaration for the `FirFile` that contains it, and only files of the FIR output are serialized (KT-79565, Kotlin 2.4.20; before that, only when another FIR-output file shared the hints package). A synthetic hint file is never in the FIR output, so those hints were silently dropped from KLIBs (#105, #106, #113).

On non-JVM platforms, `KoinModuleFirGenerator` declares a private `org.koin.plugin.hints.koin_hints_anchor()` in a generated file (`KoinHintsAnchor.kt`), in the compilation's root session only. `addHintFunctions` (`ir/HintFiles.kt`) attaches every IR-built hint to that file. On JVM there is no anchor: each batch keeps its own synthetic file, compiled to its own class and regenerated wholesale, so incremental compilation never leaves a removed hint behind.

Regression check: `playground-apps/app-kmp-klib-hints` (`./verify.sh <plugin version> <kotlin versions…>`).

## Cross-module DSL hint discovery

`DslHintGenerator.discoverDslDefinitionTypes()` scans the classpath for `dsl_single`/`dsl_factory`/`dsl_scoped`/`dsl_viewModel`/`dsl_worker` hint functions in `org.koin.plugin.hints` and returns the FQNames of every provided type encoded across their parameters. This is what surfaces upstream DSL `module { single<X>() }` definitions to consumer modules.

Two call sites in the aggregator consume the result:

- **Phase 3.5** (`CallSiteValidator.validatePendingCallSites`) — unions the hint types into A4's known-types set, so `koin.get<X>()` resolves against DSL modules loaded via `modules(dslModule)` at the `startKoin<T> { … }` call (see [Mixing `@KoinApplication` with DSL modules](#mixing-koinapplication-with-dsl-modules)).
- **Phase 3.6** (`CallSiteValidator.validateCallSiteHintsFromDependencies`) — same set used to validate `callsite(required: T)` hints from downstream modules.

Both fire in the same compile, so `discoverDslDefinitionTypes()` is memoized via a `by lazy` on `DslHintGenerator` (instantiated once per `KoinIrExtension.generate()`). The underlying `IrPluginContext.referenceFunctions(CallableId)` scan runs once; subsequent calls return the cached `Set<String>`.

## Test Coverage

### Unit Tests

- `BindingRegistryTest` — 26 tests covering: type matching, qualifier matching, scope visibility, nullable/lazy/list/injectedParam/default skipping, missing dependency detection
- `KoinAnnotationFqNamesTest` — annotation FQName correctness

### Box Tests (runtime verification)

In `testData/box/safety/`:

| Test | Validates |
|------|-----------|
| `complete_graph.kt` | All deps satisfied → no error, runs OK |
| `nullable_ok.kt` | Nullable params skip validation |
| `injected_param_ok.kt` | `@InjectedParam` skips validation |
| `default_value_ok.kt` | Default values skip validation |
| `lazy_valid.kt` | `Lazy<T>` with T available → OK |
| `list_ok.kt` | `List<T>` skips validation |
| `qualifier_match.kt` | `@Named` qualifier matching works |
| `scoped_visibility.kt` | Scope visibility rules |
| `module_includes_visible.kt` | included modules' definitions are visible in the assembled graph |
| `configuration_group.kt` | `@Configuration` siblings share definitions once unioned at an entry point |
| `startkoin_full_graph.kt` | A3: `startKoin<T>` validates full graph |

### Diagnostic Tests (compilation error verification)

In `testData/diagnostics/`:

| Test | Validates |
|------|-----------|
| `missing_dependency.kt` | Missing non-nullable dep → ERROR |
| `lazy_missing.kt` | `Lazy<T>` with T missing → ERROR |
| `qualifier_mismatch.kt` | Wrong qualifier → ERROR with hint |
| `scoped_cross_scope.kt` | Cross-scope dependency → ERROR |
| `configuration_label_mismatch.kt` | Different `@Configuration` labels, no entry point (leaf) → silent, no diagnostic (1.1.0) |
| `startkoin_missing.kt` | A3: full graph still missing dep → ERROR |

Each diagnostic test has `.fir.txt` (FIR golden file) and `.errors.txt` (error message golden file) for regression testing.

## Current Status and Roadmap

| Phase | Scope | Status |
|-------|-------|--------|
| ~~A1~~ | ~~Per-module (local + includes)~~ | **Removed (1.1.0)** — see Validation Scopes above |
| ~~A2~~ | ~~`@Configuration` group siblings~~ | **Removed (1.1.0)** — see Validation Scopes above |
| A3 | `startKoin<T>` full graph — now the **sole** verifier | Done |
| A4 | Call-site validation (`get<T>()`, `inject<T>()`, `koinViewModel<T>()`) | Done |
| B | DSL calls (`single<T>()`, `factory<T>()`) in safety graph | Done |
| C | Cross-Gradle-module (definitions from dependency JARs via hints) | Done |
| C2 | Cross-module function hint metadata (qualifier, scope, bindings) | Done |
| D | `@Property`/`@PropertyValue` matching | Done |

**Phase B — supported DSL forms at a glance:**

| DSL form | Requirement validation | Notes |
|----------|------------------------|-------|
| `single<T>()`, `factory<T>()`, `viewModel<T>()`, `worker<T>()`, `scoped<T>()` (primary-constructor form) | Full — structured requirement graph | Standard shape, covered since Phase B |
| `create(::T)` inside `scope { }` / `scoped { }` | Full — the referenced function/constructor's own parameters are structured requirements | |
| `singleOf(::T)`, `factoryOf(::T)`, `scopedOf(::T)`, `viewModelOf(::T)` (`org.koin.core.module.dsl`) | Full — same function-reference shape as `create(::T)` | Supports `named()`/`named<T>()` qualifiers |
| Hand-written lambda body other than `create(::T)` (e.g. `single<T> { someExpression }`) | Partial — provider type and `.bind<Interface>()`/`binds(...)` targets tracked, but no structured requirement edges | See opaque-lambda note below |

**Phase B notes:** DSL definitions (`single<T>()`, `factory<T>()`, etc.) are collected as `DslDef` during Phase 2 and participate in the safety graph. Phase 3.1 validates their constructor parameters when no `startKoin<T>()` / `@KoinApplication` is present. Phase 2.5 generates DSL definition hints (`dsl_single`, `dsl_factory`, etc.) for cross-module discovery.

**Phase B — Koin's own constructor-shorthand DSL is requirement-validated too:** `singleOf`/
`factoryOf`/`scopedOf`/`viewModelOf` (`org.koin.core.module.dsl`) resolve to one
function reference regardless of arity — the same shape `create(::T)` already resolves — so
their requirements ARE derived from the referenced constructor/function's own parameters (see
`KoinDSLTransformer.collectConstructorShorthandDef`), exactly like `single<T>()`/`create(::T)`.

**Phase B — the one remaining opaque shape: a hand-written DSL lambda body other than
`create(::T)`** (e.g. `single<T> { someExpression }`). The plugin never introspects or regenerates
free-form lambda code, so it does not derive a structured requirement list for it — the provided
type and any `.bind<Interface>()`/`binds(...)` targets are still fully tracked, but this
definition contributes no edges to the requirement graph. This has one real, narrow consequence: a
circular dependency running *through* such a definition (KOIN-D004) goes undetected, since cycle
detection needs the structured graph. It does **not** mean the lambda's dependencies go unchecked:
a literal `get<X>()`/`inject<X>()`/`getOrNull<X>()` call written inside it is still an ordinary
Koin resolution call, tracked exactly like `by inject()` or `koinViewModel()` anywhere else in the
codebase (Phase A4) — a genuinely missing dependency behind it is a hard `KOIN-D001`/`D002`/`D003`,
not a silent gap. (`GeneratedResolutionCallRegistry` is what keeps this from also flagging the
plugin's *own* generated `get()` calls inside annotation-derived/`single<T>()`-derived bodies as
redundant call sites — see `KoinArgumentGenerator`/`KoinDSLTransformer.collectCallSiteIfResolutionFunction`.)
If you need full structural validation *including* cycle detection, use `single<T>()`/`factory<T>()`/
`create(::T)`/`singleOf(::T)` (optionally chained with `.bind<Interface>()`) instead of a
hand-written lambda body.

**Phase A4 notes:** Call sites are collected during Phase 2 and validated in Phase 3.5. Unresolved call sites in feature modules generate `callsite(required: T)` hint functions for deferred validation by the app module in Phase 3.6.

### Phase C: Known Limitations

Cross-module **class** definitions have full metadata (annotations are available from JAR metadata). A scanned cross-module **top-level function** is resolved through its hint's `funcref_` parameter and read like a local one (since 1.2.4); its qualifier comes from the hint, since a custom `@Qualifier` doesn't survive in metadata. Function providers read from another module's hints (`ExternalFunctionDef`) carry their metadata in hint parameters (C2):

| Metadata | Encoding | Status |
|----------|----------|--------|
| `@Named`/`@Qualifier` | `qualifier_<name>` or `qualifierType` hint param | Done |
| `@Scope(MyScope::class)` | `scope` hint parameter | Done |
| Bindings (supertypes) | `binding0`, `binding1`, ... hint params | Done |

A scanned function is matched on its **own package**, like a local one: `@ComponentScan("infra")` finds `@Singleton fun provideRepo(): domain.Repository` declared in `infra`.
