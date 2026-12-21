package godau.fynn.usagedirectplus.persistence

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.documentfile.provider.DocumentFile
import godau.fynn.usagedirectplus.R
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.GZIPOutputStream

/**
 * A finished export. Carries the document URI as well as the name so the file can be shared
 * without exporting it a second time.
 */
data class ExportResult(
    val filename: String,
    val uri: Uri,
    val mimeType: String,
)

object Export {

    private const val MIME_TYPE = "application/vnd.sqlite3"
    private const val MIME_TYPE_GZ = "application/gzip"

    @JvmStatic
    @Throws(IOException::class)
    fun exportHistoryDatabase(saveToData: Intent, context: Context) {
        val uri = saveToData.data ?: throw IOException("No export destination")
        withSnapshot(context) { snapshot ->
            writeSnapshot(context, snapshot, uri, "wt", compress = false)
        }

        Toast.makeText(context, R.string.export_okay, Toast.LENGTH_SHORT).show()
    }

    @JvmStatic
    @Throws(IOException::class)
    fun exportToDirectory(context: Context, directory: DocumentFile, compress: Boolean): ExportResult {
        val timestamp = SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.US).format(Date())
        val ext = if (compress) "sqlite3.gz" else "sqlite3"
        val filename = "usageDirectPlus-$timestamp.$ext"
        val mimeType = if (compress) MIME_TYPE_GZ else MIME_TYPE

        return withSnapshot(context) { snapshot ->
            val outputFile = directory.createFile(mimeType, filename)
                ?: throw IOException("Could not create output file")
            try {
                writeSnapshot(context, snapshot, outputFile.uri, "w", compress)
                ExportResult(filename, outputFile.uri, mimeType)
            } catch (e: IOException) {
                outputFile.delete()
                throw e
            }
        }
    }

    @Synchronized
    internal fun <T> withSnapshot(context: Context, action: (File) -> T): T {
        val snapshot = DatabaseSnapshot.create(context)
        try {
            return action(snapshot)
        } finally {
            snapshot.delete()
        }
    }

    internal fun writeSnapshot(context: Context, snapshot: File, uri: Uri, mode: String, compress: Boolean) {
        snapshot.inputStream().use { inputStream ->
            val rawOutputStream = context.contentResolver.openOutputStream(uri, mode)
                ?: throw IOException("Could not open output stream")
            rawOutputStream.use { raw ->
                if (compress) {
                    GZIPOutputStream(raw).use { inputStream.copyTo(it) }
                } else {
                    inputStream.copyTo(raw)
                }
            }
        }
    }
}
