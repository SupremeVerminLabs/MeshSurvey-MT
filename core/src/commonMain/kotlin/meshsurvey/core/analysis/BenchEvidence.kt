package meshsurvey.core.analysis

import meshsurvey.core.model.TestRx
import meshsurvey.core.model.TestTx
import meshsurvey.core.model.TxStatus

/**
 * What the hardware bench may call a pass (audit VER-01, VER-02). Pure functions over what was observed, so the rules are
 * tested offline: a check passes only on evidence that belongs to the probe or the test it sent, never on unrelated traffic.
 */
object BenchEvidence {
    enum class Result { PASS, INFO, FAIL }
    data class Verdict(val result: Result, val detail: String)

    /**
     * B3. [heartbeatAnswered] / [ownInfoAnswered]: a reply of the right kind arrived after the probe was sent
     * (see RadioClient.heartbeatReplies / ownInfoReplies). Answering only the fallback is INFO, not PASS: it works, but it is
     * not the heartbeat path the link watch prefers.
     */
    fun linkProbe(heartbeatAnswered: Boolean, ownInfoAnswered: Boolean): Verdict = when {
        heartbeatAnswered -> Verdict(Result.PASS, "heartbeat answered (queue-status reply; the firmware does not echo the heartbeat's nonce, so this shows a reply arrived, not which heartbeat)")
        ownInfoAnswered -> Verdict(Result.INFO, "heartbeat NOT answered; the own-info request was answered (fallback path, config_complete with the request's own id)")
        else -> Verdict(Result.FAIL, "no heartbeat reply and no own-info reply (other traffic from the radio does not count)")
    }

    /**
     * B5. [tx] is the sender's row for the one test this run sent; [rx] is what the receiver (B) logged. Only a reception with
     * the same test session, sequence number, packet id and sender counts as B receiving *this* test. Request refusal,
     * ACK and reception at B are reported separately. [receiverNode] null = no second radio: then only the destination's ACK exists.
     */
    fun ping(tx: TestTx?, rx: List<TestRx>, senderNode: Long?, receiverNode: Long?): Verdict {
        if (tx == null) return Verdict(Result.FAIL, "no test row was recorded for the ping")
        val refused = tx.status == TxStatus.NOT_TRANSMITTED
        val sender = "sender status ${tx.status}" + (tx.routingError?.let { " ($it)" } ?: "")
        if (refused) return Verdict(Result.FAIL, "$sender: the first radio refused or did not accept the test (not transmitted), so nothing was sent")
        val ack = tx.status == TxStatus.DELIVERED
        if (receiverNode == null) {
            return if (ack) Verdict(Result.PASS, "$sender; destination ACK (no second radio, so no reception log to compare)")
            else Verdict(Result.FAIL, "$sender; no destination ACK and no second radio to confirm a reception")
        }
        val match = rx.lastOrNull {
            it.testSessionId == tx.testSessionId && it.seq == tx.seq && (senderNode == null || it.fromNode == senderNode) &&
                (it.toNode == null || it.toNode == receiverNode) && (tx.packetId == null || it.packetId == tx.packetId)
        }
        val ackText = if (ack) "destination ACK" else "no ACK"
        return if (match != null) Verdict(Result.PASS, "$sender; $ackText; the second radio logged this test (RSSI ${match.rssi}, SNR ${match.snr})")
        else Verdict(Result.FAIL, "$sender; $ackText; the second radio did not log this test" +
            (if (ack) " although it was armed to (ACK but not logged)" else "") +
            (if (rx.isNotEmpty()) "; ${rx.size} other test reception(s) there do not match this session, sequence and packet" else ""))
    }
}
