package org.koin.compiler.plugin

import org.jetbrains.kotlin.cli.common.messages.MessageCollector
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.koin.compiler.plugin.ir.*
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Unit tests for compile-time safety validation logic.
 *
 * Tests the Requirement.requiresValidation() rules that determine
 * which parameters need a matching provider.
 */
class BindingRegistryTest {

    @BeforeEach
    fun setUp() {
        // Ensure skipDefaultValues is enabled (default) by re-initializing the logger singleton
        KoinPluginLogger.init(
            collector = MessageCollector.NONE,
            userLogs = false,
            debugLogs = false,
            skipDefaultValues = true
        )
    }

    // ================================================================================
    // Requirement.requiresValidation() tests
    // ================================================================================

    @Test
    fun `regular non-null parameter requires validation`() {
        val req = makeRequirement()
        assertTrue(req.requiresValidation())
    }

    @Test
    fun `nullable parameter does not require validation`() {
        val req = makeRequirement(isNullable = true)
        assertFalse(req.requiresValidation())
    }

    @Test
    fun `injected param does not require validation`() {
        val req = makeRequirement(isInjectedParam = true)
        assertFalse(req.requiresValidation())
    }

    @Test
    fun `list parameter does not require validation`() {
        val req = makeRequirement(isList = true)
        assertFalse(req.requiresValidation())
    }

    @Test
    fun `property parameter does not require validation`() {
        val req = makeRequirement(isProperty = true, propertyKey = "my.key")
        assertFalse(req.requiresValidation())
    }

    @Test
    fun `parameter with default value does not require validation when skipDefaultValues enabled`() {
        // KoinPluginLogger.skipDefaultValuesEnabled defaults to true
        val req = makeRequirement(hasDefault = true)
        assertFalse(req.requiresValidation())
    }

    @Test
    fun `parameter with default value AND qualifier still requires validation`() {
        val req = makeRequirement(
            hasDefault = true,
            qualifier = QualifierValue.StringQualifier("named")
        )
        // Even with skipDefaultValues, a qualified param must be validated
        assertTrue(req.requiresValidation())
    }

    @Test
    fun `lazy parameter requires validation`() {
        // Lazy<T> still needs T to be provided
        val req = makeRequirement(isLazy = true)
        assertTrue(req.requiresValidation())
    }

    // ================================================================================
    // TypeKey tests
    // ================================================================================

    @Test
    fun `TypeKey render with fqName`() {
        val key = TypeKey(
            classId = ClassId.topLevel(FqName("com.example.MyClass")),
            fqName = FqName("com.example.MyClass")
        )
        assertEquals("com.example.MyClass", key.render())
    }

    @Test
    fun `TypeKey render with only classId`() {
        val key = TypeKey(
            classId = ClassId.topLevel(FqName("com.example.MyClass")),
            fqName = null
        )
        assertEquals("com.example.MyClass", key.render())
    }

    @Test
    fun `TypeKey render with nothing`() {
        val key = TypeKey(classId = null, fqName = null)
        assertEquals("<unknown>", key.render())
    }

    // ================================================================================
    // Negative tests: missing dependency detection
    // ================================================================================

    @Test
    fun `missing dependency is detected`() {
        val registry = BindingRegistry()
        // Service requires Repository, but Repository is not provided
        val req = makeRequirement(typeFqName = "com.example.Repository", paramName = "repo")
        val requirements = listOf(Triple("com.example.Service", null as String?, req))
        val provided = setOf(
            Triple(makeTypeKey("com.example.Service"), null as QualifierValue?, null as String?)
        )

        val missing = registry.validateRequirementsData(requirements, provided)
        assertEquals(1, missing.size)
        assertEquals("com.example.Service", missing[0].first)
        assertEquals("repo", missing[0].second.paramName)
    }

    @Test
    fun `complete graph has no missing dependencies`() {
        val registry = BindingRegistry()
        // Service requires Repository, and Repository IS provided
        val req = makeRequirement(typeFqName = "com.example.Repository", paramName = "repo")
        val requirements = listOf(Triple("com.example.Service", null as String?, req))
        val provided = setOf(
            Triple(makeTypeKey("com.example.Service"), null as QualifierValue?, null as String?),
            Triple(makeTypeKey("com.example.Repository"), null as QualifierValue?, null as String?)
        )

        val missing = registry.validateRequirementsData(requirements, provided)
        assertEquals(0, missing.size)
    }

    @Test
    fun `qualifier mismatch is detected as missing`() {
        val registry = BindingRegistry()
        // Requires @Named("prod") Repository, but only @Named("test") Repository exists
        val req = makeRequirement(
            typeFqName = "com.example.Repository",
            paramName = "repo",
            qualifier = QualifierValue.StringQualifier("prod")
        )
        val requirements = listOf(Triple("com.example.Service", null as String?, req))
        val provided = setOf(
            Triple(
                makeTypeKey("com.example.Repository"),
                QualifierValue.StringQualifier("test") as QualifierValue?,
                null as String?
            )
        )

        val missing = registry.validateRequirementsData(requirements, provided)
        assertEquals(1, missing.size)
    }

    @Test
    fun `matching qualifier is found`() {
        val registry = BindingRegistry()
        val req = makeRequirement(
            typeFqName = "com.example.Repository",
            paramName = "repo",
            qualifier = QualifierValue.StringQualifier("prod")
        )
        val requirements = listOf(Triple("com.example.Service", null as String?, req))
        val provided = setOf(
            Triple(
                makeTypeKey("com.example.Repository"),
                QualifierValue.StringQualifier("prod") as QualifierValue?,
                null as String?
            )
        )

        val missing = registry.validateRequirementsData(requirements, provided)
        assertEquals(0, missing.size)
    }

    @Test
    fun `unqualified requirement does not match qualified provider`() {
        val registry = BindingRegistry()
        // Requires Repository (no qualifier), but only @Named("test") Repository exists
        val req = makeRequirement(typeFqName = "com.example.Repository", paramName = "repo")
        val requirements = listOf(Triple("com.example.Service", null as String?, req))
        val provided = setOf(
            Triple(
                makeTypeKey("com.example.Repository"),
                QualifierValue.StringQualifier("test") as QualifierValue?,
                null as String?
            )
        )

        val missing = registry.validateRequirementsData(requirements, provided)
        assertEquals(1, missing.size)
    }

    @Test
    fun `lazy missing inner type is detected`() {
        val registry = BindingRegistry()
        // Requires Lazy<Repository> (isLazy=true, typeKey=Repository), but Repository not provided
        val req = makeRequirement(
            typeFqName = "com.example.Repository",
            paramName = "repo",
            isLazy = true
        )
        val requirements = listOf(Triple("com.example.Service", null as String?, req))
        val provided = setOf(
            Triple(makeTypeKey("com.example.Service"), null as QualifierValue?, null as String?)
        )

        val missing = registry.validateRequirementsData(requirements, provided)
        assertEquals(1, missing.size)
    }

    @Test
    fun `root scope provider is visible to scoped consumer`() {
        val registry = BindingRegistry()
        // Scoped Service requires root-scope Repository
        val req = makeRequirement(typeFqName = "com.example.Repository", paramName = "repo")
        val requirements = listOf(Triple("com.example.Service", "com.example.SessionScope", req))
        val provided = setOf(
            // Repository is in root scope (scopeFqName = null)
            Triple(makeTypeKey("com.example.Repository"), null as QualifierValue?, null as String?)
        )

        val missing = registry.validateRequirementsData(requirements, provided)
        assertEquals(0, missing.size)
    }

    @Test
    fun `different scope provider is NOT visible to scoped consumer`() {
        val registry = BindingRegistry()
        // Service in SessionScope requires AuthData, but AuthData is in UserScope
        val req = makeRequirement(typeFqName = "com.example.AuthData", paramName = "auth")
        val requirements = listOf(Triple("com.example.Service", "com.example.SessionScope", req))
        val provided = setOf(
            // AuthData is in UserScope (different scope)
            Triple(makeTypeKey("com.example.AuthData"), null as QualifierValue?, "com.example.UserScope" as String?)
        )

        val missing = registry.validateRequirementsData(requirements, provided)
        assertEquals(1, missing.size)
    }

    @Test
    fun `same scope provider IS visible to scoped consumer`() {
        val registry = BindingRegistry()
        val req = makeRequirement(typeFqName = "com.example.AuthData", paramName = "auth")
        val requirements = listOf(Triple("com.example.Service", "com.example.SessionScope", req))
        val provided = setOf(
            Triple(makeTypeKey("com.example.AuthData"), null as QualifierValue?, "com.example.SessionScope" as String?)
        )

        val missing = registry.validateRequirementsData(requirements, provided)
        assertEquals(0, missing.size)
    }

    @Test
    fun `nullable requirement is skipped even when missing`() {
        val registry = BindingRegistry()
        val req = makeRequirement(typeFqName = "com.example.Repository", paramName = "repo", isNullable = true)
        val requirements = listOf(Triple("com.example.Service", null as String?, req))
        val provided = emptySet<Triple<TypeKey, QualifierValue?, String?>>()

        val missing = registry.validateRequirementsData(requirements, provided)
        assertEquals(0, missing.size)
    }

    @Test
    fun `multiple missing dependencies are all reported`() {
        val registry = BindingRegistry()
        val req1 = makeRequirement(typeFqName = "com.example.Repository", paramName = "repo")
        val req2 = makeRequirement(typeFqName = "com.example.Logger", paramName = "logger")
        val requirements = listOf(
            Triple("com.example.Service", null as String?, req1),
            Triple("com.example.Service", null as String?, req2)
        )
        val provided = emptySet<Triple<TypeKey, QualifierValue?, String?>>()

        val missing = registry.validateRequirementsData(requirements, provided)
        assertEquals(2, missing.size)
    }

    // ================================================================================
    // Qualifier matching tests
    // ================================================================================

    @Test
    fun `qualifiers match - both null`() {
        val registry = BindingRegistry()
        assertTrue(registry.qualifiersMatchPublic(null, null))
    }

    @Test
    fun `qualifiers match - same string`() {
        val registry = BindingRegistry()
        assertTrue(registry.qualifiersMatchPublic(
            QualifierValue.StringQualifier("prod"),
            QualifierValue.StringQualifier("prod")
        ))
    }

    @Test
    fun `qualifiers do not match - different string`() {
        val registry = BindingRegistry()
        assertFalse(registry.qualifiersMatchPublic(
            QualifierValue.StringQualifier("prod"),
            QualifierValue.StringQualifier("test")
        ))
    }

    @Test
    fun `qualifiers do not match - one null one not`() {
        val registry = BindingRegistry()
        assertFalse(registry.qualifiersMatchPublic(
            QualifierValue.StringQualifier("prod"),
            null
        ))
        assertFalse(registry.qualifiersMatchPublic(
            null,
            QualifierValue.StringQualifier("prod")
        ))
    }

    // ================================================================================
    // Framework whitelist tests
    // ================================================================================

    @Test
    fun `android Context is whitelisted`() {
        assertTrue(BindingRegistry.isWhitelistedType("android.content.Context"))
    }

    @Test
    fun `android Activity is whitelisted`() {
        assertTrue(BindingRegistry.isWhitelistedType("android.app.Activity"))
    }

    @Test
    fun `android Application is whitelisted`() {
        assertTrue(BindingRegistry.isWhitelistedType("android.app.Application"))
    }

    @Test
    fun `SavedStateHandle is whitelisted`() {
        assertTrue(BindingRegistry.isWhitelistedType("androidx.lifecycle.SavedStateHandle"))
    }

    @Test
    fun `WorkerParameters is whitelisted`() {
        assertTrue(BindingRegistry.isWhitelistedType("androidx.work.WorkerParameters"))
    }

    @Test
    fun `unknown type is NOT whitelisted`() {
        assertFalse(BindingRegistry.isWhitelistedType("com.example.MyService"))
    }

    @Test
    fun `partial match is NOT whitelisted`() {
        assertFalse(BindingRegistry.isWhitelistedType("android.content"))
        assertFalse(BindingRegistry.isWhitelistedType("android.content.Context.Companion"))
    }

    // ================================================================================
    // Cycle detection (pure-graph DFS, no IR)
    // ================================================================================

    @Test
    fun `DAG has no cycles`() {
        // A -> B -> C (no back-edge)
        val adj = mapOf(
            "A" to listOf("B"),
            "B" to listOf("C"),
            "C" to emptyList(),
        )
        val cycles = BindingRegistry.findCyclesInGraph(adj.keys, adj)
        assertTrue(cycles.isEmpty(), "unexpected cycles: $cycles")
    }

    @Test
    fun `self-cycle is detected`() {
        // A -> A
        val adj = mapOf("A" to listOf("A"))
        val cycles = BindingRegistry.findCyclesInGraph(adj.keys, adj)
        assertEquals(1, cycles.size)
        assertEquals(listOf("A", "A"), cycles[0])
    }

    @Test
    fun `direct mutual cycle is detected`() {
        // A <-> B
        val adj = mapOf(
            "A" to listOf("B"),
            "B" to listOf("A"),
        )
        val cycles = BindingRegistry.findCyclesInGraph(adj.keys, adj)
        assertEquals(1, cycles.size)
        // Closed path back to the same starting node
        assertEquals(cycles[0].first(), cycles[0].last())
        assertEquals(2, cycles[0].toSet().size) // two distinct nodes
    }

    @Test
    fun `transitive cycle is detected`() {
        // A -> B -> C -> A
        val adj = mapOf(
            "A" to listOf("B"),
            "B" to listOf("C"),
            "C" to listOf("A"),
        )
        val cycles = BindingRegistry.findCyclesInGraph(adj.keys, adj)
        assertEquals(1, cycles.size)
        val cycle = cycles[0]
        assertEquals(cycle.first(), cycle.last())
        assertEquals(3, cycle.toSet().size) // A, B, C
        assertTrue(cycle.containsAll(listOf("A", "B", "C")))
    }

    @Test
    fun `cycle in branched subtree is detected without falsing the acyclic branch`() {
        //       A
        //      / \
        //     B   C
        //     |   |
        //     D   E -> C  (cycle: C -> E -> C)
        //     |
        //     F  (no cycle on the B branch)
        val adj = mapOf(
            "A" to listOf("B", "C"),
            "B" to listOf("D"),
            "D" to listOf("F"),
            "F" to emptyList(),
            "C" to listOf("E"),
            "E" to listOf("C"),
        )
        val cycles = BindingRegistry.findCyclesInGraph(adj.keys, adj)
        assertEquals(1, cycles.size)
        val cycle = cycles[0]
        assertTrue("C" in cycle && "E" in cycle, "expected C-E cycle, got $cycle")
    }

    @Test
    fun `two disjoint cycles are both detected`() {
        // A <-> B,  C <-> D  (two separate connected components, each cyclic)
        val adj = mapOf(
            "A" to listOf("B"),
            "B" to listOf("A"),
            "C" to listOf("D"),
            "D" to listOf("C"),
        )
        val cycles = BindingRegistry.findCyclesInGraph(adj.keys, adj)
        assertEquals(2, cycles.size)
    }

    @Test
    fun `cross-edge into already-finished subtree does not report a phantom cycle`() {
        // A -> B -> C   and   D -> C   (D's edge to C is a cross-edge, NOT a back-edge)
        // No cycle exists; algorithm must not confuse cross-edges with back-edges.
        val adj = mapOf(
            "A" to listOf("B"),
            "B" to listOf("C"),
            "C" to emptyList(),
            "D" to listOf("C"),
        )
        val cycles = BindingRegistry.findCyclesInGraph(adj.keys, adj)
        assertTrue(cycles.isEmpty(), "cross-edge misidentified as cycle: $cycles")
    }

    @Test
    fun `empty graph has no cycles`() {
        val cycles = BindingRegistry.findCyclesInGraph(emptyList<String>(), emptyMap())
        assertTrue(cycles.isEmpty())
    }

    @Test
    fun `canonicalizeCycle drops trailing duplicate and rotates to lex-smallest`() {
        // Closed cycles starting at each rotation should canonicalize identically.
        val k1 = BindingRegistry.canonicalizeCycle(listOf("A", "B", "C", "A"))
        val k2 = BindingRegistry.canonicalizeCycle(listOf("B", "C", "A", "B"))
        val k3 = BindingRegistry.canonicalizeCycle(listOf("C", "A", "B", "C"))
        assertEquals("A→B→C", k1)
        assertEquals(k1, k2)
        assertEquals(k1, k3)
    }

    @Test
    fun `canonicalizeCycle handles direct cycle`() {
        assertEquals(
            BindingRegistry.canonicalizeCycle(listOf("A", "B", "A")),
            BindingRegistry.canonicalizeCycle(listOf("B", "A", "B")),
        )
    }

    @Test
    fun `canonicalizeCycle handles self-cycle`() {
        // [A, A] -> open [A] -> canonical "A"
        assertEquals("A", BindingRegistry.canonicalizeCycle(listOf("A", "A")))
    }

    @Test
    fun `canonicalizeCycle distinguishes different cycles`() {
        // {A, B, C} cycle should not collide with {A, B, D} cycle.
        val k1 = BindingRegistry.canonicalizeCycle(listOf("A", "B", "C", "A"))
        val k2 = BindingRegistry.canonicalizeCycle(listOf("A", "B", "D", "A"))
        assertTrue(k1 != k2, "different cycles canonicalized to same key: $k1")
    }

    // ================================================================================
    // @InjectedParam call-site shape validation (KOIN-D005, pure-data, no IR)
    // ================================================================================

    @Test
    fun `validateInjectedParamShape Ok when arity and types match`() {
        val slots = listOf(
            InjectedParamSlot("id", "kotlin.String", isNullable = false),
            InjectedParamSlot("count", "kotlin.Int", isNullable = false),
        )
        val args = listOf(
            BindingRegistry.Companion.ParametersOfArg("kotlin.String", false),
            BindingRegistry.Companion.ParametersOfArg("kotlin.Int", false),
        )
        assertEquals(BindingRegistry.Companion.ShapeCheck.Ok, BindingRegistry.validateInjectedParamShape(slots, args))
    }

    @Test
    fun `validateInjectedParamShape ArityMismatch when actual is shorter`() {
        val slots = listOf(InjectedParamSlot("id", "kotlin.String", false))
        val args = emptyList<BindingRegistry.Companion.ParametersOfArg>()
        val result = BindingRegistry.validateInjectedParamShape(slots, args)
        assertTrue(result is BindingRegistry.Companion.ShapeCheck.ArityMismatch)
        result as BindingRegistry.Companion.ShapeCheck.ArityMismatch
        assertEquals(1, result.expected)
        assertEquals(0, result.actual)
    }

    @Test
    fun `validateInjectedParamShape ArityMismatch when actual is longer`() {
        val slots = listOf(InjectedParamSlot("id", "kotlin.String", false))
        val args = listOf(
            BindingRegistry.Companion.ParametersOfArg("kotlin.String", false),
            BindingRegistry.Companion.ParametersOfArg("kotlin.Int", false),
        )
        val result = BindingRegistry.validateInjectedParamShape(slots, args)
        assertTrue(result is BindingRegistry.Companion.ShapeCheck.ArityMismatch)
    }

    @Test
    fun `validateInjectedParamShape TypeMismatch when arg type differs`() {
        // String slot, but caller passed an Int → TYPE mismatch at index 0.
        val slots = listOf(InjectedParamSlot("id", "kotlin.String", false))
        val args = listOf(BindingRegistry.Companion.ParametersOfArg("kotlin.Int", false))
        val result = BindingRegistry.validateInjectedParamShape(slots, args)
        assertTrue(result is BindingRegistry.Companion.ShapeCheck.TypeMismatch)
        result as BindingRegistry.Companion.ShapeCheck.TypeMismatch
        assertEquals(0, result.index)
        assertEquals("kotlin.String", result.expectedSlot.typeFqName)
        assertEquals("kotlin.Int", result.actualArg.typeFqName)
    }

    @Test
    fun `validateInjectedParamShape Ok when non-null arg into nullable slot`() {
        val slots = listOf(InjectedParamSlot("id", "kotlin.String", isNullable = true))
        val args = listOf(BindingRegistry.Companion.ParametersOfArg("kotlin.String", false))
        assertEquals(BindingRegistry.Companion.ShapeCheck.Ok, BindingRegistry.validateInjectedParamShape(slots, args))
    }

    @Test
    fun `validateInjectedParamShape TypeMismatch when nullable arg into non-null slot`() {
        val slots = listOf(InjectedParamSlot("id", "kotlin.String", isNullable = false))
        val args = listOf(BindingRegistry.Companion.ParametersOfArg("kotlin.String", isNullable = true))
        val result = BindingRegistry.validateInjectedParamShape(slots, args)
        assertTrue(result is BindingRegistry.Companion.ShapeCheck.TypeMismatch)
    }

    @Test
    fun `validateInjectedParamShape Ok when null literal into nullable slot`() {
        val slots = listOf(InjectedParamSlot("id", "kotlin.String", isNullable = true))
        // null literal: typeFqName=null, isNullable=true (per classifyParametersOfArg contract)
        val args = listOf(BindingRegistry.Companion.ParametersOfArg(typeFqName = null, isNullable = true))
        assertEquals(BindingRegistry.Companion.ShapeCheck.Ok, BindingRegistry.validateInjectedParamShape(slots, args))
    }

    @Test
    fun `validateInjectedParamShape TypeMismatch when null literal into non-null slot`() {
        val slots = listOf(InjectedParamSlot("id", "kotlin.String", isNullable = false))
        val args = listOf(BindingRegistry.Companion.ParametersOfArg(typeFqName = null, isNullable = true))
        val result = BindingRegistry.validateInjectedParamShape(slots, args)
        assertTrue(result is BindingRegistry.Companion.ShapeCheck.TypeMismatch)
    }

    @Test
    fun `validateInjectedParamShape Ambiguous when any arg unclassifiable`() {
        // An arg with typeFqName=null and isNullable=false is the "couldn't classify" signal —
        // we must not emit a false-positive mismatch.
        val slots = listOf(InjectedParamSlot("id", "kotlin.String", isNullable = false))
        val args = listOf(BindingRegistry.Companion.ParametersOfArg(typeFqName = null, isNullable = false))
        assertEquals(BindingRegistry.Companion.ShapeCheck.Ambiguous, BindingRegistry.validateInjectedParamShape(slots, args))
    }

    @Test
    fun `validateInjectedParamShape ArityMismatch with empty slots and non-empty args`() {
        // Def has no @InjectedParam but caller passed parametersOf("x") — still wrong.
        val slots = emptyList<InjectedParamSlot>()
        val args = listOf(BindingRegistry.Companion.ParametersOfArg("kotlin.String", false))
        val result = BindingRegistry.validateInjectedParamShape(slots, args)
        assertTrue(result is BindingRegistry.Companion.ShapeCheck.ArityMismatch)
        result as BindingRegistry.Companion.ShapeCheck.ArityMismatch
        assertEquals(0, result.expected)
        assertEquals(1, result.actual)
    }

    @Test
    fun `validateInjectedParamShape Ok when both empty`() {
        // Vacuously valid: no slots, no args.
        val slots = emptyList<InjectedParamSlot>()
        val args = emptyList<BindingRegistry.Companion.ParametersOfArg>()
        assertEquals(BindingRegistry.Companion.ShapeCheck.Ok, BindingRegistry.validateInjectedParamShape(slots, args))
    }

    @Test
    fun `renderSlots formats name and nullability`() {
        val slots = listOf(
            InjectedParamSlot("id", "kotlin.String", false),
            InjectedParamSlot("count", "kotlin.Int", true),
        )
        val rendered = BindingRegistry.renderSlots(slots)
        assertEquals("id: kotlin.String", rendered[0])
        assertEquals("count: kotlin.Int?", rendered[1])
    }

    @Test
    fun `renderArgs formats type and nullability with unknown fallback`() {
        val args = listOf(
            BindingRegistry.Companion.ParametersOfArg("kotlin.String", false),
            BindingRegistry.Companion.ParametersOfArg(typeFqName = null, isNullable = true),
        )
        val rendered = BindingRegistry.renderArgs(args)
        assertEquals("kotlin.String", rendered[0])
        assertEquals("<unknown>?", rendered[1])
    }

    // ================================================================================
    // Helpers
    // ================================================================================

    private fun makeTypeKey(fqName: String): TypeKey {
        return TypeKey(
            classId = ClassId.topLevel(FqName(fqName)),
            fqName = FqName(fqName)
        )
    }

    private fun makeRequirement(
        typeFqName: String = "com.example.Dependency",
        paramName: String = "dep",
        isNullable: Boolean = false,
        hasDefault: Boolean = false,
        isInjectedParam: Boolean = false,
        isLazy: Boolean = false,
        isList: Boolean = false,
        isProperty: Boolean = false,
        propertyKey: String? = null,
        qualifier: QualifierValue? = null
    ): Requirement {
        return Requirement(
            typeKey = TypeKey(
                classId = ClassId.topLevel(FqName(typeFqName)),
                fqName = FqName(typeFqName)
            ),
            paramName = paramName,
            isNullable = isNullable,
            hasDefault = hasDefault,
            isInjectedParam = isInjectedParam,
            isProvided = false,
            isScopeId = false,
            scopeIdName = null,
            isLazy = isLazy,
            isList = isList,
            isProperty = isProperty,
            propertyKey = propertyKey,
            qualifier = qualifier
        )
    }

    // ================================================================================
    // ProviderIndex
    // ================================================================================

    private fun providerKey(fqName: String?, classId: String?, qualifier: String? = null) =
        BindingRegistry.ProviderKey(
            TypeKey(classId?.let { ClassId.topLevel(FqName(it)) }, fqName?.let { FqName(it) }),
            qualifier?.let { QualifierValue.StringQualifier(it) },
            null,
        )

    private fun typeKey(fqName: String?, classId: String?) =
        TypeKey(classId?.let { ClassId.topLevel(FqName(it)) }, fqName?.let { FqName(it) })

    @Test
    fun `provider index matches by fqName when both sides have one`() {
        val a = providerKey("com.A", "com.A")
        val aNamed = providerKey("com.A", "com.A", qualifier = "x")
        val b = providerKey("com.B", "com.B")
        val index = BindingRegistry.ProviderIndex(listOf(a, b, aNamed))

        assertEquals(listOf(a, aNamed), index.candidates(typeKey("com.A", "com.A")))
        assertEquals(listOf(a, aNamed), index.candidates(typeKey("com.A", null)))
        assertEquals(emptyList(), index.candidates(typeKey("com.C", "com.C")))
    }

    @Test
    fun `provider index ignores classId when both sides have an fqName`() {
        val provider = providerKey("com.A", "com.Shared")
        val index = BindingRegistry.ProviderIndex(listOf(provider))

        assertEquals(emptyList(), index.candidates(typeKey("com.B", "com.Shared")))
    }

    @Test
    fun `provider index falls back to classId when one side has no fqName`() {
        val withFqName = providerKey("com.A", "com.A")
        val classIdOnly = providerKey(null, "com.A")
        val fqNameOnly = providerKey("com.A", null)
        val index = BindingRegistry.ProviderIndex(listOf(classIdOnly, withFqName, fqNameOnly))

        assertEquals(listOf(classIdOnly, withFqName, fqNameOnly), index.candidates(typeKey("com.A", "com.A")))
        assertEquals(listOf(classIdOnly, withFqName), index.candidates(typeKey(null, "com.A")))
        assertEquals(listOf(withFqName, fqNameOnly), index.candidates(typeKey("com.A", null)))
        assertEquals(emptyList(), index.candidates(typeKey(null, null)))
    }
}
