package meshsurvey.core

import meshsurvey.core.analysis.Selection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** GUI-07: a node chosen for the antenna plot may be missing after the receiver changes; that must not throw. */
class LabSelectionTest {
    private data class N(val num: Long)

    @Test fun selectionPresentInTheNewReceiversNodesIsKept() =
        assertEquals(N(2), Selection.stillAvailable(listOf(N(1), N(2)), 2L) { it.num })

    @Test fun selectionMissingFromTheNewReceiverGivesNullInsteadOfThrowing() =
        assertNull(Selection.stillAvailable(listOf(N(1)), 2L) { it.num })

    @Test fun nothingSelectedGivesNull() = assertNull(Selection.stillAvailable(listOf(N(1)), null) { it.num })
}
