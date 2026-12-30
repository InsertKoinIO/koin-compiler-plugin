package org.koin.compiler.plugin

/**
 * Canonical catalog of Koin Compiler Plugin diagnostics.
 *
 * Every user-visible error/warning the plugin emits goes through one of these
 * subclasses. The [code] is stable across releases and is the contract the
 * Kotzilla MCP Server classifier matches on. See:
 * https://doc.kotzilla.io/docs/fixIssues/koinMcp
 */
sealed class KoinDiagnostic(
    val code: String,
    val severity: Severity,
    val message: String,
) {
    /**
     * WARNING: a runtime risk in the user's code, or a graph left unchecked (KOIN-W008), always shown.
     * DISCLOSURE: what compile safety could not follow, nothing to fix; shown under `userLogs`, INFO otherwise,
     *   and at STRONG_WARNING when a Koin error fired in the compilation (it may explain the error).
     * INFO: a disclosure whose consequence cannot happen in this compilation; never fails `allWarningsAsErrors`.
     */
    enum class Severity { ERROR, WARNING, DISCLOSURE, INFO }

    /** A hidden compile-safety note can be why this warning fired, so a build showing it points at `userLogs`. */
    open val notesMayExplain: Boolean get() = false

    /** KOIN-D001 — A definition parameter has no provider in the visible scope. */
    class MissingBinding(
        type: String,
        qualifier: String?,
        def: String,
        param: String,
        module: String,
        hint: String? = null,
    ) : KoinDiagnostic(
        code = "KOIN-D001",
        severity = Severity.ERROR,
        message = buildString {
            append("Missing dependency: ")
            append(type)
            if (qualifier != null) {
                append(" qualified with ")
                append(qualifier)
            }
            append("\n  required by: ")
            append(def)
            append(" (parameter '")
            append(param)
            append("')")
            append("\n  in module: ")
            append(module)
            if (hint != null) {
                append("\n  Hint: ")
                append(hint)
            }
        },
    )

    /** KOIN-D002 — A `get<T>()` / `koinInject<T>()` call has no matching definition (local graph). */
    class MissingCallSite(
        type: String,
        callFn: String,
    ) : KoinDiagnostic(
        code = "KOIN-D002",
        severity = Severity.ERROR,
        message = buildString {
            append("Missing definition: ")
            append(type)
            append("\n  resolved by: ")
            append(callFn)
            append("<")
            append(type.substringAfterLast('.'))
            append(">()")
            append("\n  No matching definition found in any loaded module.")
            append("\n  Check your declaration with Annotation or DSL.")
        },
    )

    /**
     * KOIN-D003 — A cross-module call-site hint cannot be resolved at app assembly.
     *
     * The call site is in a *dependency* module, so — unlike the local [MissingCallSite] (D002) which
     * has the real IR call expression and reports file:line — the app only sees a `callsite` hint. To
     * make it as actionable as D002 the hint now also carries the resolver function and the dependency
     * module's id, so we can name both (falling back to the bare message when either is absent, e.g.
     * an older hint or a build without `koin.moduleId`).
     */
    class MissingCallSiteDeferred(
        type: String,
        module: String? = null,
    ) : KoinDiagnostic(
        code = "KOIN-D003",
        severity = Severity.ERROR,
        message = buildString {
            // The call site's location is carried as the compiler source-location prefix (clickable
            // in a real Gradle build — see CallSiteValidator), so it isn't repeated in the body.
            append("Missing definition: ")
            append(type)
            append("\n  required by a call site in a dependency module")
            if (module != null) {
                append(" (")
                append(module)
                append(")")
            }
            append(" — deferred validation.")
            append("\n  No matching definition found in any loaded module.")
            append("\n  Check your declaration with Annotation or DSL.")
        },
    )

    /**
     * KOIN-D004 — A constructor-injection cycle exists in the assembled graph.
     *
     * Reported once per unique cycle (canonicalized by rotating to start at the lexicographically
     * smallest node). Edges that pass through `Lazy<T>`, nullable, `@InjectedParam`, `@Provided`,
     * `@ScopeId`, `List<T>`, `@Property`, or default-valued parameters are not edges in the cycle
     * graph — i.e., `Lazy<T>` is the canonical way to break a constructor cycle at runtime.
     */
    class CircularDependency(
        cycle: List<String>,
    ) : KoinDiagnostic(
        code = "KOIN-D004",
        severity = Severity.ERROR,
        message = buildString {
            append("Circular dependency detected:\n  ")
            // cycle is path ending back at the start, e.g. [A, B, C, A]
            append(cycle.joinToString(" → "))
            append("\n  Break with Lazy<T> injection or refactor to remove the cycle.")
        },
    )

    /**
     * KOIN-D005 — A `parametersOf(...)` call at a `get<T>()` / `inject<T>()` / `koinInject<T>()`
     * site doesn't match the target definition's `@InjectedParam` slots (count or type).
     *
     * Fires only when the call site has a statically detectable `parametersOf(...)` call (single
     * call at the top of the trailing lambda). Hand-written lambdas that resolve params by type
     * (`{ params -> Foo(params.get<X>()) }`) are intentionally skipped to avoid false positives.
     *
     * Reason discriminates the two failure modes:
     *  - [Reason.ARITY] — number of arguments differs from `@InjectedParam` slot count.
     *  - [Reason.TYPE]  — positional type at index `i` doesn't match slot `i` (raw FqName
     *    equality + nullability rule; subtype matching is a planned follow-up).
     */
    class MismatchedInjectedParams(
        target: String,
        expected: List<String>,
        actual: List<String>,
        reason: Reason,
    ) : KoinDiagnostic(
        code = "KOIN-D005",
        severity = Severity.ERROR,
        message = buildString {
            append("Mismatched parametersOf(...) for ")
            append(target)
            append(": ")
            append(
                when (reason) {
                    Reason.ARITY -> "expected ${expected.size} argument(s), got ${actual.size}"
                    Reason.TYPE -> "type mismatch"
                }
            )
            append("\n  Expected @InjectedParam slots: ")
            append(if (expected.isEmpty()) "(none)" else expected.joinToString(", "))
            append("\n  Got parametersOf arguments: ")
            append(if (actual.isEmpty()) "(none)" else actual.joinToString(", "))
        },
    ) {
        enum class Reason { ARITY, TYPE }
    }

    /**
     * KOIN-D006 — A `get<T>()` / `inject<T>()` / `koinInject<T>()` call site is missing
     * `parametersOf(...)` although the target definition requires `@InjectedParam` arguments.
     *
     * Fires only when the call site's trailing lambda doesn't statically contain `parametersOf`
     * AND the target's def is known (locally or via the `injectedparams_*` cross-module hint).
     */
    class MissingInjectedParams(
        target: String,
        expected: List<String>,
        callFn: String,
    ) : KoinDiagnostic(
        code = "KOIN-D006",
        severity = Severity.ERROR,
        message = buildString {
            append(target)
            append(" requires ")
            append(expected.size)
            append(" injected param(s) but ")
            append(callFn)
            append("<")
            append(target.substringAfterLast('.'))
            append(">() has no parametersOf(...) at the call site.")
            append("\n  Expected @InjectedParam slots: ")
            append(if (expected.isEmpty()) "(none)" else expected.joinToString(", "))
            append("\n  Pass them via parametersOf(...) inside the trailing lambda.")
        },
    )

    /**
     * KOIN-D007 — A definition's binding type is (or extends) a `suspend` function type.
     *
     * Koin runtime does not currently support suspend function injection — the wiring would
     * compile (the type-args defaulting in `KoinModuleFirGenerator.classLikeTypeWithDefaultArgs`
     * keeps the IR valid for the hint) but the runtime semantics aren't in place: any attempt
     * to resolve through the suspend supertype will misbehave, and the user only finds out at
     * runtime. Blocking the compile is safer than letting silently-broken code ship.
     *
     * Fires for:
     *  - `@Factory fun foo(...): MyUseCase` where `fun interface MyUseCase : suspend (P) -> R`
     *  - any other `@Single` / `@Factory` / `@Scoped` whose return type or explicit binds
     *    transitively references `kotlin.coroutines.SuspendFunctionN`
     *
     * Lifts once Koin core ships suspend DSL wiring (tracked: InsertKoinIO/koin-compiler-plugin#16).
     */
    class UnsupportedSuspendBinding(
        target: String,
        suspendType: String,
    ) : KoinDiagnostic(
        code = "KOIN-D007",
        severity = Severity.ERROR,
        message = buildString {
            append("Unsupported binding: ")
            append(target)
            append(" extends ")
            append(suspendType)
            append("\n  Suspend function injection is not yet supported by Koin runtime.")
            append("\n  Remove the @Single / @Factory / @Scoped registration, or refactor the binding type to not extend a suspend function.")
            append("\n  Tracked at https://github.com/InsertKoinIO/koin-compiler-plugin/issues/16")
        },
    )

    /**
     * KOIN-D008 — Two distinct DSL module ids encode to the same identifier when generating
     * cross-module hint function names (see [KoinPluginConstants.flattenFqNameForHint]).
     *
     * That encoder collapses `.` and `$` to `_` so a cross-module consumer can independently
     * reconstruct a producer's hint name without any lookup table — but two distinct ids CAN
     * encode identically (e.g. `p.q_r.mod` and `p.q.r_mod` both flatten to `p_q_r_mod`). Left
     * undetected this produces either a silently-wrong hint (JVM overwrites one facade class
     * with the other) or a KLIB `SignatureClashDetector` `AssertionError` with no source
     * location (native/wasm targets) — a hard error naming both raw ids is far more actionable
     * than either failure mode.
     *
     * Same-compilation-unit detection only (Tier 1): this catches two colliding module ids
     * declared in one Gradle module's own compile. A true cross-Gradle-module collision is a
     * separate, deferred problem (see release notes for 1.1.0).
     *
     * No opt-out: there is no legitimate scenario where two distinct module ids should collide
     * here — this always means two modules will be silently confused with each other.
     */
    class DuplicateModuleHintIdentity(
        moduleIdA: String,
        moduleIdB: String,
        encoded: String,
    ) : KoinDiagnostic(
        code = "KOIN-D008",
        severity = Severity.ERROR,
        message = buildString {
            append("Module id collision: '")
            append(moduleIdA)
            append("' and '")
            append(moduleIdB)
            append("' both encode to '")
            append(encoded)
            append("' when generating cross-module hint names.")
            append("\n  Rename one of these `module { }` declarations so they no longer collide")
            append(" once non-alphanumeric characters are replaced with '_'.")
        },
    )

    /** Module collection must not make an unsupported module publishable on JVM alone. */
    class NestedModule(module: String) : KoinDiagnostic(
        code = "KOIN-D009",
        severity = Severity.ERROR,
        message = "Nested @Module '$module' is unsupported. Move the module to a top-level class or object.",
    )

    /**
     * KOIN-W001 — A DSL module is not loaded at `startKoin`, so its definitions are unreachable.
     *
     * Warning, not error: a user mid-refactor commonly has a module defined but not yet wired
     * into `modules(...)` / `includes(...)`. Failing the build would force them to comment the
     * module out to keep working. The W prefix matches the catalog's warning convention
     * (KOIN-W*** / KOIN-M*** are warnings; KOIN-D*** / KOIN-E*** / KOIN-A*** are errors).
     * Stays a warning without `userLogs` (1.2.4): a call site in the module's own compilation
     * resolves its types there, so this is often the only sign of a module never loaded.
     */
    class UnreachableModule(
        module: String,
        types: List<String>,
    ) : KoinDiagnostic(
        code = "KOIN-W001",
        severity = Severity.WARNING,
        message = "Module '$module' is not loaded at startKoin — ${types.size} definitions unreachable: " +
            types.joinToString(", ") +
            "\n  Add it to modules() or includes() to make these definitions available",
    ) {
        // An includes() or a modules() list compile safety could not read (KOIN-W012, W003) also looks unloaded.
        override val notesMayExplain: Boolean get() = true
    }

    /**
     * KOIN-W003 — An entry point (`startKoin` / `koinApplication` / `koinConfiguration`) loads a
     * module set compile safety cannot read: a conditional (`modules(if (x) a else b)`), a spread
     * of a runtime list (`modules(*list)`), a parameter, a property whose value is computed at
     * runtime, or a dependency module whose own `includes()` was not readable. The loaded set then
     * depends on runtime values, so the graph cannot be assembled and verified for this root.
     *
     * Not an error, and never dropped: compile-time safety fundamentally cannot verify a
     * runtime-decided graph. A disclosure (1.2.4): the code works at runtime, so it is shown under
     * `userLogs` and reported at INFO otherwise. Anchored at the argument that could not be read, and
     * naming it, so the user can choose a shape compile safety follows. Any statically-visible
     * modules in the call are still verified normally.
     */
    class UnverifiableDynamicGraph(
        subject: String,
        unreadable: String?,
        // The unreadable operand is a parameter of the enclosing function: the set is its callers' to know.
        fromParameter: Boolean = false,
    ) : KoinDiagnostic(
        code = "KOIN-W003",
        severity = Severity.DISCLOSURE,
        message = buildString {
            append("Graph not verifiable at compile time: ")
            append(subject)
            append(" loads a module set computed at runtime")
            if (unreadable != null) {
                append(": compile safety cannot read ")
                append(unreadable)
            }
            append(".\n  Compile-time dependency checks are skipped for this entry point.\n  ")
            if (fromParameter) {
                append("The modules come from this function's callers, so nothing here can be verified. ")
                append("Start Koin where the modules are known, passing module vals, module functions or ")
                append("MyModule::class to modules().")
            } else {
                append("Pass module vals, module functions or MyModule::class directly, or a ")
                append("listOf(...) / '+' of those, so compile safety can follow them.")
            }
        },
    )

    /**
     * KOIN-W004 — An entry point requests `@Configuration(...)` modules under a NON-DEFAULT label
     * (`@KoinApplication(configurations = ["..."])`). Cross-module auto-discovery for a custom label
     * is relayed only one `implementation` hop past a module that itself sits on this compilation's
     * classpath — see `KoinAnnotationProcessor.relayConfigurationHints`'s kdoc for why: unlike the
     * "default" label (always queried), an arbitrary label can't be looked up across the classpath
     * without knowing its name in advance, so there's no way to relay a label this compilation never
     * locally saw a reason to look for.
     *
     * Warning, not error: most custom-labeled setups work fine (the module IS within one hop, or is a
     * direct/api dependency). This discloses a real coverage gap rather than claiming a guarantee the
     * plugin cannot make — the doctrine's worst failure class is a green build implying more than it
     * verified. Fires once per (entry point, label) per compilation.
     */
    class CustomConfigurationLabelRelayLimited(
        label: String,
        entry: String,
    ) : KoinDiagnostic(
        code = "KOIN-W004",
        severity = Severity.DISCLOSURE,
        message = "Custom @Configuration label '$label' requested by $entry: cross-module discovery " +
            "for non-default labels is only relayed one 'implementation' dependency hop past a " +
            "module already on this compilation's classpath.\n" +
            "  A @Configuration(\"$label\") module 2+ hops away may not be auto-discovered here. " +
            "If a module you expect to be picked up under this label is missing, add it as a direct " +
            "(or api) dependency, or list it explicitly via @KoinApplication(modules = [...]).",
    )

    /**
     * KOIN-W005 — A dependency module reachable only via a classpath-invisible `includes()`/
     * `@Configuration` edge (2+ `implementation` hops away) contributes a definition kind that
     * [org.koin.compiler.plugin.ir.KoinAnnotationProcessor.relayIncludedModuleHints] cannot relay
     * yet: a `@Module`-function definition (`Definition.FunctionDef`), or a qualified/`funcreqs`-
     * carrying top-level provider function (`Definition.TopLevelFunctionDef`). Only class-based
     * definitions and unqualified top-level functions are relayed today.
     *
     * Warning, not error: the definition still exists and works at runtime (Koin resolves it via the
     * real dependency graph); only THIS compilation's compile-time visibility of it is limited. Per
     * doctrine, a silently incomplete relay is worse than disclosing the gap. Fires once per
     * (owning module, definition) per compilation.
     */
    class UnrelayedFunctionDefinition(
        owningModule: String,
        definitionName: String,
    ) : KoinDiagnostic(
        code = "KOIN-W005",
        severity = Severity.DISCLOSURE,
        message = "Definition '$definitionName' in dependency module '$owningModule' (reachable only " +
            "2+ 'implementation' hops away) is a function-based provider that cross-module relay " +
            "cannot re-publish yet — it stays invisible to this compilation's compile-time checks, " +
            "though it still resolves correctly at runtime.\n" +
            "  To restore compile-time visibility here, add a direct (or api) dependency on the " +
            "module that owns it.",
    )

    /**
     * KOIN-W006 — a `bind`/`binds` call's argument could not be resolved to a compile-time-known
     * type (or list of them) — anything other than a literal `X::class` / `arrayOf(X::class, ...)` /
     * `listOf(X::class, ...)`, e.g. a variable holding a precomputed array or a function call that
     * builds one.
     *
     * Warning, not silent drop: the binding still works fine at runtime (Koin resolves it via its
     * own `secondaryTypes` mechanism, independent of anything this plugin does), but THIS
     * COMPILATION's compile-time view of the definition is missing that bound type — every consumer
     * of it may see a false KOIN-D001 that nothing in the user's code caused. Per doctrine, silently
     * capturing an incomplete binding list is worse than disclosing the gap (same shape as W005).
     */
    class UnresolvedBindArgument(
        defName: String,
        functionName: String,
    ) : KoinDiagnostic(
        code = "KOIN-W006",
        severity = Severity.DISCLOSURE,
        message = "$defName's $functionName(...) argument could not be resolved to a compile-time-known " +
            "type — this bound interface is invisible to compile-time dependency checks here, though " +
            "it still resolves correctly at runtime.\n" +
            "  Use a literal class reference (X::class) or a literal array/list of them for full " +
            "compile-time visibility.",
    )

    // KOIN-W007 (UnvalidatedDslExpression) removed: call-site validation now covers a hand-
    // written DSL lambda body's own get()/inject()/getOrNull() calls directly (KOIN-D001/D002/
    // D003 fire on a genuinely missing dependency, same as any other call site), so a blanket
    // per-definition disclosure added little beyond noise. The one gap that remains — such a
    // definition contributes no edges to the requirement graph, so a cycle running through it
    // (KOIN-D004) goes undetected — is real but narrow (an actual circular dependency through two
    // opaque lambda bodies), and is documented as a known limitation of hand-written DSL rather
    // than warned on every opaque-lambda definition regardless of whether one exists. See
    // docs/COMPILE_TIME_SAFETY.md.

    /**
     * KOIN-W008 — Full-graph validation skipped: the definitions of some module in the graph are
     * not visible on this classpath. Its hints are missing (built by an older plugin, or KLIB hints
     * dropped on Kotlin 2.4.20 before 1.2.2), or its class is not on the classpath; these look the
     * same from here. An empty `@ComponentScan` counts as missing hints only when built before 1.2.2,
     * which had no way to say "scanned, found nothing". Skipping must never be silent, so it is a
     * warning without `userLogs`: the whole graph went unchecked, and the user can fix it.
     */
    class UnverifiableModuleHints(
        entry: String,
        modules: List<String>,
    ) : KoinDiagnostic(
        code = "KOIN-W008",
        severity = Severity.WARNING,
        message = "Graph not verified at compile time for $entry: the definitions of " +
            "${modules.joinToString()} are not visible on this classpath (missing hints, or a module " +
            "class off the classpath). Compile-time dependency checks are " +
            "skipped for this entry point. Rebuild that module with this Koin compiler plugin version, " +
            "or add it as a direct dependency.",
    )

    /**
     * KOIN-W009 — Call sites this compilation can't judge (#58): a `Koin` it can't trace to its
     * entry point (a parameter, a property, a helper's instance), or the global context while only
     * an isolated `koinApplication { }` / `koinConfiguration { }` is declared here. Only those that
     * would otherwise be KOIN-D002 are counted: judging them against this compilation's graph gave
     * false errors, and skipping them must never be silent. One per compilation, at the first one.
     */
    class UntracedCallSites(
        count: Int,
        first: String,
    ) : KoinDiagnostic(
        code = "KOIN-W009",
        severity = Severity.DISCLOSURE,
        message = "$count call site(s) not validated at compile time (first: $first): their type is " +
            "not defined in this compilation, and they resolve on a Koin instance whose modules it " +
            "can't see. They are only checked at runtime.",
    )

    /**
     * KOIN-W010 — `activityViewModel<T>()` without `parametersOf`, for a T with `@InjectedParam`, and
     * no call site in this compilation creates T with `parametersOf` (#121). Reuse of the activity's
     * instance is fine; creating T here would crash. The creator may sit in another module, so this
     * can't be KOIN-D006. A disclosure (1.2.4): with the creator in another module, correct code gets
     * it on every build.
     */
    class UnverifiedReusedInstanceParams(
        target: String,
        callFn: String,
    ) : KoinDiagnostic(
        code = "KOIN-W010",
        severity = Severity.DISCLOSURE,
        message = "$callFn<${target.substringAfterLast('.')}>() has no parametersOf(...) and no call site " +
            "in this module creates $target with parametersOf(...). Fine if the activity creates it first; " +
            "otherwise it is created here without its @InjectedParam values and fails at runtime.",
    )

    /**
     * KOIN-W011 — a loaded module function returns one of several modules, chosen at runtime
     * (`fun f(c) = if (c) a else b`). Compile safety sees the whole tree, not the runtime
     * choice: it checks them as if all were loaded. A definition none of them provide is still an
     * error; one that not all of them provide is not guaranteed at runtime, hence this warning.
     */
    class RuntimeModuleChoice(
        moduleFunction: String,
        modules: List<String>,
    ) : KoinDiagnostic(
        code = "KOIN-W011",
        severity = Severity.DISCLOSURE,
        message = "$moduleFunction loads one of ${modules.joinToString(" / ")} at runtime (if/when). " +
            "Compile safety checked them as if all were loaded: a definition not provided by all of them " +
            "is not guaranteed at runtime.",
    )

    /**
     * KOIN-W012 — `includes(...)` inside a module compile safety cannot identify: an inline
     * `module { }` passed to `modules()`, or a public `fun Module.x()` helper. The edge is dropped,
     * so the included modules look unloaded (KOIN-W001) and the types they provide look missing
     * (KOIN-D001): correct code fails to build. Disclosed on the line, with the shape that is followed.
     */
    class UntrackedIncludes(
        where: String,
        rewrite: String,
        // False in a compilation that starts no Koin: the consequence lands in the module that does, so INFO.
        entryPointHere: Boolean = true,
    ) : KoinDiagnostic(
        code = "KOIN-W012",
        severity = if (entryPointHere) Severity.DISCLOSURE else Severity.INFO,
        message = "includes() in $where is not followed by compile safety: ${consequence(entryPointHere)} " +
            "as not loaded (KOIN-W001) and the types they provide as missing (KOIN-D001).\n  $rewrite",
    ) {
        companion object {
            private fun consequence(entryPointHere: Boolean): String = if (entryPointHere) {
                "the included modules may be reported"
            } else {
                "this compilation starts no Koin, so the module that does may report the included modules"
            }
        }
    }

    /**
     * KOIN-W013 — An entry point in a compilation with no DSL definition of its own: the DSL graph
     * check (Phase 3.1) only runs from a module that declares one, so the definitions this entry
     * point loads from other Gradle modules are never checked for missing dependencies (GH #142).
     * A known 1.2.x gap; disclosed at the entry point instead of a text log line.
     */
    class DslGraphNotValidated(
        entry: String,
    ) : KoinDiagnostic(
        code = "KOIN-W013",
        severity = Severity.DISCLOSURE,
        message = "DSL graph not validated at compile time for this $entry: this module declares no DSL " +
            "definition of its own, and the check only runs from a module that does. The definitions it " +
            "loads from other Gradle modules are not checked for missing dependencies here.\n  No rewrite " +
            "exists in this version; a later release runs the check from any entry point.",
    )

    /**
     * KOIN-W014 — A private `Module.helper()` whose definitions cannot be attributed to a module:
     * called on an explicit receiver (`other.helper()`), from outside a `module { }` body, or passed
     * as a function reference. Its definitions keep no module id and count as loaded whatever the
     * entry point loads, so an unloaded module is never reported for them.
     */
    class UnattributedHelper(
        helper: String,
        how: String,
    ) : KoinDiagnostic(
        code = "KOIN-W014",
        severity = Severity.DISCLOSURE,
        message = "Definitions declared in $helper are attributed to no module: $how. Compile safety counts " +
            "them as loaded whatever the entry point loads, so an unloaded module is never reported for " +
            "them.\n  Call $helper with no receiver inside the module { } that should own its definitions.",
    )

    /**
     * KOIN-W015 — A `module { }` compile safety cannot identify: not stored in a top-level `val` or
     * `fun(): Module`, and not passed straight to `modules()` / `includes()` (`by lazy`, a lambda, a
     * builder function returning a list). Its definitions keep no module id and count as loaded
     * whatever the entry point loads.
     */
    class UntrackedModule(
        entryPointHere: Boolean = true,
        advice: String = STORE_MODULE_ADVICE,
    ) : KoinDiagnostic(
        code = "KOIN-W015",
        severity = if (entryPointHere) Severity.DISCLOSURE else Severity.INFO,
        message = "This module { } is not tracked by compile safety: ${consequence(entryPointHere)}\n  $advice",
    ) {
        companion object {
            const val STORE_MODULE_ADVICE =
                "Store it in a top-level val, or in a function returning Module (parameters are " +
                    "fine), e.g. fun featureModule(config: Config) = module { ... }, and load that."
            const val INCLUDES_ONLY_ADVICE = "It only includes other modules: pass them to modules() directly."

            private fun consequence(entryPointHere: Boolean): String = if (entryPointHere) {
                "its definitions are assumed loaded by every entry point of this compilation and are never " +
                    "reported as unloaded (KOIN-W001)."
            } else {
                "this compilation starts no Koin, so the module that loads it cannot report it unloaded " +
                    "(KOIN-W001)."
            }
        }
    }

    /**
     * KOIN-W016 — `@Scope` with no definition annotation, on a declaration it does not define.
     * `@Scope` alone declares a scoped definition, as `@Scope` + `@Scoped` does; [Cause] lists what it
     * leaves out. A scope marker (no argument, or its own scope) is not one of them: it gets no message.
     */
    class ScopeWithoutDefinition(
        declaration: String,
        cause: Cause,
    ) : KoinDiagnostic(
        code = "KOIN-W016",
        severity = Severity.WARNING,
        message = "$declaration has @Scope but no definition annotation, and no definition is generated for it: " +
            "${cause.reason}\n  ${cause.advice}",
    ) {
        enum class Cause(val reason: String, val advice: String) {
            /** A scoped ViewModel is the one its scope holds, even after `onCleared`. */
            VIEW_MODEL(
                "@Scope alone would keep one ViewModel instance for the whole scope.",
                "Add @KoinViewModel next to @Scope, or @Scoped to keep one instance per scope.",
            ),

            /** Koin's WorkManager factory resolves a Worker from the root scope, never from a scope. */
            WORKER(
                "a Worker is created by WorkManager, not resolved from a scope.",
                "Use @KoinWorker and remove @Scope.",
            ),
            NOT_BUILDABLE(
                "Koin cannot build it (a private or protected declaration or constructor, an inner or local " +
                    "class, no primary constructor, a suspend function, a function with a receiver or context " +
                    "parameters, or a return type that is Unit or not a class).",
                "Fix the declaration, or remove @Scope if Koin should not define it.",
            ),

            /** On a function only: a class whose `@Scope` names no scope is a scope marker. */
            NO_SCOPE(
                "@Scope names no scope.",
                "Add @Scope(MyScope::class) or @Scope(name = \"...\").",
            ),

            /** On a `@Module` function only: no hint tells an including module that it is a definition. */
            UNDECLARED_RETURN_TYPE(
                "its return type is not declared, so a module that includes this one could not see the definition.",
                "Declare the return type, or add @Scoped next to @Scope.",
            ),

            /** On a function a `@Module` class inherits: same reason as [UNDECLARED_RETURN_TYPE]. */
            INHERITED(
                "it is inherited from a base class, so a module that includes this one could not see the definition.",
                "Add @Scoped next to @Scope, or declare the function in the @Module class itself.",
            ),
        }
    }

    /** KOIN-W017 — `@Scoped` with no scope: no `scope { }` block takes it and `Module` has no scoped builder. */
    class ScopedWithoutScope(
        declaration: String,
    ) : KoinDiagnostic(
        code = "KOIN-W017",
        severity = Severity.WARNING,
        message = "$declaration is @Scoped but has no scope, so no definition is generated and resolving it " +
            "fails at runtime.\n  Add @Scope(MyScope::class) or @Scope(name = \"...\"), or use @Single or " +
            "@Factory for a root definition.",
    )

    /** KOIN-A001 — `@KoinViewModel` used without `io.insert-koin:koin-core-viewmodel`. */
    class MissingViewModelArtifact(
        def: String,
    ) : KoinDiagnostic(
        code = "KOIN-A001",
        severity = Severity.ERROR,
        message = "@KoinViewModel definition '$def' cannot be generated: 'buildViewModel' is not on classpath. " +
            "Add dependency: io.insert-koin:koin-core-viewmodel",
    )

    /** KOIN-A002 — `@KoinWorker` used without `io.insert-koin:koin-android-workmanager`. */
    class MissingWorkerArtifact(
        def: String,
    ) : KoinDiagnostic(
        code = "KOIN-A002",
        severity = Severity.ERROR,
        message = "@KoinWorker definition '$def' cannot be generated: 'buildWorker' is not on classpath. " +
            "Add dependency: io.insert-koin:koin-android-workmanager",
    )

    /** KOIN-A003 — `@Module` used without `io.insert-koin:koin-core` (no `org.koin.dsl.module`). */
    class MissingCoreArtifact(
        moduleClassName: String,
    ) : KoinDiagnostic(
        code = "KOIN-A003",
        severity = Severity.ERROR,
        message = "Cannot generate $moduleClassName.module(): org.koin.dsl.module() not found on classpath. " +
            "Please add io.insert-koin:koin-core to your dependencies.",
    )

    /** KOIN-S001 — `create(::T)` is not the only instruction in its lambda. */
    class UnsafeDsl(
        target: String,
    ) : KoinDiagnostic(
        code = "KOIN-S001",
        severity = Severity.ERROR,
        message = "create(::$target) must be the only instruction in the lambda. " +
            "Other statements are not allowed when using create(). " +
            "To disable this check, set koinCompiler { unsafeDslChecks = false } in your build.gradle.kts",
    )

    /** KOIN-S002 — `create(...)` without a `::constructor` / `::function` reference: the stub throws at runtime. */
    class CreateWithoutReference : KoinDiagnostic(
        code = "KOIN-S002",
        severity = Severity.ERROR,
        message = "create() needs a constructor or function reference, such as create(::MyService). " +
            "This call cannot be generated and throws at runtime. " +
            "If the argument is already a reference, this Kotlin version builds it in a form " +
            "the plugin does not read: check for a koin-compiler-plugin update.",
    )

    /** KOIN-P001 — `@Property` has no matching `@PropertyValue` default in the same module. */
    class MissingPropertyValue(
        key: String,
        def: String,
        module: String,
    ) : KoinDiagnostic(
        code = "KOIN-P001",
        severity = Severity.WARNING,
        message = "Missing @PropertyValue default: \"$key\" — no @PropertyValue(\"$key\") found for " +
            "$def in module $module. Property must be provided at runtime via properties().",
    )

    // KOIN-M001 (MonitorNoSdk) retired in 1.2.4: the plugin no longer processes `@Monitor`, Kotzilla
    // SDK 3.1+ does. The code is not reused.

    /**
     * KOIN-M002 — `@Monitor` in a module the Kotzilla Gradle plugin 3.1+ doesn't instrument. Until 1.2.3
     * this plugin traced it; since 1.2.4 nothing does, silently. Once per compilation. To remove in 1.3.0.
     */
    class UntracedMonitor(
        firstDeclaration: String,
        others: Int,
    ) : KoinDiagnostic(
        code = "KOIN-M002",
        severity = Severity.WARNING,
        message = "@Monitor is no longer processed by the Koin compiler plugin (since 1.2.4), so this module's " +
            "@Monitor code is not traced: $firstDeclaration${if (others > 0) ", and $others more" else ""}.\n" +
            "  To keep tracing it, apply the Kotzilla Gradle plugin 3.1+ (id \"io.kotzilla.kotzilla-plugin\") " +
            "to this module, with monitorInstrumentation left on.",
    )
}
