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

// #149, IR-built: the same DSL definitions in two libraries, so each declares dsl_single(DslClient) and dsl_factory(DslClient).
class DslClient

// #146, FIR-built: provided from iosMain in two libraries, a source set below the one that declares the KLIB marker.
class IosClient
