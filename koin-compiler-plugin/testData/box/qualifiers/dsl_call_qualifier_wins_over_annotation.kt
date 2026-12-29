// The qualifier written on the definition call wins over the one annotated on the create() target,
// whatever its form: enum entry, string constant, or a value only known at runtime.
// Before the fix, an enum or runtime value was replaced by the annotation's qualifier.

// FILE: test.kt
import org.koin.core.annotation.Named
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.koin.plugin.module.dsl.create

enum class Mode { A, B }

@Named("annotated")
class ByConstructor

class ByFunction

@Named("annotated")
fun provideByFunction(): ByFunction = ByFunction()

fun runtimeKey(): String = listOf("run", "time").joinToString("")

fun box(): String {
    val m = module {
        single(named(Mode.A)) { create(::ByConstructor) }
        single(named(Mode.B)) { create(::ByConstructor) }
        single(named("constant")) { create(::ByConstructor) }
        single(named(runtimeKey())) { create(::ByConstructor) }

        single(named(Mode.A)) { create(::provideByFunction) }
        single(named(Mode.B)) { create(::provideByFunction) }
        single(named("constant")) { create(::provideByFunction) }
        single(named(runtimeKey())) { create(::provideByFunction) }
    }
    val koin = koinApplication { modules(m) }.koin
    val keys = listOf(named(Mode.A), named(Mode.B), named("constant"), named("runtime"))

    val constructed = keys.map { koin.getOrNull<ByConstructor>(it) ?: return "FAIL: no ByConstructor for $it" }
    if (constructed.toSet().size != keys.size) return "FAIL: ByConstructor definitions collapsed"
    val provided = keys.map { koin.getOrNull<ByFunction>(it) ?: return "FAIL: no ByFunction for $it" }
    if (provided.toSet().size != keys.size) return "FAIL: ByFunction definitions collapsed"

    if (koin.getOrNull<ByConstructor>(named("annotated")) != null) return "FAIL: @Named replaced a call qualifier (constructor)"
    if (koin.getOrNull<ByFunction>(named("annotated")) != null) return "FAIL: @Named replaced a call qualifier (function)"
    return "OK"
}
