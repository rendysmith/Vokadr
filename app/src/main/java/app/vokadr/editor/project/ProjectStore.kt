package app.vokadr.editor.project

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import app.vokadr.core.Project
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Saves projects as .vok (JSON). The autosave file lives in app storage and is rewritten a moment
 * after every change, so a crash loses at most the last second or two of work.
 */
class ProjectStore(context: Context) {
    private val app = context.applicationContext
    private val autosave = File(app.filesDir, "autosave.${Project.EXTENSION}")
    private val prefs = app.getSharedPreferences("project", Context.MODE_PRIVATE)

    /** Document the current project was last saved to / opened from (null = never saved). */
    var currentUri: Uri?
        get() = prefs.getString("uri", null)?.let(Uri::parse)
        set(v) { prefs.edit().putString("uri", v?.toString()).apply() }

    suspend fun writeAutosave(p: Project) = withContext(Dispatchers.IO) {
        val tmp = File(autosave.path + ".tmp")
        tmp.writeText(Project.encode(p))
        if (!tmp.renameTo(autosave)) { autosave.delete(); tmp.renameTo(autosave) }
    }

    suspend fun readAutosave(): Project? = withContext(Dispatchers.IO) {
        if (!autosave.exists()) return@withContext null
        runCatching { Project.decode(autosave.readText()) }.getOrNull()
    }

    suspend fun clearAutosave() = withContext(Dispatchers.IO) { autosave.delete(); Unit }

    suspend fun saveTo(uri: Uri, p: Project) = withContext(Dispatchers.IO) {
        app.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(Project.encode(p).toByteArray()) }
        keepAccess(uri, write = true)
        currentUri = uri
    }

    suspend fun open(uri: Uri): Project = withContext(Dispatchers.IO) {
        val text = app.contentResolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) }
        val p = Project.decode(text)
        keepAccess(uri, write = true)
        currentUri = uri
        p
    }

    fun displayName(uri: Uri): String? = runCatching {
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    private fun keepAccess(uri: Uri, write: Boolean) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or (if (write) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
        runCatching { app.contentResolver.takePersistableUriPermission(uri, flags) }
    }

    /** Keeps read access to imported media so projects reopen after a restart. */
    fun keepMediaAccess(uri: Uri) {
        runCatching { app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }
}
