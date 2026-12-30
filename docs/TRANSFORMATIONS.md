# Koin Compiler Plugin - Transformation Examples

Complete reference of all transformations performed by the plugin.

## Table of Contents

1. [DSL Syntax Transformations](#1-dsl-syntax-transformations)
2. [Annotation Transformations](#2-annotation-transformations)
3. [Parameter Handling](#3-parameter-handling)
4. [Module Injection](#4-module-injection)
5. [Scope Handling](#5-scope-handling)

---

## 1. DSL Syntax Transformations

### 1.1 Reified Type Parameter Syntax: `single<T>()`

**Input** (user code):
```kotlin
val myModule = module {
    single<MyService>()
}
```

**Output** (after transformation):
```kotlin
val myModule = module {
    buildSingle(MyService::class, null) { scope, params ->
        MyService(scope.get(), scope.getOrNull())
    }
}
```

**Processed by**: `KoinDSLTransformer.handleTypeParameterCall()`

### 1.2 All DSL Functions (Reified Type Syntax)

| Input | Output |
|-------|--------|
| `single<T>()` | `buildSingle(T::class, null) { scope, params -> T(...) }` |
| `factory<T>()` | `buildFactory(T::class, null) { scope, params -> T(...) }` |
| `viewModel<T>()` | `buildViewModel(T::class, null) { scope, params -> T(...) }` |
| `worker<T>()` | `buildWorker(T::class, null) { scope, params -> T(...) }` |
| `scoped<T>()` | `buildScoped(T::class, null) { scope, params -> T(...) }` |

**Note:** Constructor reference syntax `single(::T)` is NOT implemented. Use `single<T>()` instead.

### 1.3 Scope.create() (Constructor Reference)

**Input**:
```kotlin
val instance = koin.scope.create(::MyService)
```

**Output**:
```kotlin
val instance = MyService(koin.scope.get(), koin.scope.get())
```

**Processed by**: `KoinDSLTransformer.handleScopeCreate()`

`create()` only works with a `::constructor` or `::function` reference. Any other argument (a value
of function type, an anonymous function) fails the build with `KOIN-S002`: the call cannot be
generated, and the stub it would leave in place throws at runtime. A project's own `create`
extension on `Scope`, called with such an argument, does not get this error.

This is the only place where constructor reference syntax is **rewritten into codegen**. Koin's own
`singleOf(::T)`/`factoryOf(::T)`/`scopedOf(::T)`/`viewModelOf(::T)` and `Scope.new(::T)` also use
constructor-reference syntax and are left untouched (they already resolve their own args at
runtime) — the plugin only adds compile-time dependency *validation* for those forms, it doesn't
transform them. See [COMPILE_TIME_SAFETY.md](COMPILE_TIME_SAFETY.md#phase-b-supported-dsl-forms-at-a-glance)
for validation coverage per form.

---

## 2. Annotation Transformations

These transformations are handled by `KoinAnnotationProcessor` which fills the body of the FIR-generated `.module` property.

### 2.1 @Singleton / @Single

**Input**:
```kotlin
@Module @ComponentScan
class MyModule

@Singleton
class MyService(val repo: Repository)
```

**Generated** (fills FIR-generated property body):
```kotlin
val MyModule.module: Module get() = module {
    buildSingle(MyService::class, null) { scope, params ->
        MyService(scope.get())
    }
}
```

### 2.2 @Factory

**Input**:
```kotlin
@Factory
class MyService(val repo: Repository)
```

**Generated**:
```kotlin
buildFactory(MyService::class, null) { scope, params ->
    MyService(scope.get())
}
```

### 2.3 @KoinViewModel

**Input**:
```kotlin
@KoinViewModel
class MyViewModel(val repo: Repository) : ViewModel()
```

**Generated**:
```kotlin
buildViewModel(MyViewModel::class, null) { scope, params ->
    MyViewModel(scope.get())
}
```

### 2.4 @KoinWorker

**Input**:
```kotlin
@KoinWorker
class MyWorker(
    context: Context,
    params: WorkerParameters,
    val api: ApiService
) : CoroutineWorker(context, params)
```

**Generated**:
```kotlin
buildWorker(MyWorker::class, null) { scope, params ->
    MyWorker(scope.get(), scope.get(), scope.get())
}.bind(ListenableWorker::class)
```

### 2.5 @Scoped

**Input**:
```kotlin
@Scope(SessionScope::class)
@Scoped
class SessionData(val userId: String)
```

**Generated** (in module body):
```kotlin
scope<SessionScope> {
    buildScoped(SessionData::class, null) { scope, params ->
        SessionData(scope.get())
    }
}
```

`@Scoped` needs a scope: `@Scope(MyScope::class)`, `@Scope(name = "...")` or a scope archetype (5.2). Without one, no definition is generated and the plugin reports `KOIN-W017`.

### 2.6 Top-Level Functions

Top-level functions can be annotated with definition annotations and discovered by `@ComponentScan`, just like annotated classes. Function parameters are used for dependency injection (similar to constructor parameters for classes).

**Input**:
```kotlin
package com.example

// Top-level functions with annotations
@Singleton
fun provideDatabase(): DatabaseService = PostgresDatabase()

@Factory
fun provideCache(db: DatabaseService): CacheService = RedisCache(db)

@Single
@Named("http")
fun provideHttpClient(): NetworkClient = OkHttpClient()

@Factory
fun provideServiceFacade(db: DatabaseService, cache: CacheService): ServiceFacade =
    ServiceFacade(db, cache)

// Module that scans the package
@Module
@ComponentScan("com.example")
class AppModule
```

**Generated** (fills FIR-generated property body):
```kotlin
val AppModule.module: Module get() = module {
    // From @Singleton fun provideDatabase()
    buildSingle(DatabaseService::class, null) { scope, params ->
        provideDatabase()
    }

    // From @Factory fun provideCache()
    buildFactory(CacheService::class, null) { scope, params ->
        provideCache(scope.get())
    }

    // From @Single @Named("http") fun provideHttpClient()
    buildSingle(NetworkClient::class, named("http")) { scope, params ->
        provideHttpClient()
    }

    // From @Factory fun provideServiceFacade()
    buildFactory(ServiceFacade::class, null) { scope, params ->
        provideServiceFacade(scope.get(), scope.get())
    }
}
```

**Key differences from class-based definitions:**
- Function return type determines the binding type (not class type)
- Function parameters are injected via `scope.get()` (like constructor parameters)
- No dispatch receiver needed (top-level functions are called directly)
- All parameter annotations work: `@Named`, `@InjectedParam`, `@Property`, nullable, `Lazy<T>`, `List<T>`
- Bindings are explicit only (`binds = [...]`): a function's return type isn't auto-bound to its supertypes

**From another Gradle module** (since 1.2.4): a public top-level function that no `@ComponentScan` of its own module covers is registered by the module that scans its package, as a scanned class is. Matching uses the function's own package. A type the scanning module already provides, a binding included, stays its own: the function is not registered for it (`@Singleton class SystemClock : Clock` keeps `Clock` from `@Singleton fun provideClock(): Clock`), and a function that only binds it is registered without that binding. A module or DSL definition registered by hand for such a function now duplicates it: remove it. Only a public function is registered: an `internal` or `private` one is neither registered nor counted, so a definition that needs it gets KOIN-D001. A library built with a plugin before 1.2.4 doesn't name its functions in its hints: rebuild it, or its functions are missing too.

**With parameter annotations**:
```kotlin
@Factory
fun provideApiClient(
    @Named("prod") baseUrl: String,
    @InjectedParam userId: String,
    @Property("api.timeout") timeout: Int,
    cache: CacheService?  // nullable = getOrNull()
): ApiClient = ApiClient(baseUrl, userId, timeout, cache)
```

**Generated**:
```kotlin
buildFactory(ApiClient::class, null) { scope, params ->
    provideApiClient(
        scope.get(named("prod")),
        params.get(),
        scope.getProperty("api.timeout"),
        scope.getOrNull()
    )
}
```

---

## 3. Parameter Handling

These parameter transformations apply to BOTH DSL syntax (`single<T>()`) and annotation syntax (`@Singleton`).

### 3.1 @Named on Class

**Input**:
```kotlin
@Singleton
@Named("production")
class ProductionService : Service
```

**Output**:
```kotlin
buildSingle(ProductionService::class, named("production")) { scope, params ->
    ProductionService()
}.bind(Service::class)
```

### 3.2 @Named on Parameter

**Input**:
```kotlin
@Singleton
class Consumer(@Named("production") val service: Service)
```

**Output**:
```kotlin
buildSingle(Consumer::class, null) { scope, params ->
    Consumer(scope.get(named("production")))
}
```

### 3.3 @Qualifier with Type

Type-based qualifiers use a class reference instead of a string.

**Input (on class)**:
```kotlin
@Singleton
@Qualifier(ProductionConfig::class)
class ProductionService : Service
```

**Output**:
```kotlin
buildSingle(ProductionService::class, typeQualifier<ProductionConfig>()) { scope, params ->
    ProductionService()
}.bind(Service::class)
```

**Input (on parameter)**:
```kotlin
@Singleton
class Consumer(@Qualifier(ProductionConfig::class) val service: Service)
```

**Output**:
```kotlin
buildSingle(Consumer::class, null) { scope, params ->
    Consumer(scope.get(typeQualifier<ProductionConfig>()))
}
```

### 3.4 Custom `@Qualifier` Annotation

An annotation class meta-annotated with `@Qualifier` (or `@Named`) becomes a reusable qualifier. When the annotation carries **no value**, the plugin emits a **type qualifier** keyed on the annotation class, so it resolves the same way as `named<TheAnnotation>()` at runtime.

**Input**:
```kotlin
@Qualifier
annotation class BaseUrl

@Singleton
@BaseUrl
fun provideBaseUrl(): String = "https://api.example.com"

@Singleton
class Client(@BaseUrl val url: String)
```

**Output**:
```kotlin
buildSingle(String::class, typeQualifier<BaseUrl>()) { scope, params ->
    provideBaseUrl()
}

buildSingle(Client::class, null) { scope, params ->
    Client(scope.get(typeQualifier<BaseUrl>()))
}
```

**Runtime lookup** — either form works:
```kotlin
koin.get<String>(named<BaseUrl>())          // reified TypeQualifier
koin.get<String>(typeQualifier<BaseUrl>())  // explicit TypeQualifier
```

**With a discriminating value** — custom qualifiers that carry an enum or string arg stay string-keyed (the value is what differentiates instances):

```kotlin
@Qualifier
annotation class Dispatcher(val kind: Dispatchers)
enum class Dispatchers { IO, DEFAULT }

@Singleton
@Dispatcher(Dispatchers.IO)
fun provideIo(): CoroutineDispatcher = Dispatchers.IO
// → buildSingle(CoroutineDispatcher::class, named("pkg.Dispatchers.IO")) { ... }
```

Resolved at runtime with `named("pkg.Dispatchers.IO")`.

### 3.5 @InjectedParam

**Input**:
```kotlin
@Factory
class MyClass(@InjectedParam val id: Int, val service: Service)
```

**Output**:
```kotlin
buildFactory(MyClass::class, null) { scope, params ->
    MyClass(params.get(), scope.get())
}
```

**Usage**: `koin.get<MyClass> { parametersOf(42) }`

### 3.4 @Property

**Input**:
```kotlin
@Singleton
class Config(
    @Property("server.url") val serverUrl: String,
    @Property("server.port") @PropertyValue("8080") val port: String
)
```

**Output**:
```kotlin
buildSingle(Config::class, null) { scope, params ->
    Config(
        scope.getProperty("server.url"),
        scope.getProperty("server.port", "8080")
    )
}
```

### 3.5 @ScopeId

**Input**:
```kotlin
@Factory
class ProfileService(@ScopeId(name = "user_session") val session: UserSession)
```

**Output**:
```kotlin
buildFactory(ProfileService::class, null) { scope, params ->
    ProfileService(scope.getScope("user_session").get())
}
```

### 3.6 Scope Parameter

**Input**:
```kotlin
@Scope(SessionScope::class)
@Scoped
class ScopedService(val scope: Scope)
```

**Output**:
```kotlin
scope<SessionScope> {
    buildScoped(ScopedService::class, null) { scope, params ->
        ScopedService(scope)  // passes the scope receiver directly
    }
}
```

### 3.7 Nullable Parameters

**Input**:
```kotlin
@Singleton
class MyService(val required: A, val optional: B? = null)
```

**Output**:
```kotlin
buildSingle(MyService::class, null) { scope, params ->
    MyService(scope.get(), scope.getOrNull())
}
```

### 3.6 Lazy Parameters

**Input**:
```kotlin
@Singleton
class MyService(val lazyDep: Lazy<HeavyService>)
```

**Output**:
```kotlin
buildSingle(MyService::class, null) { scope, params ->
    MyService(scope.inject())
}
```

### 3.7 List Parameters

**Input**:
```kotlin
@Singleton
class Aggregator(val handlers: List<Handler>)
```

**Output**:
```kotlin
buildSingle(Aggregator::class, null) { scope, params ->
    Aggregator(scope.getAll())
}
```

### 3.8 Default Value Handling

When `skipDefaultValues` is enabled (default: `true`), parameters with Kotlin default values skip DI injection and use the default value instead. This only applies to non-nullable parameters without explicit annotations.

**Input**:
```kotlin
class ServiceWithDefault(val a: A, val name: String = "default", val count: Int = 42)
single<ServiceWithDefault>()
```

**Output** (with `skipDefaultValues = true`):
```kotlin
buildSingle(ServiceWithDefault::class, null) { scope, params ->
    ServiceWithDefault(scope.get())  // name and count use Kotlin defaults
}
```

**Output** (with `skipDefaultValues = false`):
```kotlin
buildSingle(ServiceWithDefault::class, null) { scope, params ->
    ServiceWithDefault(scope.get(), scope.get(), scope.get())  // all params injected
}
```

**Rules**:
- Non-nullable + default value + no annotation = **skip injection** (use default)
- Nullable + default value = **still inject** via `getOrNull()`
- Annotated + default value (`@Named`, `@Qualifier`, etc.) = **still inject**

### 3.9 Complete Parameter Decision Table

| Parameter Type | Annotation | Default Value | Generated Call |
|----------------|------------|:---:|----------------|
| `T` (non-nullable) | - | No | `scope.get()` |
| `T` (non-nullable) | - | Yes | *(skipped - uses Kotlin default)* |
| `T?` (nullable) | - | No | `scope.getOrNull()` |
| `T?` (nullable) | - | Yes | `scope.getOrNull()` |
| `T` | `@Named("x")` | No | `scope.get(named("x"))` |
| `T` | `@Named("x")` | Yes | `scope.get(named("x"))` |
| `T?` | `@Named("x")` | No | `scope.getOrNull(named("x"))` |
| `T` | `@Qualifier(X::class)` | No | `scope.get(typeQualifier<X>())` |
| `T?` | `@Qualifier(X::class)` | No | `scope.getOrNull(typeQualifier<X>())` |
| `T` | `@InjectedParam` | No | `params.get()` |
| `T?` | `@InjectedParam` | No | `params.getOrNull()` |
| `String` | `@Property("key")` | No | `scope.getProperty("key")` |
| `String` | `@Property("key") @PropertyValue("default")` | No | `scope.getProperty("key", "default")` |
| `Lazy<T>` | - | No | `scope.inject()` |
| `Lazy<T>` | `@Named("x")` | No | `scope.inject(named("x"))` |
| `Lazy<T>` | `@Qualifier(X::class)` | No | `scope.inject(typeQualifier<X>())` |
| `List<T>` | - | No | `scope.getAll()` |
| `T` | `@ScopeId(name = "x")` | No | `scope.getScope("x").get()` |
| `T` | `@ScopeId(X::class)` | No | `scope.getScope("fqName").get()` |
| `T` | `@Provided` | No | `scope.get()` *(validation skipped)* |
| `Scope` | *(auto-detected)* | No | `scope` *(receiver passed directly)* |

> **Note**: The "Default Value = Yes, skipped" behavior requires `skipDefaultValues = true` (the default). When disabled, all parameters are injected regardless of default values.

---

## 4. Module Injection

### 4.1 startKoin<T>()

**Input**:
```kotlin
@KoinApplication(modules = [MyModule::class, OtherModule::class])
object MyApp

fun main() {
    startKoin<MyApp> {
        printLogger()
    }
}
```

**Output**:
```kotlin
fun main() {
    startKoinWith(listOf(MyModule().module, OtherModule().module)) {
        printLogger()
    }
}
```

**Processed by**: `KoinStartTransformer`

### 4.2 koinApplication<T>()

**Input**:
```kotlin
@KoinApplication(modules = [MyModule::class])
object MyApp

val koin = koinApplication<MyApp> {
    printLogger()
}.koin
```

**Output**:
```kotlin
val koin = koinApplicationWith(listOf(MyModule().module)) {
    printLogger()
}.koin
```

#### JVM module deduplication

On JVM, `startKoin<App>()` and `koinApplication<App>()` construct each `@Module` class once
per start (default since 1.3). To construct a module at each include, as before, turn it off:

```kotlin
koinCompiler {
    flattenModules = false
}
```

Without the Gradle plugin, pass `-P plugin:io.insert-koin.compiler.plugin:flattenModules=false`.
Deduplication across Gradle modules needs the application and its libraries compiled with
the option on.

This optimization does not change what compiles, with one exception: a method close
to the JVM size limit, described below. A program that does not compile without the
option does not compile with it, and a program that compiles without it gives the same
result with it, apart from the deduplication described below. One known issue of the
standard path goes the other way: a `private` provider function in a module that has
includes fails at runtime with `NoSuchMethodError` without the option, and works with it.
Declare
each `@Module` as a top-level type. On JVM, a nested module, including an annotated
companion object, fails without the option (`Function has no body`). With the option,
the compiler reports `KOIN-D009` at the module's declaration instead. Move the
annotation and its providers to a top-level class or object and update the module
references. On other targets the option has no effect.

With the option enabled, a repeated module class is constructed once per start, at its
last position in registration order. For example, if both `Left` and `Right` include
`Shared`, the order becomes `Left, Right, Shared`. The definition that wins an override
does not change: it is still the one from the last module to define the type. Collection
walks the graph backwards,
so constructor side effects can run in a different order. Repeated initializers and
eager registrations can run fewer times. Kotlin objects retain their usual lifetime.
If a provider reads instance state, even the winning definition can return a
different value. For example, a module that numbers each new instance can supply
`id = 2` after two registrations by default and `id = 1` after deduplication.
This is intentional. Turn the option off if that state matters.

A dependency without a collector loads through its standard `module()` function.
Deduplication stops at that subtree. The other roots and includes can still use
collectors. To retain every registration, turn the option off.
`withConfiguration<App>()` and `koinConfiguration<App>()` always keep the standard
path so an application that disallows overrides can reject duplicate definitions.

**Keep the includes graph acyclic.** If X includes Y and Y includes X, one root can
appear to work with deduplication enabled while starting from the other root can
throw `StackOverflowError`. During generation one edge can fall back to the standard
recursive `module()` call before the other collector exists. With the option off,
both roots recurse. Remove the cycle, for example by moving the shared
definitions to a third module.

The JVM limits each method's code to 65,535 bytes. The plugin estimates what each
collected root or include costs: about 70 bytes, plus 2 per constructor argument its
receiver passes, defaults included. For calls that need collection, it emits the
collection inline while the estimate for a source file stays within 64 roots without
arguments (about 4.5 KiB). A call crossing that budget and subsequent collected calls
each get a separate local function. This keeps several large starts from expanding
into one method. Each invocation gets fresh collections.

A start inside an inline function always keeps the standard list. Its code is copied into
every caller, possibly in another module: collected code there would call collector
members, or a local function through a public synthetic accessor, that a library
recompiled without the option no longer has.

A typed start, or a module's direct includes, estimated above 768 roots without
arguments (about 53 KiB) keeps the standard path: the standard list for a start, the
standard `module()` for a module's whole subtree. Duplicates count.

Inline collection costs the calling method about 70 bytes per root, against about 15
with the standard list. A method within a few KiB of the limit can therefore compile
without the option and fail with it: move the start to its own function. The standard
path itself can still exceed the limit: split very large methods or group roots into
smaller modules if needed.

**Published libraries.** With the option on, JVM module classes and objects get public
synthetic methods. Binary compatibility tools can list `__koinCollectModules`
and, for modules with includes, `__koinOwnModule` in the library's API dump.
Non-final owners have a class-specific suffix. Interfaces keep the standard path.
Review these additions before publishing, or turn the option off to keep the API dump
unchanged. A consumer can use the generated standard extension even when only the
library has the option on.

Libraries and applications compiled by different plugin versions, with or without the
option, always start. A caller that finds no collector of the expected shape, when it
compiles or when it runs, loads that module through its standard `module()`. Across
them, deduplication is best effort: a module can be constructed more than once. The
definition that wins an override does not depend on the mix: only earlier occurrences of
a module are skipped, and registration order is kept.

### 4.3 koinConfiguration<T>()

**Input**:
```kotlin
@KoinApplication(modules = [MyModule::class])
object MyApp

val config = koinConfiguration<MyApp>()
```

**Output**:
```kotlin
val config = koinConfigurationWith(listOf(MyModule().module))
```

**Usage**: Use with `includes()` to add configuration to a `koinApplication`:
```kotlin
val koin = koinApplication {
    includes(koinConfiguration<MyApp>())
}.koin
```

### 4.4 KoinApplication.withConfiguration<T>()

**Input**:
```kotlin
@KoinApplication(modules = [MyModule::class])
object MyApp

val koin = koinApplication {
    printLogger()
    withConfiguration<MyApp>()
}.koin
```

**Output**:
```kotlin
val koin = koinApplication {
    printLogger()
    withConfigurationWith(listOf(MyModule().module))
}.koin
```

**Note**: `withConfiguration<T>()` is an extension on `KoinApplication` that modifies the application in place.

### 4.5 Auto-Discovery (@Configuration)

**Input**:
```kotlin
@Module @ComponentScan @Configuration
class FeatureModule

@KoinApplication  // No explicit modules
object MyApp

startKoin<MyApp>()
```

**Expected Output** (same compilation unit only):
```kotlin
startKoinWith(listOf(FeatureModule().module))
```

**Note**: Cross-module discovery is limited. Use explicit `modules = [...]` for reliability.

### 4.6 Configuration Labels

Labels allow filtering which `@Configuration` modules are discovered:

**Input**:
```kotlin
// Module with default label
@Module @ComponentScan @Configuration
class ProdModule

// Module with specific label
@Module @ComponentScan @Configuration("test")
class TestModule

// Module with multiple labels
@Module @ComponentScan @Configuration("test", "prod")
class SharedModule

// App requesting specific labels
@KoinApplication(configurations = ["test"])
object TestApp
```

**Result**: `startKoin<TestApp>()` discovers `TestModule` and `SharedModule` (both have "test" label).

### 4.7 module\<T\>() — Load Individual Modules

**Input**:
```kotlin
@Module @ComponentScan("com.app.network")
class NetworkModule

startKoin {
    module<NetworkModule>()
}
```

**Output**:
```kotlin
startKoin {
    modules(NetworkModule().module())
}
```

### 4.8 modules(vararg KClass) — Load Multiple Modules

**Input**:
```kotlin
startKoin {
    modules(DataModule::class, CacheModule::class)
}
```

**Output**:
```kotlin
startKoin {
    modules(DataModule().module(), CacheModule().module())
}
```

**Note**: `module<T>()` and `modules(vararg KClass)` are intercepted by `KoinStartTransformer`. They cannot be used inside `startKoin<T> { }` (which is itself intercepted) — use them inside plain `startKoin { }` or `koinApplication { }` instead.

### 4.9 JSR-330 Support

The plugin supports JSR-330 (Jakarta/Javax) annotations as alternatives to Koin annotations:

**Input**:
```kotlin
import jakarta.inject.Singleton
import jakarta.inject.Inject
import jakarta.inject.Named

@Singleton
class MySingleton

@Inject  // Equivalent to @Factory
class MyInjectable(val dep: Dependency)

class Consumer(@Named("prod") val service: Service)
```

**Output**:
```kotlin
// @Singleton → buildSingle
buildSingle(MySingleton::class, null) { scope, params ->
    MySingleton()
}

// @Inject → buildFactory
buildFactory(MyInjectable::class, null) { scope, params ->
    MyInjectable(scope.get())
}
```

**Supported JSR-330 annotations**:
| JSR-330 Annotation | Koin Equivalent |
|--------------------|-----------------|
| `jakarta.inject.Singleton` | `@Single` |
| `javax.inject.Singleton` | `@Single` |
| `jakarta.inject.Inject` | `@Factory` |
| `javax.inject.Inject` | `@Factory` |
| `jakarta.inject.Named` | `@Named` |
| `javax.inject.Named` | `@Named` |

---

## 5. Scope Handling

### 5.1 @Scope on Class

**Input**:
```kotlin
class MyScope

@Scope(MyScope::class)
class SessionData
```

**Generated** (in module body):
```kotlin
scope<MyScope> {
    buildScoped(SessionData::class, null) { scope, params ->
        SessionData()
    }
}
```

`@Scope` alone declares a scoped definition (1.3.0+), as Koin Annotations (KSP) does. `@Scope(MyScope::class) @Scoped` generates the same code, and stays valid. A definition annotation next to `@Scope` decides the type instead: `@Scope(MyScope::class) @Factory` is a factory in that scope.

The rule is the same on a class, a top-level function and a function of a `@Module` class, with a typed scope or a named one (`@Scope(name = "session")`).

`@Scope` alone generates no definition in these cases:

| Declaration | What the plugin does |
|---|---|
| A class with `@Scope` and no argument, or a class that names itself (`@Scope(X::class) class X`) | Nothing: it marks a scope. One line under `userLogs` |
| A function that returns its own scope class (`@Scope(X::class) fun x(): X`) | Nothing: it marks a scope. One line under `userLogs` |
| A ViewModel | `KOIN-W016`: its scope would keep one instance. Add `@KoinViewModel`, or `@Scoped` to keep one instance per scope |
| A Worker | `KOIN-W016`: WorkManager creates it, no scope resolves it. Use `@KoinWorker` and remove `@Scope` |
| A function with `@Scope` and no argument | `KOIN-W016`: add `@Scope(MyScope::class)` or `@Scope(name = "...")` |
| What Koin cannot build: a private or protected declaration or constructor, an inner or local class, a class with no primary constructor, a `suspend` function, a function with a receiver or context parameters, a return type that is `Unit` or not a class | `KOIN-W016` |
| A function of a `@Module` class with no declared return type (`fun clock() = Clock()`) | `KOIN-W016`: a module that includes this one could not see the definition. Declare the return type, or add `@Scoped` |
| A function a `@Module` class inherits from a base class | `KOIN-W016`, for the same reason. Add `@Scoped`, or declare the function in the `@Module` class itself |
| An interface, an abstract class, an object, a `@Module` class | Nothing |

The last two rows apply to `@Scope` alone only: with `@Scoped` next to it, both functions are definitions, in their module and in the modules that include it.

One limit across Gradle modules, for functions. `@Scope` + `@Scoped` does not have it: a module compiled with a plugin before 1.3.0 does not see a `@Scope`-only function of a 1.3.0 library, top-level or in a `@Module` class. A library that such modules consume keeps `@Scoped` next to `@Scope` on its functions. A `@Scope`-only class is seen by every version.

### 5.2 Scope Archetypes

**Input**:
```kotlin
@KoinViewModel
@ViewModelScope
class MyViewModel

@Scoped
@ActivityScope
class ActivityData

@Scoped
@FragmentScope
class FragmentData
```

**Generated**: Each uses the appropriate scope builder from Koin.

### 5.3 ScopeDSL Functions

All DSL functions also work inside `scope { }` blocks:

**Input**:
```kotlin
val myModule = module {
    scope<MyScope> {
        scoped<SessionData>()
        factory<SessionHandler>()
        viewModel<ScopedViewModel>()
    }
}
```

**Output**:
```kotlin
val myModule = module {
    scope<MyScope> {
        buildScoped(SessionData::class, null) { ... }
        buildFactory(SessionHandler::class, null) { ... }
        buildViewModel(ScopedViewModel::class, null) { ... }
    }
}
```

---

## Appendix: Annotation Quick Reference

### Definition Annotations

| Annotation | Generated DSL | Applies To |
|------------|---------------|------------|
| `@Single` / `@Singleton` | `buildSingle { }` | Classes, module functions, top-level functions |
| `@Factory` | `buildFactory { }` | Classes, module functions, top-level functions |
| `@Scoped` | `buildScoped { }` | Classes, module functions, top-level functions |
| `@KoinViewModel` | `buildViewModel { }` | Classes, module functions, top-level functions |
| `@KoinWorker` | `buildWorker { }` | Classes, module functions, top-level functions |

### Qualifier Annotations

| Annotation | Effect |
|------------|--------|
| `@Named("x")` on class | String qualifier for definition → `named("x")` |
| `@Named("x")` on parameter | `get(named("x"))` |
| `@Qualifier(name = "x")` | String qualifier → `named("x")` |
| `@Qualifier(MyType::class)` | Type qualifier → `typeQualifier<MyType>()` |
| Custom `@Qualifier` annotation (no value) | Type qualifier → `typeQualifier<TheAnnotation>()` — matches runtime `named<TheAnnotation>()` |
| Custom `@Qualifier` annotation (enum/string value) | String qualifier using the value (e.g. `@Dispatcher(IO)` → `named("pkg.NiaDispatchers.IO")`) |

### Parameter Annotations

| Annotation | Effect |
|------------|--------|
| `@InjectedParam` | Use `params.get()` |
| `@Property("key")` | Use `getProperty("key")` |
| `@PropertyValue("default")` | Default for property |

### Module Annotations

| Annotation | Effect |
|------------|--------|
| `@Module` | Marks class as module container |
| `@ComponentScan` | Scans package for annotated classes and top-level functions |
| `@Configuration` | Tags module for auto-discovery (default label) |
| `@Configuration("label1", "label2")` | Tags module with specific labels for filtered discovery |
| `@KoinApplication(modules = [...])` | Specifies modules to inject |
| `@KoinApplication(configurations = ["label"])` | Discovers modules with matching configuration labels |

### JSR-330 Annotations

| Annotation | Koin Equivalent |
|------------|-----------------|
| `jakarta.inject.Singleton` / `javax.inject.Singleton` | `@Single` |
| `jakarta.inject.Inject` / `javax.inject.Inject` | `@Factory` |
| `jakarta.inject.Named` / `javax.inject.Named` | `@Named` |
