package repro.app

import org.koin.core.annotation.Scope
import repro.orphan.OrphanMarker
import repro.orphan.OrphanSelf
import repro.orphan.OrphanSelfProvided
import repro.orphan.OrphanSession

// Scope markers are not definitions: every target MUST report KOIN-D001 for the three.
@Scope(OrphanSession::class)
class NeedsMarkers(val marker: OrphanMarker, val self: OrphanSelf, val selfProvided: OrphanSelfProvided)
