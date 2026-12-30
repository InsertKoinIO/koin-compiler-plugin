package repro.export.dslb

import org.koin.core.qualifier.named
import org.koin.dsl.module
import repro.export.core.DslClient
import repro.export.core.ExportLogger

// #149: the same deferred call site (callsite) in two libraries.
class DslBService(val logger: ExportLogger)

val dslBModule = module {
    single { DslBService(get<ExportLogger>()) }
    // #149: the same dsl_single / dsl_factory in two libraries.
    single { DslClient() }
    factory(named("lazy")) { DslClient() }
}
