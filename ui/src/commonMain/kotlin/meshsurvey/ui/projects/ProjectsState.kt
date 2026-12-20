package meshsurvey.ui.projects

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import meshsurvey.core.fleet.Deployment
import meshsurvey.core.fleet.Deployments
import meshsurvey.core.projects.CoverageReplay
import meshsurvey.core.projects.LinkCheck
import meshsurvey.core.projects.Project
import meshsurvey.core.projects.ProjectStore
import meshsurvey.core.projects.Projects
import meshsurvey.core.util.newId
import meshsurvey.ui.UiModel

/**
 * The projects on this device and which one is open, shared by every screen. The demo project lives in memory only and
 * is never saved; it exists so the screens can be tried (and rendered) before any real project.
 */
class ProjectsState(private val model: UiModel) {
    private val store = ProjectStore({ model.station.store.getMeta(it) }, { k, v -> model.station.store.setMeta(k, v) }, { model.station.clock.wallMs() })
    var list by mutableStateOf(store.load())
        private set
    /** True when the last save could not be read back and the copy before it was used. */
    val recovered get() = store.recovered
    var currentId by mutableStateOf(store.currentId)
        private set
    var demo by mutableStateOf(false)
    /** Which part of the project page is showing: home, link or replay. */
    var section by mutableStateOf("home")
    /** The start choices (I'm new, Connect my radio, Resume) are showing. */
    var showStart by mutableStateOf(false)

    private val demoProject by lazy { demoProject(model.station.clock.wallMs()) }

    val current: Project? get() = if (demo) demoProject else list.firstOrNull { it.id == currentId && !it.archived }

    fun save(new: List<Project>) {
        if (demo) return
        store.save(new); list = new
    }

    fun update(p: Project) { if (!demo) save(Projects.upsert(list, p)) }

    fun select(id: String?) {
        demo = false
        store.currentId = id; currentId = id
        val now = model.station.clock.wallMs()
        list.firstOrNull { it.id == id }?.let { save(Projects.upsert(list, it.copy(openedMs = now))) }
    }

    fun create(title: String, goal: String): Project {
        val p = Projects.newProject(newId(), title, model.station.clock.wallMs(), goal)
        save(list + p); select(p.id)
        return p
    }

    fun deployments(): List<Deployment> = if (demo) Deployments.demo(model.station.clock.wallMs()).map { it.copy(projectId = demoProject.id) }
        else Deployments.decode(model.station.store.getMeta(Deployments.META_KEY))

    companion object {
        const val DEMO_ID = "demo"

        fun demoProject(nowMs: Long): Project {
            val (route, runs) = LinkCheck.example(nowMs)
            return Projects.newProject(DEMO_ID, "Reach the cabin (demo)", nowMs - 20L * 86_400_000L, "Can I reach the cabin from the house with what I own?")
                .copy(route = route, runs = runs, grid = CoverageReplay.EXAMPLE, interests = listOf("reach", "repeater", "change"))
        }
    }
}
