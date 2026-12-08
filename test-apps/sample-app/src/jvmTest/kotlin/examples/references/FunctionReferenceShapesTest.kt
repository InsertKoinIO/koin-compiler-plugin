package examples.references

import androidx.lifecycle.ViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.koin.core.KoinApplication
import org.koin.core.annotation.InjectedParam
import org.koin.core.module.Module
import org.koin.core.module.dsl.factoryOf
import org.koin.core.module.dsl.new
import org.koin.core.module.dsl.scopedOf
import org.koin.core.module.dsl.singleOf
import org.koin.core.module.dsl.viewModelOf
import org.koin.core.parameter.ParametersHolder
import org.koin.core.parameter.parametersOf
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.koin.plugin.module.dsl.create
import org.koin.plugin.module.dsl.factory
import org.koin.plugin.module.dsl.scoped
import org.koin.plugin.module.dsl.single

class Dependency
class ByFunction(val dependency: Dependency)
class ByLazyFunction(val dependency: Lazy<Dependency>)
class Generic<T>(val dependency: Dependency)
class ByConstructor(val generic: Generic<String>)
class ByNew(val dependency: Dependency)
class ByFactoryOf(val dependency: Dependency)
class ByViewModelOf(val dependency: Dependency) : ViewModel()
class ScopeOwner
class ByScopedOf(val dependency: Dependency)
class ByScopedCreate(val dependency: Dependency)
class WithParam(@InjectedParam val id: String, val dependency: Dependency)
class FromHelper(val dependency: Dependency)

fun provideByFunction(dependency: Dependency): ByFunction = ByFunction(dependency)
fun provideByLazyFunction(dependency: Lazy<Dependency>): ByLazyFunction = ByLazyFunction(dependency)
fun provideGeneric(dependency: Dependency): Generic<String> = Generic(dependency)
fun idParameters(): ParametersHolder = parametersOf("id-1")

private fun Module.helperDefinitions() {
    single<FromHelper>()
}

val referenceShapesModule = module {
    singleOf(::Dependency)
    single<ByFunction> { create(::provideByFunction) }
    single { create(::provideByLazyFunction) }
    single { create(::provideGeneric) }
    single { create(::ByConstructor) }
    single { new(::ByNew) }
    factoryOf(::ByFactoryOf)
    viewModelOf(::ByViewModelOf)
    factory<WithParam>()
    scope<ScopeOwner> {
        scopedOf(::ByScopedOf)
        scoped { create(::ByScopedCreate) }
    }
    val helper: Module.() -> Unit = Module::helperDefinitions
    helper()
}

fun KoinApplication.loadReferenceShapes() {
    modules(referenceShapesModule)
}

/**
 * Every place the plugin reads a `::name` reference. Kotlin changed the IR form of a reference
 * in 2.5.0, and the plugin's own test harness runs an earlier Kotlin: this build is the guard.
 */
class FunctionReferenceShapesTest {

    @Test
    fun every_reference_shape_resolves() {
        val application = koinApplication(KoinApplication::loadReferenceShapes)
        val koin = application.koin
        val dependency = koin.get<Dependency>()

        assertSame(dependency, koin.get<ByFunction>().dependency)
        assertSame(dependency, koin.get<ByLazyFunction>().dependency.value)
        assertSame(dependency, koin.get<Generic<String>>().dependency)
        assertSame(dependency, koin.get<ByConstructor>().generic.dependency)
        assertSame(dependency, koin.get<ByNew>().dependency)
        assertSame(dependency, koin.get<ByFactoryOf>().dependency)
        assertSame(dependency, koin.get<ByViewModelOf>().dependency)
        assertSame(dependency, koin.get<FromHelper>().dependency)
        assertEquals("id-1", koin.get<WithParam>(parameters = ::idParameters).id)

        val scope = koin.createScope("references", named<ScopeOwner>())
        assertSame(dependency, scope.get<ByScopedOf>().dependency)
        assertSame(dependency, scope.get<ByScopedCreate>().dependency)

        application.close()
    }
}
