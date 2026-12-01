package meshsurvey.core.map

/** Keeps one local tile database open. Opening, reading and retiring a source share the same lock. */
class MbTilesCache(private val open: (String) -> MbTiles?) {
    private var path: String? = null
    private var source: MbTiles? = null

    @Synchronized
    fun tile(path: String, z: Int, x: Int, y: Int): ByteArray? {
        if (this.path != path) {
            retire()
            source = open(path) ?: return null
            this.path = path
        }
        return source?.tile(z, x, y)
    }

    @Synchronized
    fun remove(path: String, delete: () -> Boolean): Boolean {
        if (this.path == path) retire()
        return delete()
    }

    @Synchronized
    fun retain(path: String?) {
        if (this.path != path) retire()
    }

    private fun retire() {
        val previous = source
        source = null
        path = null
        previous?.close()
    }
}
