package meshsurvey.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import meshsurvey.core.store.SqlStore
import meshsurvey.core.update.UpdateChannel
import meshsurvey.core.update.UpdateManifest
import meshsurvey.core.update.UpdateOffer
import meshsurvey.core.update.Updates

/**
 * Settings → Updates. Contacts GitHub only when the user taps "Check for updates" (never on its own), and downloads only when
 * they tap Install. Lives in [UiModel], so a download keeps going when the settings dialog is closed.
 */
class AppUpdater(private val platform: PlatformServices, private val store: SqlStore, private val scope: CoroutineScope) {
    sealed interface State {
        data object Idle : State
        data object Checking : State
        data class UpToDate(val message: String) : State
        data class Available(val offer: UpdateOffer, val note: String? = null) : State
        data class Downloading(val offer: UpdateOffer, val progress: Float) : State
        data class Done(val message: String) : State
        data class Failed(val message: String) : State
    }

    var channel by mutableStateOf(UpdateChannel.fromSetting(store.getMeta(CHANNEL_KEY)))
        private set
    var state by mutableStateOf<State>(State.Idle)
        private set
    val busy get() = state is State.Checking || state is State.Downloading

    fun selectChannel(c: UpdateChannel) {
        if (busy || c == channel) return
        channel = c
        store.setMeta(CHANNEL_KEY, c.name)
        state = State.Idle
    }

    fun check() {
        if (meshsurvey.core.toolkit.BuildVariant.updatesBlocked != null) return
        val support = platform.updateSupport as? UpdateSupport.Available ?: return
        if (busy) return
        val ch = channel
        state = State.Checking
        scope.launch {
            state = withContext(Dispatchers.Default) {
                val beta = fetch(UpdateChannel.BETA)
                val alpha = if (ch == UpdateChannel.ALPHA) fetch(UpdateChannel.ALPHA) else Fetched.NotPublished
                outcome(support, ch, beta, alpha)
            }
        }
    }

    fun install() {
        if (meshsurvey.core.toolkit.BuildVariant.updatesBlocked != null) return
        val offer = (state as? State.Available)?.offer ?: return
        state = State.Downloading(offer, 0f)
        scope.launch {
            var last = -1
            state = withContext(Dispatchers.Default) {
                try {
                    val r = platform.installUpdate(offer) { p ->
                        val pct = (p * 100).toInt()
                        if (pct != last) { last = pct; state = State.Downloading(offer, p.coerceIn(0f, 1f)) }
                    }
                    if (r.tryAgain) State.Available(offer, r.message) else State.Done(r.message)
                } catch (e: Exception) {
                    State.Failed("Update failed: ${e.message ?: e::class.simpleName}")
                }
            }
        }
    }

    private sealed interface Fetched {
        data class Ok(val m: UpdateManifest) : Fetched
        data object NotPublished : Fetched
        data class Error(val message: String) : Fetched
    }

    private fun fetch(c: UpdateChannel): Fetched = try {
        Fetched.Ok(Updates.parse(platform.httpGet(Updates.manifestUrl(c))))
    } catch (e: Exception) {
        val m = e.message ?: e::class.simpleName ?: "error"
        // A channel with nothing published yet answers 404: that is not an error.
        if (m.startsWith("HTTP 404")) Fetched.NotPublished else Fetched.Error(m)
    }

    private fun outcome(support: UpdateSupport.Available, ch: UpdateChannel, beta: Fetched, alpha: Fetched): State {
        val betaM = (beta as? Fetched.Ok)?.m
        val alphaM = (alpha as? Fetched.Ok)?.m
        Updates.choose(support.build, support.platform, ch, betaM, alphaM)?.let { return State.Available(it) }
        val errors = listOfNotNull((beta as? Fetched.Error)?.message?.let { "beta: $it" }, (alpha as? Fetched.Error)?.message?.let { "alpha: $it" })
        val newest = listOfNotNull(betaM, alphaM.takeIf { ch == UpdateChannel.ALPHA }).maxByOrNull { it.build }
        return when {
            newest == null && errors.isNotEmpty() -> State.Failed("Could not check for updates (${errors.joinToString("; ")})")
            newest == null -> State.UpToDate("No ${ch.label.lowercase()} builds are published yet.")
            else -> State.UpToDate(buildString {
                append("You have the newest ${ch.label.lowercase()} build")
                if (newest.build < support.build) append(" or a newer one")
                append(" (published: ${newest.channel.label} ${newest.version}, build ${newest.build}).")
                if (errors.isNotEmpty()) append(" Some checks failed: ${errors.joinToString("; ")}.")
            })
        }
    }

    companion object { const val CHANNEL_KEY = "update_channel" }
}
