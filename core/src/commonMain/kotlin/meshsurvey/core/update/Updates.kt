package meshsurvey.core.update

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/**
 * Update channels. Beta = builds the owner tagged (vX.Y.0, published as GitHub releases). Alpha = the newest green build of
 * main, republished by CI to a single rolling pre-release tagged "alpha". An alpha user is also offered a newer beta.
 */
enum class UpdateChannel(val label: String, val wire: String) {
    BETA("Beta", "beta"), ALPHA("Alpha", "alpha");

    companion object {
        /** The saved setting; anything unknown (or nothing saved) is Beta. */
        fun fromSetting(s: String?): UpdateChannel = entries.firstOrNull { it.name == s } ?: BETA
    }
}

/** One installable file of a build: [platform] is "android" (APK) or "windows" (MSI). */
data class UpdateFile(val platform: String, val name: String, val sha256: String, val size: Long)

/** The update.json published next to each build's files. [build] is the CI run number, which only ever increases. */
data class UpdateManifest(
    val channel: UpdateChannel,
    val tag: String,
    val version: String,
    val build: Int,
    val commit: String,
    val files: List<UpdateFile>,
) {
    fun file(platform: String): UpdateFile? = files.firstOrNull { it.platform == platform }
}

/** A build newer than the installed one, and where its file for this platform is downloaded from. */
data class UpdateOffer(val manifest: UpdateManifest, val file: UpdateFile, val url: String)

object Updates {
    const val REPO = "SupremeVerminLabs/MeshSurvey-MT"
    /** Refuse anything larger: the APK and MSI are tens of MB. */
    const val MAX_FILE_BYTES = 400L * 1024 * 1024
    const val SCHEMA = 1

    private val EXTENSION = mapOf("android" to ".apk", "windows" to ".msi")
    private val PLAIN_NAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]*")
    private val HEX64 = Regex("[0-9a-f]{64}")
    private val BETA_TAG = Regex("v[0-9]+\\.[0-9]+\\.[0-9]+")

    /** Fixed addresses, so checking needs no GitHub API (and no API rate limit). "latest" never points at a pre-release. */
    fun manifestUrl(channel: UpdateChannel): String = when (channel) {
        UpdateChannel.ALPHA -> "https://github.com/$REPO/releases/download/alpha/update.json"
        UpdateChannel.BETA -> "https://github.com/$REPO/releases/latest/download/update.json"
    }

    fun fileUrl(m: UpdateManifest, f: UpdateFile): String = "https://github.com/$REPO/releases/download/${m.tag}/${f.name}"

    /** Reads update.json. Throws [IllegalArgumentException] with a reason if it is malformed or names an unsafe file. */
    fun parse(text: String): UpdateManifest {
        val o = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrElse { throw IllegalArgumentException("update.json is not JSON") }
        fun str(obj: JsonObject, k: String) = runCatching { obj.getValue(k).jsonPrimitive.content }
            .getOrElse { throw IllegalArgumentException("update.json has no \"$k\"") }
        fun num(obj: JsonObject, k: String) = runCatching { obj.getValue(k).jsonPrimitive.long }
            .getOrElse { throw IllegalArgumentException("update.json has no number \"$k\"") }

        val schema = runCatching { o.getValue("schema").jsonPrimitive.int }.getOrNull()
        require(schema == SCHEMA) { "update.json schema $schema is not supported by this version (expected $SCHEMA)" }
        val channel = UpdateChannel.entries.firstOrNull { it.wire == str(o, "channel") }
            ?: throw IllegalArgumentException("Unknown update channel ${str(o, "channel")}")
        val tag = str(o, "tag")
        when (channel) {
            UpdateChannel.ALPHA -> require(tag == "alpha") { "Alpha build with tag $tag" }
            UpdateChannel.BETA -> require(BETA_TAG.matches(tag)) { "Beta build with tag $tag" }
        }
        val build = num(o, "build")
        require(build in 1..Int.MAX_VALUE) { "Invalid build number $build" }
        val files = runCatching { o.getValue("files").jsonArray }.getOrElse { throw IllegalArgumentException("update.json has no files") }
            .map { e ->
                val f = e.jsonObject
                val platform = str(f, "platform")
                val name = str(f, "name")
                val sha = str(f, "sha256").lowercase()
                val size = num(f, "size")
                val ext = EXTENSION[platform]
                if (ext != null) {
                    require(PLAIN_NAME.matches(name) && name.endsWith(ext)) { "Unsafe or wrong file name for $platform: $name" }
                    require(HEX64.matches(sha)) { "Invalid SHA-256 for $name" }
                    require(size in 1..MAX_FILE_BYTES) { "Invalid size $size for $name" }
                }
                UpdateFile(platform, name, sha, size)
            }
            .filter { it.platform in EXTENSION }
        return UpdateManifest(channel, tag, str(o, "version"), build.toInt(), str(o, "commit"), files)
    }

    /**
     * The build to offer, or null when nothing is newer than [currentBuild]. [beta] and [alpha] are what the two manifest URLs
     * returned (null when missing or unreadable); a manifest of the wrong channel in a slot is ignored.
     */
    fun choose(currentBuild: Int, platform: String, channel: UpdateChannel, beta: UpdateManifest?, alpha: UpdateManifest?): UpdateOffer? =
        listOfNotNull(
            beta?.takeIf { it.channel == UpdateChannel.BETA },
            alpha?.takeIf { it.channel == UpdateChannel.ALPHA && channel == UpdateChannel.ALPHA },
        )
            .filter { it.build > currentBuild }
            .mapNotNull { m -> m.file(platform)?.let { UpdateOffer(m, it, fileUrl(m, it)) } }
            .maxByOrNull { it.manifest.build }
}
