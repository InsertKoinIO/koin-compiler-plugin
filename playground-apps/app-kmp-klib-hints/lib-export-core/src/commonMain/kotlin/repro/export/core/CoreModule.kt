package repro.export.core

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Configuration
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single

// #146 owner: its componentscan_ / configuration_default hints are relayed by every module that
// includes it (:lib-export-feature) or aggregates it (:app-export's @KoinApplication).
@Single
class CoreService

@Module
@ComponentScan("repro.export.core")
@Configuration
class ExportCoreModule

// #149: provided only by :app-export, so each DSL library defers its get<ExportLogger>() as a callsite hint.
interface ExportLogger

// #149, FIR-built: provided by an annotated function in two libraries, so each declares definition_function_single(SharedClient).
class SharedClient
