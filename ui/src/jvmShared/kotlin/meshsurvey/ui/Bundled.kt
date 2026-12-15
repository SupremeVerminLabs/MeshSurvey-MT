package meshsurvey.ui

private object BundledMarker

actual fun bundledBytes(path: String): ByteArray? =
    runCatching { BundledMarker::class.java.classLoader?.getResourceAsStream(path.removePrefix("/"))?.use { it.readBytes() } }.getOrNull()
