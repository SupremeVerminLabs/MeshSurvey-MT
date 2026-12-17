package meshsurvey.core.radio

/**
 * Where a radio's connection stands while it is not ready yet, for a progress bar: which step, how far, and whether the radio is
 * still answering. Built by [RadioClient.progress] from what the app already tracks; reading it sends nothing to the radio.
 */
data class ConnectProgress(
    /** 1-based step number and how many steps this kind of radio has (3 for Meshtastic, 4 for MeshCore). */
    val step: Int,
    val steps: Int,
    /** Short name of the step, e.g. "Reading known nodes". */
    val label: String,
    /** Items received so far in this step (settings items or known nodes), when the step counts something. */
    val count: Int?,
    /** Which try of this step (1 = first) and how many the app makes before giving up. */
    val attempt: Int,
    val maxAttempts: Int,
    /** Seconds since this step started. */
    val stepSeconds: Int,
    /** Seconds since the radio last sent anything (or since the step started, if it has sent nothing in this step). */
    val quietSeconds: Int,
    val health: Health,
    /** One plain sentence on what is happening or what to try; null when there is nothing to add. */
    val hint: String?,
) {
    enum class Health { WORKING, SLOW, STUCK }

    /** 0..1 across all steps; a step that counts items fills its share slowly as items arrive. */
    val fraction: Float get() {
        val inner = when {
            count != null && count > 0 -> 1f - 1f / (1f + count / 40f)
            else -> 0.15f
        }
        return ((step - 1 + inner.coerceIn(0f, 0.95f)) / steps).coerceIn(0f, 1f)
    }

    /** "Step 3 of 4: Reading known nodes (212 so far)". */
    val title: String get() = "Step $step of $steps: $label" +
        (count?.takeIf { it > 0 }?.let { " ($it so far)" } ?: "") +
        (if (attempt > 1) " · try $attempt of $maxAttempts" else "")

    /** The line under the bar: still receiving, waiting, or looks stuck. */
    val status: String get() = when (health) {
        Health.WORKING -> if (count != null && count > 0) "Receiving from the radio" else "Working (${stepSeconds} s)"
        Health.SLOW -> "Waiting for the radio: no reply for $quietSeconds s"
        Health.STUCK -> "Looks stuck: no reply for $quietSeconds s"
    }

    companion object {
        const val PAIRING_HINT = "Bluetooth is still connecting. If a PIN is asked for, use the one on the radio's screen (often 123456)."
        const val HELD_HINT = "The radio may be connected to a phone or another computer. Close other apps using it, or Disconnect and try again."
        const val RETRY_HINT = "The app asks again by itself, up to 3 times, then says why it stopped."
        const val CONTACTS_HINT = "The radio stopped sending its node list. The app carries on with the nodes it has in a few seconds."
        const val BIG_LIST_HINT = "MeshCore radios send every node they know one by one, so a long list takes a while."
    }
}
