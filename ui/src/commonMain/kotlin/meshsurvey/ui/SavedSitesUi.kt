package meshsurvey.ui

import meshsurvey.core.plan.SavedSite
import meshsurvey.core.plan.SavedSites

/** Sites saved for a field check: read once from the local database, then kept in the model (toolkit M2A). */
internal fun UiModel.savedSites(): List<SavedSite> =
    savedSitesCache ?: SavedSites.decode(station.store.getMeta(SavedSites.META_KEY)).also { savedSitesCache = it }

/** Saves straight away, so killing the app right after keeps the change. */
internal fun UiModel.setSavedSites(list: List<SavedSite>) {
    station.store.setMeta(SavedSites.META_KEY, SavedSites.encode(list))
    savedSitesCache = list
}
