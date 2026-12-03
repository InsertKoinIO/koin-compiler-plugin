package repro.export.dslb

import org.koin.core.annotation.Single
import repro.export.core.SharedClient

// #149, FIR-built: a top-level provider of one type in two libraries.
@Single
fun sharedClientB(): SharedClient = SharedClient()

