package meshsurvey.core.analysis

object Selection {
    /** The option the user selected earlier, or null when it is no longer offered (e.g. the receiver changed); never throws (review GUI-07). */
    fun <T> stillAvailable(options: List<T>, selected: Long?, numOf: (T) -> Long): T? =
        if (selected == null) null else options.firstOrNull { numOf(it) == selected }
}
