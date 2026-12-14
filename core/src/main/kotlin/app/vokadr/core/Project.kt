package app.vokadr.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Contents of a .vok project file (JSON). */
@Serializable
data class Project(
    val format: Int = FORMAT,
    val app: String = "Vokadr",
    val name: String = "",
    val timeline: Timeline = Timeline(),
    val silence: SilenceParams = SilenceParams(),
    val punchIn: Boolean = false,
    val resolution: Int = 1080,
    val nextId: Long = 1,
) {
    companion object {
        const val FORMAT = 1
        const val EXTENSION = "vok"
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; prettyPrint = false }

        fun encode(p: Project): String = json.encodeToString(p)
        fun decode(text: String): Project = json.decodeFromString<Project>(text)
    }
}
