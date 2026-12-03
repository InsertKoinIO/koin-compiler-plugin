package repro.export.dsla

import org.koin.dsl.module
import repro.export.core.ExportLogger

// #149: the same deferred call site (callsite) in two libraries.
class DslAService(val logger: ExportLogger)

val dslAModule = module {
    single { DslAService(get<ExportLogger>()) }
}
