package org.koin.compiler.plugin.ir

import org.jetbrains.kotlin.DeprecatedForRemovalCompilerApi
import org.jetbrains.kotlin.backend.common.extensions.IrPluginContext
import org.jetbrains.kotlin.backend.common.lower.DeclarationIrBuilder
import org.jetbrains.kotlin.descriptors.DescriptorVisibilities
import org.jetbrains.kotlin.descriptors.Modality
import org.jetbrains.kotlin.incremental.components.LookupTracker
import org.jetbrains.kotlin.ir.IrElement
import org.jetbrains.kotlin.ir.builders.declarations.addValueParameter
import org.jetbrains.kotlin.ir.builders.declarations.buildFun
import org.jetbrains.kotlin.ir.builders.declarations.buildVariable
import org.jetbrains.kotlin.ir.builders.irBlock
import org.jetbrains.kotlin.ir.builders.irBlockBody
import org.jetbrains.kotlin.ir.builders.irCall
import org.jetbrains.kotlin.ir.builders.irGet
import org.jetbrains.kotlin.ir.builders.irIfThen
import org.jetbrains.kotlin.ir.builders.irIfThenElse
import org.jetbrains.kotlin.ir.builders.irReturn
import org.jetbrains.kotlin.ir.builders.irString
import org.jetbrains.kotlin.ir.builders.irTemporary
import org.jetbrains.kotlin.ir.builders.irTry
import org.jetbrains.kotlin.ir.builders.irUnit
import org.jetbrains.kotlin.ir.declarations.IrClass
import org.jetbrains.kotlin.ir.declarations.IrDeclarationOrigin
import org.jetbrains.kotlin.ir.declarations.IrFile
import org.jetbrains.kotlin.ir.declarations.IrFunction
import org.jetbrains.kotlin.ir.declarations.IrSimpleFunction
import org.jetbrains.kotlin.ir.declarations.IrValueDeclaration
import org.jetbrains.kotlin.ir.expressions.IrCall
import org.jetbrains.kotlin.ir.expressions.IrExpression
import org.jetbrains.kotlin.ir.expressions.IrFunctionAccessExpression
import org.jetbrains.kotlin.ir.expressions.impl.IrCatchImpl
import org.jetbrains.kotlin.ir.expressions.impl.IrThrowImpl
import org.jetbrains.kotlin.ir.types.IrType
import org.jetbrains.kotlin.ir.types.classFqName
import org.jetbrains.kotlin.ir.types.classOrNull
import org.jetbrains.kotlin.ir.types.defaultType
import org.jetbrains.kotlin.ir.types.isUnit
import org.jetbrains.kotlin.ir.types.typeWith
import org.jetbrains.kotlin.ir.util.constructors
import org.jetbrains.kotlin.ir.util.fileOrNull
import org.jetbrains.kotlin.ir.util.fqNameWhenAvailable
import org.jetbrains.kotlin.ir.util.functions
import org.jetbrains.kotlin.ir.util.hasAnnotation
import org.jetbrains.kotlin.ir.util.isObject
import org.jetbrains.kotlin.ir.visitors.IrVisitorVoid
import org.jetbrains.kotlin.ir.visitors.acceptChildrenVoid
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.koin.compiler.plugin.KoinAnnotationFqNames
import org.koin.compiler.plugin.KoinPluginLogger

// An external edge with its linkage fallback costs roughly 70 JVM bytes, plus up to 2 per constructor
// argument of its receiver, defaults included (12 defaults pushed one 768-edge collector past 64 KiB).
private const val EDGE_BYTES = 70
private const val ARGUMENT_BYTES = 2

// Bound both generated methods near 53 KiB, and keep only about 4 KiB inline across starts.
// A file budget also covers initializers merged into one method by JVM lowering.
internal const val MAX_COLLECTED_BYTES = 768 * EDGE_BYTES
private const val MAX_INLINE_BYTES = 64 * EDGE_BYTES

internal fun edgeBytes(receiverArguments: Int) = EDGE_BYTES + ARGUMENT_BYTES * receiverArguments

// The widest constructor bounds what a generated receiver can pass.
internal fun IrClass.edgeBytes() =
    edgeBytes(if (isObject) 0 else constructors.maxOfOrNull { it.parameters.size } ?: 0)

internal fun rootBytes(roots: List<IrExpression>) = roots.sumOf { root ->
    val receiver = (root as? IrCall)?.extensionReceiverArgument as? IrFunctionAccessExpression
    edgeBytes(receiver?.symbol?.owner?.parameters?.size ?: 0)
}

// Inline functions copy their code into callers, including callers in other modules.
internal fun IrFile.callsInInlineFunctions(): Set<IrCall> {
    val calls = HashSet<IrCall>()
    acceptChildrenVoid(object : IrVisitorVoid() {
        var inlineDepth = 0

        override fun visitElement(element: IrElement) = element.acceptChildrenVoid(this)

        override fun visitFunction(declaration: IrFunction) {
            if (declaration.isInline) inlineDepth++
            super.visitFunction(declaration)
            if (declaration.isInline) inlineDepth--
        }

        override fun visitCall(expression: IrCall) {
            if (inlineDepth > 0) calls += expression
            super.visitCall(expression)
        }
    })
    return calls
}

// A subclass must never override a final synthetic member or accidentally
// dispatch to a parent's collector when the subclass is replaced by a plain JAR.
internal fun IrClass.collectorMemberName(base: String): Name {
    if (modality == Modality.FINAL) return Name.identifier(base)
    val owner = requireNotNull(fqNameWhenAvailable).asString().replace("_", "__").replace(".", "_p")
    return Name.identifier("${base}_$owner")
}

internal fun IrClass.hasCollectorNameClash(): Boolean {
    val collect = collectorMemberName("__koinCollectModules")
    val own = collectorMemberName("__koinOwnModule")
    return functions.any { it.name == collect || it.name == own }
}

/**
 * Compile each include edge in its producer. A transitive implementation
 * dependency need not appear on the application's compile classpath.
 *
 * Koin registers a tree in preorder. Traverse in reverse preorder and reverse
 * the resulting list to retain the last occurrence of a repeated module.
 * Both collections belong to one invocation. The key is a compiler literal on
 * both sides of the visited check, never compared with a runtime class name.
 */
@OptIn(DeprecatedForRemovalCompilerApi::class)
@Suppress("DEPRECATION", "DEPRECATION_ERROR")
internal class ModuleCollector(
    private val context: IrPluginContext,
    private val module: IrType,
    private val lookupTracker: LookupTracker?,
) {
    private val builtIns = context.irBuiltIns
    private val seenType = builtIns.mutableSetClass.typeWith(builtIns.stringType)
    private val listType = builtIns.mutableListClass.typeWith(module)
    private val add = builtIns.mutableCollectionClass.owner.functions.single {
        it.name.asString() == "add" && it.regularParameters.size == 1
    }
    private val contains = builtIns.collectionClass.owner.functions.single {
        it.name.asString() == "contains" && it.regularParameters.size == 1
    }

    // Parent of NoSuchMethodError, IllegalAccessError and AbstractMethodError: a library rebuilt with a collector
    // of another kind or visibility must fall back to module() like one rebuilt without it.
    private val linkageError by lazy {
        val name = FqName("java.lang.IncompatibleClassChangeError")
        requireNotNull(context.referenceClass(ClassId.topLevel(name))).defaultType
    }

    private fun collector(type: IrClass, caller: IrFile?): IrSimpleFunction? {
        val name = type.collectorMemberName("__koinCollectModules")
        type.fqNameWhenAvailable?.let { trackLookup(lookupTracker, caller, it, name.asString()) }
        return type.functions.singleOrNull {
            it.name == name && it.parent == type && !it.isFakeOverride &&
                it.regularParameters.map { p -> p.type } == listOf(seenType, listType) &&
                it.returnType.isUnit() && it.hasAnnotation(FqName("kotlin.Deprecated"))
        }
    }

    fun emit(
        function: IrSimpleFunction,
        own: IrSimpleFunction,
        children: List<IrClass>,
        moduleCall: (IrClass, DeclarationIrBuilder) -> IrCall?,
    ) {
        val type = function.parent as IrClass
        val id = type.fqNameWhenAvailable ?: return
        function.name = type.collectorMemberName("__koinCollectModules")
        function.returnType = builtIns.unitType
        val seen = function.addValueParameter("seen", seenType)
        val modules = function.addValueParameter("modules", listType)
        val builder = DeclarationIrBuilder(context, function.symbol)
        function.body = builder.irBlockBody {
            val first = irCall(add.symbol).apply {
                dispatchReceiver = irGet(seen)
                putRegularArgument(0, irString(id.asString()))
            }
            +irIfThen(
                builtIns.unitType,
                first,
                irBlock {
                    for (child in children.asReversed()) {
                        val call = moduleCall(child, builder) ?: continue
                        +invoke(builder, call, type.fileOrNull, seen, modules)
                    }
                    val entry = irCall(own.symbol).apply { arguments[0] = irGet(function.parameters.first()) }
                    +append(builder, modules, entry)
                    +irUnit()
                },
            )
        }
        function.addDeprecatedHiddenAnnotation(context)
        type.declarations.add(function)
        context.metadataDeclarationRegistrar.registerFunctionAsMetadataVisible(function)
    }

    private fun append(builder: DeclarationIrBuilder, modules: IrValueDeclaration, entry: IrCall) =
        builder.irCall(add.symbol).apply {
            dispatchReceiver = builder.irGet(modules)
            putRegularArgument(0, entry)
        }

    private fun invoke(
        builder: DeclarationIrBuilder,
        call: IrCall,
        caller: IrFile?,
        seen: IrValueDeclaration,
        modules: IrValueDeclaration,
    ): IrExpression = with(builder) {
        val type = call.moduleClass()
        val id = requireNotNull(type.fqNameWhenAvailable).asString()
        val target = collector(type, caller)
        if (target == null) {
            KoinPluginLogger.user { "No collector on $id, using module() for this subtree" }
            val first = irCall(add.symbol).apply {
                dispatchReceiver = irGet(seen)
                putRegularArgument(0, irString(id))
            }
            val fallback = irBlock {
                +append(builder, modules, call)
                +irUnit()
            }
            return irIfThen(builtIns.unitType, first, fallback)
        }
        // Check before evaluating the receiver. A constructor or initializer may have side effects.
        val visited = irCall(contains.symbol).apply {
            dispatchReceiver = irGet(seen)
            putRegularArgument(0, irString(id))
        }
        irIfThenElse(
            builtIns.unitType,
            visited,
            irUnit(),
            irBlock {
                val receiver = requireNotNull(call.extensionReceiverArgument)
                val collect = irCall(target.symbol).apply {
                    dispatchReceiver = receiver
                    putRegularArgument(0, irGet(seen))
                    putRegularArgument(1, irGet(modules))
                }
                if (type.fileOrNull != null) {
                    +collect
                } else {
                    val instance = irTemporary(receiver)
                    collect.dispatchReceiver = irGet(instance)
                    call.setExtensionReceiverArgument(irGet(instance))
                    +optionalCollector(builder, collect, visitedId = id, seen, append(builder, modules, call))
                }
            },
        )
    }

    // Only the optional call crosses the try boundary. A collector records its key
    // before doing any work, so errors inside a linked collector are rethrown.
    private fun optionalCollector(
        builder: DeclarationIrBuilder,
        collect: IrCall,
        visitedId: String,
        seen: IrValueDeclaration,
        fallback: IrCall,
    ): IrExpression = with(builder) {
        val error = buildVariable(
            scope.getLocalDeclarationParent(),
            startOffset,
            endOffset,
            IrDeclarationOrigin.CATCH_PARAMETER,
            Name.identifier("unlinked"),
            linkageError,
        )
        val unlinked = irCall(add.symbol).apply {
            dispatchReceiver = irGet(seen)
            putRegularArgument(0, irString(visitedId))
        }
        val recover = irIfThenElse(
            builtIns.unitType,
            unlinked,
            irBlock {
                +fallback
                +irUnit()
            },
            IrThrowImpl(startOffset, endOffset, builtIns.nothingType, irGet(error)),
        )
        irTry(builtIns.unitType, collect, listOf(IrCatchImpl(startOffset, endOffset, error, recover)), null)
    }

    private fun collectionFunction(name: String) =
        context.referenceFunctions(CallableId(FqName("kotlin.collections"), Name.identifier(name)))
            .singleOrNull {
                val receiver = it.owner.extensionReceiverParam?.type?.classOrNull
                val expected = if (name == "reverse") builtIns.mutableListClass else null
                it.owner.regularParameters.isEmpty() && it.owner.typeParameters.size == 1 && receiver == expected
            }

    private fun IrCall.moduleClass() = requireNotNull(extensionReceiverArgument?.type?.classOrNull).owner

    private fun hasIncludes(type: IrClass) = type.annotations.any {
        it.type.classFqName == KoinAnnotationFqNames.MODULE && it.getRegularArgument(0) != null
    }

    // Inline functions keep the standard list: their callers, possibly in other modules, would get direct calls
    // to collector members that a library recompiled without the option drops, or a helper reached through an accessor.
    fun build(
        roots: List<IrExpression>,
        builder: DeclarationIrBuilder,
        caller: IrFile?,
        previousBytes: Int,
        insideInlineFunction: Boolean,
    ): IrExpression? {
        val bytes = rootBytes(roots)
        if (bytes > MAX_COLLECTED_BYTES) return null
        val calls = roots.filterIsInstance<IrCall>()
        val types = calls.map { it.moduleClass() }
        val needsCollection = types.any(::hasIncludes) || types.distinct().size != types.size
        return when {
            insideInlineFunction || !needsCollection || calls.size != roots.size -> null
            previousBytes + bytes <= MAX_INLINE_BYTES -> collectRoots(calls, builder, caller)
            else -> collectInHelper(calls, builder, caller)
        }
    }

    private fun collectInHelper(calls: List<IrCall>, builder: DeclarationIrBuilder, caller: IrFile?): IrExpression? {
        // The receiver expressions are generated constructors or object reads. Nothing
        // is captured, and every invocation still allocates its own seen set and list.
        val helper = context.irFactory.buildFun {
            name = Name.identifier("__koinCollectRoots")
            visibility = DescriptorVisibilities.LOCAL
            returnType = listType
        }
        val local = DeclarationIrBuilder(context, helper.symbol)
        val result = collectRoots(calls, local, caller) ?: return null
        helper.body = local.irBlockBody { +irReturn(result) }
        return builder.irBlock(resultType = listType) {
            +helper
            +irCall(helper.symbol)
        }
    }

    private fun collectRoots(roots: List<IrCall>, builder: DeclarationIrBuilder, caller: IrFile?): IrExpression? {
        val setFactory = collectionFunction("mutableSetOf")
        val listFactory = collectionFunction("mutableListOf")
        val reverse = collectionFunction("reverse")
        if (setFactory == null || listFactory == null || reverse == null) return null
        return builder.irBlock(resultType = listType) {
            val seen = irTemporary(irCall(setFactory, seenType).apply { putTypeArgumentCompat(0, builtIns.stringType) })
            val modules = irTemporary(irCall(listFactory, listType).apply { putTypeArgumentCompat(0, module) })
            for (call in roots.asReversed()) +invoke(builder, call, caller, seen, modules)
            +irCall(reverse).apply {
                putTypeArgumentCompat(0, module)
                setExtensionReceiverArgument(irGet(modules))
            }
            +irGet(modules)
        }
    }
}
