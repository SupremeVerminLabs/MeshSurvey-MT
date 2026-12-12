package meshsurvey.core.update

/**
 * Words for the result Android's package installer reports for an update session (the values of PackageInstaller.STATUS_*,
 * kept here so the wording is tested without Android).
 */
object InstallStatus {
    const val PENDING_USER_ACTION = -1
    const val SUCCESS = 0

    /** Null when the install worked; otherwise what to tell the user. */
    fun problem(status: Int, detail: String?): String? = when (status) {
        SUCCESS -> null
        2 -> "Android blocked the install (a device policy or Play Protect). Nothing changed."
        3 -> "Install cancelled. Nothing changed; tap Download and install to try again."
        4 -> "Android says the downloaded file is not a valid app. Check again for updates."
        5 -> "Android refused the update: it is signed with a different key than the installed app " +
            "(for example a debug build). Uninstall first, then install the release build."
        6 -> "Not enough storage to install the update. Free some space and try again."
        7 -> "This update does not support this phone's Android version."
        8 -> "Android's installer timed out. Try again."
        else -> "Android's installer failed (code $status)" + (detail?.takeIf { it.isNotBlank() }?.let { ": $it" } ?: "")
    }
}
