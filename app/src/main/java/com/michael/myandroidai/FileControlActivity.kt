package com.michael.myandroidai

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.util.zip.ZipInputStream
import kotlin.concurrent.thread

/**
 * User-directed ZIP extraction using Android's Storage Access Framework.
 * No broad storage permission is requested; the user chooses both source and destination.
 */
class FileControlActivity : Activity() {
    private var archiveUri: Uri? = null
    private var destinationTreeUri: Uri? = null
    private lateinit var archiveStatus: TextView
    private lateinit var destinationStatus: TextView
    private lateinit var extractButton: Button
    private lateinit var progressStatus: TextView

    private val pickArchiveCode = 7101
    private val pickDestinationCode = 7102
    private val maxEntries = 1_000
    private val maxTotalBytes = 256L * 1024L * 1024L
    private val maxEntryBytes = 64L * 1024L * 1024L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        render()
    }

    private fun render() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(22), dp(20), dp(24))
        }
        content.addView(label("File Control", 27f, Color.WHITE, true))
        content.addView(label(
            "Choose a ZIP archive and a destination folder. J.A.R.V.I.S. will extract the files there using Android's folder picker.",
            14f, 0xFFB9CBE8.toInt()
        ).apply { setPadding(0, dp(8), 0, dp(22)) })

        archiveStatus = label("No ZIP archive selected", 13f, 0xFFB9CBE8.toInt())
        content.addView(actionButton("Choose ZIP archive") { chooseArchive() })
        content.addView(archiveStatus.apply { setPadding(0, dp(8), 0, dp(18)) })

        destinationStatus = label("No destination folder selected", 13f, 0xFFB9CBE8.toInt())
        content.addView(actionButton("Choose destination folder") { chooseDestination() })
        content.addView(destinationStatus.apply { setPadding(0, dp(8), 0, dp(18)) })

        extractButton = actionButton("Extract files") { extractSelectedArchive() }
        extractButton.isEnabled = false
        extractButton.alpha = 0.45f
        content.addView(extractButton)

        progressStatus = label("Extraction has not started.", 13f, 0xFF9CB5DB.toInt())
        content.addView(progressStatus.apply { setPadding(0, dp(14), 0, dp(8)) })
        content.addView(actionButton("Back to assistant") { finish() })

        val scroll = ScrollView(this).apply {
            addView(content)
            isFillViewport = true
        }
        setContentView(scroll)
        window.statusBarColor = Color.rgb(2, 5, 19)
        window.navigationBarColor = Color.rgb(2, 5, 19)
    }

    private fun label(value: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

    private fun actionButton(title: String, action: () -> Unit) = Button(this).apply {
        text = title
        isAllCaps = false
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(6) }
    }

    private fun chooseArchive() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf(
                "application/zip",
                "application/x-zip-compressed",
                "application/octet-stream"
            ))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, pickArchiveCode)
    }

    private fun chooseDestination() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, pickDestinationCode)
    }

    @Deprecated("Uses SAF activity results for compatibility with the supported Android range")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        val persistableFlags = data.flags and (
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
        if (persistableFlags != 0) {
            try {
                takePersistablePermission(uri, persistableFlags)
            } catch (_: Exception) {
                // Some document providers issue temporary grants only; the current session can still proceed.
            }
        }
        when (requestCode) {
            pickArchiveCode -> {
                archiveUri = uri
                archiveStatus.text = displayName(uri) ?: "ZIP archive selected"
            }
            pickDestinationCode -> {
                destinationTreeUri = uri
                destinationStatus.text = displayName(uri) ?: "Destination folder selected"
            }
        }
        updateExtractButton()
    }

    @Suppress("WrongConstant")
    private fun takePersistablePermission(uri: Uri, flags: Int) {
        // Caller masks flags to the SAF read/write grant bits before reaching this method.
        contentResolver.takePersistableUriPermission(uri, flags)
    }

    private fun displayName(uri: Uri): String? = try {
        contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (cursor.moveToFirst() && index >= 0) cursor.getString(index) else null
            }
    } catch (_: Exception) {
        null
    }

    private fun updateExtractButton() {
        val enabled = archiveUri != null && destinationTreeUri != null
        extractButton.isEnabled = enabled
        extractButton.alpha = if (enabled) 1f else 0.45f
    }

    private fun extractSelectedArchive() {
        val source = archiveUri ?: return
        val tree = destinationTreeUri ?: return
        extractButton.isEnabled = false
        progressStatus.text = "Preparing extraction…"
        thread(name = "zip-extractor") {
            val result = runCatching { extractZip(source, tree) }
            runOnUiThread {
                extractButton.isEnabled = true
                updateExtractButton()
                result.onSuccess { count ->
                    progressStatus.text = "Finished. Extracted $count file(s)."
                    Toast.makeText(this, "Extracted $count file(s).", Toast.LENGTH_LONG).show()
                }.onFailure { error ->
                    progressStatus.text = "Extraction stopped: ${error.message ?: "unknown error"}"
                    Toast.makeText(this, "Extraction failed: ${error.message ?: "unknown error"}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun extractZip(source: Uri, tree: Uri): Int {
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val rootDocument = DocumentsContract.buildDocumentUriUsingTree(tree, rootId)
        val createdUris = mutableListOf<Uri>()
        val directories = mutableMapOf("" to rootDocument)
        var entries = 0
        var extractedFiles = 0
        var totalBytes = 0L

        try {
            val input = contentResolver.openInputStream(source)
                ?: throw IllegalStateException("Android could not open the selected archive.")
            ZipInputStream(BufferedInputStream(input)).use { zip ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val entry = zip.nextEntry ?: break
                    entries++
                    require(entries <= maxEntries) { "The archive contains too many entries (limit: $maxEntries)." }

                    val safePath = sanitizeEntryPath(entry.name)
                    if (safePath.isBlank()) {
                        zip.closeEntry()
                        continue
                    }
                    val parts = safePath.split("/")
                    var parentPath = ""
                    val directoryParts = if (entry.isDirectory) parts else parts.dropLast(1)
                    for (directoryName in directoryParts) {
                        parentPath = if (parentPath.isEmpty()) directoryName else "$parentPath/$directoryName"
                        if (directories[parentPath] == null) {
                            val parentUri = directories[parentPath.substringBeforeLast("/", "")]
                                ?: rootDocument
                            val newDirectory = DocumentsContract.createDocument(
                                contentResolver, parentUri, DocumentsContract.Document.MIME_TYPE_DIR, directoryName
                            ) ?: throw IllegalStateException("Could not create folder: $directoryName")
                            directories[parentPath] = newDirectory
                            createdUris.add(newDirectory)
                        }
                    }

                    if (!entry.isDirectory) {
                        val fileName = parts.last()
                        val parentUri = directories[parentPath] ?: rootDocument
                        val outputUri = DocumentsContract.createDocument(
                            contentResolver, parentUri, mimeTypeFor(fileName), fileName
                        ) ?: throw IllegalStateException("Could not create file: $fileName")
                        createdUris.add(outputUri)
                        var entryBytes = 0L
                        val output = contentResolver.openOutputStream(outputUri, "w")
                            ?: throw IllegalStateException("Could not write file: $fileName")
                        BufferedOutputStream(output).use { out ->
                            while (true) {
                                val read = zip.read(buffer)
                                if (read < 0) break
                                entryBytes += read
                                totalBytes += read
                                require(entryBytes <= maxEntryBytes) { "A file exceeds the 64 MB extraction limit." }
                                require(totalBytes <= maxTotalBytes) { "The archive exceeds the 256 MB total extraction limit." }
                                out.write(buffer, 0, read)
                            }
                        }
                        extractedFiles++
                    }
                    zip.closeEntry()
                }
            }
            return extractedFiles
        } catch (error: Exception) {
            createdUris.asReversed().forEach { uri ->
                runCatching { DocumentsContract.deleteDocument(contentResolver, uri) }
            }
            throw error
        }
    }

    private fun sanitizeEntryPath(raw: String): String {
        require(raw.length <= 240) { "An archive path is too long." }
        require(!raw.startsWith("/") && !raw.startsWith("\\")) { "Absolute archive paths are not allowed." }
        val normalized = raw.replace('\\', '/')
        val parts = normalized.split('/').filter { it.isNotBlank() }
        require(parts.isNotEmpty() && parts.none { it == "." || it == ".." || it.contains(':') }) {
            "The archive contains an unsafe file path."
        }
        return parts.joinToString("/")
    }

    private fun mimeTypeFor(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "txt" -> "text/plain"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "pdf" -> "application/pdf"
        "json" -> "application/json"
        "html", "htm" -> "text/html"
        "mp3" -> "audio/mpeg"
        "mp4" -> "video/mp4"
        else -> "application/octet-stream"
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

