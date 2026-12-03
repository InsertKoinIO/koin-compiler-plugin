package repro.export.dslb

import org.koin.dsl.module
import repro.export.core.ExportLogger

// #149: the same deferred call site (callsite) in two libraries.
class DslBService(val logger: ExportLogger)

val dslBModule = module {
    single { DslBService(get<ExportLogger>()) }
}
