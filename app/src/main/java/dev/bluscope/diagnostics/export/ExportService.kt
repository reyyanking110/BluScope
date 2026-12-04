package dev.bluscope.diagnostics.export

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Writes a report to app-private storage and hands back a share intent.
 *
 * Files go to the FileProvider-backed `exports/` directory rather than external storage:
 *  - no storage permission is needed on any API level;
 *  - a diagnostic report contains device addresses and serial numbers, so it should not be
 *    world-readable on the SD card;
 *  - the share sheet lets the operator put it wherever they actually want it.
 *
 * Each format is written with a deterministic, sortable filename so a support ticket can
 * reference it by name.
 */
@Singleton
class ExportService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val jsonExporter: JsonExporter,
    private val csvExporter: CsvExporter,
    private val pdfExporter: PdfExporter,
) {

    enum class Format(val extension: String, val mimeType: String, val label: String) {
        JSON(JsonExporter.FILE_EXTENSION, JsonExporter.MIME_TYPE, "JSON"),
        CSV(CsvExporter.FILE_EXTENSION, CsvExporter.MIME_TYPE, "CSV"),
        PDF(PdfExporter.Companion.FILE_EXTENSION, PdfExporter.Companion.MIME_TYPE, "PDF"),
    }

    data class ExportedFile(
        val file: File,
        val uri: Uri,
        val format: Format,
        val byteCount: Long,
    )

    /**
     * Renders [data] in [format] and returns a content URI suitable for `ACTION_SEND`.
     */
    suspend fun export(data: ReportData, format: Format): ExportedFile = withContext(Dispatchers.IO) {
        val directory = File(context.filesDir, EXPORT_DIRECTORY).apply { mkdirs() }
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
            .format(java.util.Date(data.generatedAtMillis))
        val safeAddress = data.address.replace(":", "").take(12).ifEmpty { "device" }
        val file = File(directory, "bluscope-$safeAddress-$stamp.${format.extension}")

        when (format) {
            Format.JSON -> file.writeText(jsonExporter.export(data))
            Format.CSV -> file.writeText(csvExporter.export(data))
            Format.PDF -> file.outputStream().use { pdfExporter.export(data, it) }
        }

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.exports",
            file,
        )
        ExportedFile(file = file, uri = uri, format = format, byteCount = file.length())
    }

    /** Builds the share intent for an exported file. */
    fun shareIntent(export: ExportedFile, subject: String = "BlueScope diagnostic report"): Intent {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = export.format.mimeType
            putExtra(Intent.EXTRA_STREAM, export.uri)
            putExtra(Intent.EXTRA_SUBJECT, subject)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, "Share ${export.format.label} report")
    }

    /** Housekeeping: keep the export directory from growing without bound. */
    suspend fun pruneOldExports(keep: Int = MAX_RETAINED_FILES) = withContext(Dispatchers.IO) {
        val directory = File(context.filesDir, EXPORT_DIRECTORY)
        if (!directory.isDirectory) return@withContext
        directory.listFiles()
            ?.sortedByDescending { it.lastModified() }
            ?.drop(keep)
            ?.forEach { it.delete() }
    }

    companion object {
        const val EXPORT_DIRECTORY = "exports"
        const val MAX_RETAINED_FILES = 20
        const val PROVIDER_AUTHORITY_SUFFIX = ".exports"
    }
}
