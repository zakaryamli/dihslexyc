package com.brahmadeo.supertonic.tts.importer

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.brahmadeo.supertonic.tts.data.DocumentRepository
import com.brahmadeo.supertonic.tts.data.SourceType
import com.brahmadeo.supertonic.tts.text.PdfTextCleaner
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.coroutines.coroutineContext

class ImageOnlyPdfException : IOException(
    "This PDF has no selectable text (it is probably scanned images)."
)

/**
 * Streams a PDF into the library page by page with PdfBox-Android.
 *
 * Pass 1 extracts each page once (to a temp text file on disk, never one big string) while
 * counting first/last lines to detect running headers and footers. Pass 2 re-reads the temp file
 * page by page, cleans it (headers, page numbers, hyphenation, soft wraps) and feeds the chunker,
 * which writes to Room in batches.
 */
class PdfImporter(
    private val context: Context,
    private val repo: DocumentRepository,
    private val scope: CoroutineScope
) {
    sealed interface State {
        data object Idle : State
        data class Running(val name: String, val page: Int, val total: Int, val phase: String) : State
        data class Done(val documentId: Long) : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state
    private var job: Job? = null

    fun start(uri: Uri) {
        if (job?.isActive == true) return
        job = scope.launch {
            _state.value = State.Running(displayName(uri), 0, 0, "Opening")
            _state.value = try {
                State.Done(import(uri))
            } catch (e: kotlinx.coroutines.CancellationException) {
                State.Idle
            } catch (e: Throwable) {
                State.Failed(e.message ?: "Could not read this PDF")
            }
        }
    }

    fun cancel() {
        job?.cancel()
        _state.value = State.Idle
    }

    fun acknowledge() {
        if (_state.value !is State.Running) _state.value = State.Idle
    }

    private suspend fun import(uri: Uri): Long = withContext(Dispatchers.IO) {
        PDFBoxResourceLoader.init(context.applicationContext)
        val name = displayName(uri)
        val work = File(context.cacheDir, "pdf_import").apply { mkdirs() }
        val pdfFile = File(work, "source.pdf")
        val textFile = File(work, "pages.txt")
        var writer: DocumentRepository.ChunkWriter? = null
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                pdfFile.outputStream().use { input.copyTo(it, 256 * 1024) }
            } ?: throw IOException("Cannot open the selected file")

            val edgeCounts = HashMap<String, Int>()
            var pageCount: Int
            var title: String? = null
            var author: String? = null
            var totalChars = 0L

            PDDocument.load(pdfFile, MemoryUsageSetting.setupTempFileOnly()).use { pdf ->
                pageCount = pdf.numberOfPages
                title = pdf.documentInformation?.title?.takeIf { it.isNotBlank() && !it.endsWith(".pdf", true) }
                author = pdf.documentInformation?.author?.takeIf { it.isNotBlank() }
                val stripper = PDFTextStripper().apply {
                    sortByPosition = true
                    paragraphStart = "\n"
                    lineSeparator = "\n"
                }
                textFile.bufferedWriter().use { out ->
                    for (p in 1..pageCount) {
                        coroutineContext.ensureActive()
                        _state.value = State.Running(name, p, pageCount, "Extracting")
                        stripper.startPage = p
                        stripper.endPage = p
                        val pageText = stripper.getText(pdf).orEmpty()
                        totalChars += pageText.count { it.isLetterOrDigit() }
                        for (sig in PdfTextCleaner.edgeSignatures(pageText)) {
                            edgeCounts[sig] = (edgeCounts[sig] ?: 0) + 1
                        }
                        out.write(pageText.replace(PAGE_BREAK, ' '))
                        out.write(PAGE_BREAK.toString())
                    }
                }
            }
            pdfFile.delete()
            if (totalChars < 20) throw ImageOnlyPdfException()

            val repeated = PdfTextCleaner.repeatedSignatures(edgeCounts, pageCount)
            val w = repo.beginImport(
                title = title ?: name.removeSuffix(".pdf").removeSuffix(".PDF"),
                authorOrDomain = author ?: name,
                sourceType = SourceType.PDF,
                sourceUrlOrPath = name,
                coverSeed = name
            )
            writer = w
            var carry = ""
            textFile.bufferedReader().use { reader ->
                val page = StringBuilder()
                var pageIndex = 0
                while (true) {
                    val c = reader.read()
                    if (c == -1) break
                    if (c.toChar() != PAGE_BREAK) { page.append(c.toChar()); continue }
                    pageIndex++
                    coroutineContext.ensureActive()
                    _state.value = State.Running(name, pageIndex, pageCount, "Preparing")
                    val paragraphs = PdfTextCleaner.toParagraphs(PdfTextCleaner.cleanPage(page.toString(), repeated))
                    page.setLength(0)
                    for ((i, para) in paragraphs.withIndex()) {
                        val joined = if (i == 0 && carry.isNotEmpty()) "$carry $para" else para
                        if (i == 0) carry = ""
                        if (i == paragraphs.lastIndex && PdfTextCleaner.continuesOnNextPage(joined) && joined.length < 4000) {
                            carry = joined // sentence runs onto the next page
                        } else {
                            w.addParagraph(joined)
                        }
                    }
                }
            }
            if (carry.isNotEmpty()) w.addParagraph(carry)
            val chunks = w.finish(pageCount)
            if (chunks == 0) throw ImageOnlyPdfException()
            w.documentId
        } catch (e: Throwable) {
            writer?.let { withContext(NonCancellable) { repo.deleteDocument(it.documentId) } }
            throw e
        } finally {
            pdfFile.delete()
            textFile.delete()
        }
    }

    private fun displayName(uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) return c.getString(0) ?: "Document.pdf"
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "Document.pdf"
    }

    companion object { private const val PAGE_BREAK = '\u000C' }
}
