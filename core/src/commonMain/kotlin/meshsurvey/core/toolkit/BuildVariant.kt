package meshsurvey.core.toolkit

/**
 * Which build this is. The experimental branch `experimental/toolkit-prealpha` builds the "MeshSurvey Toolkit · PRE-ALPHA"
 * variant (Gradle property `meshsurvey.toolkitPrealpha=true`): its own Android application id and Windows data folder, no
 * release signing, no in-app updates and no community writes. The app entry points call [enableToolkitPrealpha] once at
 * startup; everything else only reads [toolkitPrealpha]. Stable builds never call it, so nothing changes for them.
 */
object BuildVariant {
    const val TOOLKIT_LABEL = "MeshSurvey Toolkit · PRE-ALPHA"
    const val TOOLKIT_SHORT = "PRE-ALPHA"

    @kotlin.concurrent.Volatile
    var toolkitPrealpha: Boolean = false
        private set

    fun enableToolkitPrealpha() { toolkitPrealpha = true }

    /** Test hook: return to the stable behaviour. */
    internal fun resetForTests() { toolkitPrealpha = false }

    /**
     * The Field Edition interface and tools (dashboard, chat, tools, field map, observer, firmware page). Merged into the
     * stable app on 2026-12-15 ("make the pre-alpha the alpha"), so it is on in every build; [toolkitPrealpha] now only
     * keeps the separate pre-alpha install apart (application id, data folder, no updates, no community writes, ribbon).
     */
    val fieldEdition: Boolean get() = true

    /** Why community uploads, withdrawals and reports are refused, or null when they are allowed. */
    val communityWritesBlocked: String?
        get() = if (toolkitPrealpha) "Community sharing is switched off in the pre-alpha toolkit build. Nothing was sent. " +
            "Use the stable MeshSurvey app to contribute." else null

    /** Why in-app updates are refused, or null when they are allowed. */
    val updatesBlocked: String?
        get() = if (toolkitPrealpha) "The pre-alpha toolkit build does not update itself. Install a newer pre-alpha build " +
            "from the experimental branch's CI artifacts by hand." else null

    /** Product name for titles, reports and exports. */
    fun productName(stable: String = "MeshSurvey Lite"): String = if (toolkitPrealpha) TOOLKIT_LABEL else stable
}
