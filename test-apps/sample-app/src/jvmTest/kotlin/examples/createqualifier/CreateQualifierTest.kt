package examples.createqualifier

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication

class CreateQualifierTest {

    private val koin = koinApplication { modules(createQualifierModule) }.koin

    @Test
    fun qualifier_on_the_call_is_kept() {
        assertTrue(koin.get<Repo>(named(Mode.CACHED)) is RealRepo)
        assertTrue(koin.get<Repo>(named(Mode.LIVE)) is AnnotatedRepo)
        assertTrue(koin.get<Repo>(named("text")) is RealRepo)
    }

    @Test
    fun annotated_target_is_registered_under_the_declared_type() {
        assertTrue(koin.get<Repo>(named("annotated")) is AnnotatedRepo)
        assertTrue(koin.get<Repo>(named("provided")) is RealRepo)
        assertTrue(koin.get<Store<String>>(named("store")) is TextStore)
        assertNull(koin.getOrNull<AnnotatedRepo>(named("annotated")))
    }
}
