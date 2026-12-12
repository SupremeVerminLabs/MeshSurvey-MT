package meshsurvey.core

import meshsurvey.core.analysis.DualRunGuard
import meshsurvey.core.analysis.DualRunGuard.Action
import kotlin.test.Test
import kotlin.test.assertEquals

class DualRunGuardTest {
    private class Radio(val name: String)
    private val r1 = Radio("1"); private val r2 = Radio("2"); private val r3 = Radio("3")

    @Test fun reselectingTheSameRadioDoesNothing() {
        assertEquals(Action.NOTHING, DualRunGuard.onPick(r1 to r2, r1, r2, heard = 40))
        assertEquals(Action.NOTHING, DualRunGuard.onPick(r1 to r2, r1, r2, heard = 0))
    }

    @Test fun replacingACountedRunAsksFirst() {
        assertEquals(Action.CONFIRM, DualRunGuard.onPick(r1 to r2, r3, r2, heard = 1))
        assertEquals(Action.CONFIRM, DualRunGuard.onNewRun(heard = 12))
    }

    @Test fun anEmptyRunJustRestarts() {
        assertEquals(Action.START, DualRunGuard.onPick(r1 to r2, r3, r2, heard = 0))
        assertEquals(Action.START, DualRunGuard.onPick<Radio>(null, r1, r2, heard = 0))
        assertEquals(Action.START, DualRunGuard.onNewRun(heard = 0))
    }

    @Test fun aRadioDroppingOutPausesACountedRunInsteadOfReplacingIt() {
        assertEquals(Action.PAUSE, DualRunGuard.onPairingChanged(r1 to r2, r1, r3, heard = 25))
        assertEquals(Action.START, DualRunGuard.onPairingChanged(r1 to r2, r1, r3, heard = 0))
        assertEquals(Action.NOTHING, DualRunGuard.onPairingChanged(r1 to r2, r1, r2, heard = 25))
    }
}
