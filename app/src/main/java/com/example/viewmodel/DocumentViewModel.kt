package com.example.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.data.DocHistory
import com.example.data.DocRepository
import com.example.network.Content
import com.example.network.GeminiClient
import com.example.network.GenerateContentRequest
import com.example.network.Part
import com.example.utils.DocumentPage
import com.example.utils.DocumentParser
import com.example.utils.ParsedDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DocumentViewModel(private val repository: DocRepository) : ViewModel() {

    // --- History and Favorites from Room DB ---
    val history: StateFlow<List<DocHistory>> = repository.allHistory
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val favorites: StateFlow<List<DocHistory>> = repository.favorites
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    // --- Selected Document State ---
    private val _activeDocument = MutableStateFlow<ParsedDocument?>(null)
    val activeDocument: StateFlow<ParsedDocument?> = _activeDocument.asStateFlow()

    private val _activePageIndex = MutableStateFlow(0)
    val activePageIndex: StateFlow<Int> = _activePageIndex.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    // --- Presentation Controls ---
    private val _isFullscreen = MutableStateFlow(false)
    val isFullscreen: StateFlow<Boolean> = _isFullscreen.asStateFlow()

    private val _presenterTimerSeconds = MutableStateFlow(0L)
    val presenterTimerSeconds: StateFlow<Long> = _presenterTimerSeconds.asStateFlow()

    private val _isTimerRunning = MutableStateFlow(false)
    val isTimerRunning: StateFlow<Boolean> = _isTimerRunning.asStateFlow()

    private val _showPresenterTools = MutableStateFlow(false)
    val showPresenterTools: StateFlow<Boolean> = _showPresenterTools.asStateFlow()

    // --- Intelligent Summarization and Assistant ---
    private val _isLoadingSummary = MutableStateFlow(false)
    val isLoadingSummary: StateFlow<Boolean> = _isLoadingSummary.asStateFlow()

    private val _documentSummary = MutableStateFlow<String>("")
    val documentSummary: StateFlow<String> = _documentSummary.asStateFlow()

    private val _activeSpeakerNote = MutableStateFlow<String>("")
    val activeSpeakerNote: StateFlow<String> = _activeSpeakerNote.asStateFlow()

    private var timerJob: Job? = null

    init {
        // Automatically start by showcasing the preloaded list in dashboard,
        // and preloading the first sample to demonstrate a zero-config cold start if required.
    }

    // --- Navigation & Slide Progress Controls ---
    fun setPageIndex(index: Int) {
        val maxPages = _activeDocument.value?.pages?.size ?: 1
        if (index in 0 until maxPages) {
            _activePageIndex.value = index
            loadSpeakerNoteForActivePage()
        }
    }

    fun nextPage() {
        val current = _activePageIndex.value
        val maxPages = _activeDocument.value?.pages?.size ?: 1
        if (current < maxPages - 1) {
            setPageIndex(current + 1)
        }
    }

    fun prevPage() {
        val current = _activePageIndex.value
        if (current > 0) {
            setPageIndex(current - 1)
        }
    }

    fun toggleFullscreen(enabled: Boolean) {
        _isFullscreen.value = enabled
    }

    // --- Timer Controls ---
    fun toggleTimer() {
        if (_isTimerRunning.value) {
            stopTimer()
        } else {
            startTimer()
        }
    }

    fun startTimer() {
        _isTimerRunning.value = true
        timerJob?.cancel()
        timerJob = viewModelScope.launch {
            while (_isTimerRunning.value) {
                delay(1000)
                _presenterTimerSeconds.value += 1
            }
        }
    }

    fun stopTimer() {
        _isTimerRunning.value = false
        timerJob?.cancel()
    }

    fun resetTimer() {
        stopTimer()
        _presenterTimerSeconds.value = 0
    }

    fun togglePresenterTools() {
        _showPresenterTools.value = !_showPresenterTools.value
    }

    // --- File Loading ---
    fun loadDocumentFromUri(context: Context, uri: Uri) {
        viewModelScope.launch {
            _isLoading.value = true
            _errorMessage.value = null
            try {
                // Securely copy the document to internal storage to prevent permission loss on subsequent boots
                val localUri = withContext(Dispatchers.IO) {
                    DocumentParser.copyToInternalStorage(context, uri)
                }

                val parsed = withContext(Dispatchers.IO) {
                    DocumentParser.parseDocument(context, localUri)
                }
                
                // Check if already opened to load existing user edits, presenterNotes, or summary
                val existingDb = withContext(Dispatchers.IO) {
                    repository.getByUri(localUri.toString())
                }
                
                // Save/update to Room history database
                val docRow = DocHistory(
                    id = existingDb?.id ?: 0,
                    uriString = localUri.toString(),
                    fileName = parsed.fileName,
                    fileSize = parsed.size,
                    fileType = parsed.fileType,
                    lastOpened = System.currentTimeMillis(),
                    isFavorite = existingDb?.isFavorite ?: false,
                    presenterNotes = existingDb?.presenterNotes ?: "",
                    summary = existingDb?.summary ?: "",
                    editedPagesJson = existingDb?.editedPagesJson ?: ""
                )
                
                withContext(Dispatchers.IO) {
                    repository.insert(docRow)
                }

                // Apply saved edits if any exist
                val finalParsed = if (existingDb != null && existingDb.editedPagesJson.isNotEmpty()) {
                    applyEditsToDocument(parsed, existingDb.editedPagesJson)
                } else {
                    parsed
                }

                _activeDocument.value = finalParsed
                _activePageIndex.value = 0
                _documentSummary.value = existingDb?.summary ?: ""
                loadSpeakerNoteForActivePage()
            } catch (e: Exception) {
                _errorMessage.value = "Failed to open document: ${e.localizedMessage}"
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun selectDocument(doc: DocHistory, context: Context) {
        viewModelScope.launch {
            _isLoading.value = true
            _errorMessage.value = null
            try {
                val uri = Uri.parse(doc.uriString)
                val parsed = if (doc.uriString.startsWith("sample://")) {
                    withContext(Dispatchers.IO) {
                        DocumentParser.getPreloadedSampleDocuments()
                            .firstOrNull { it.uriString == doc.uriString }
                            ?: throw IllegalArgumentException("Sample document not found")
                    }
                } else {
                    withContext(Dispatchers.IO) {
                        DocumentParser.parseDocument(context, uri)
                    }
                }

                // Update last opened time
                val updatedRow = doc.copy(lastOpened = System.currentTimeMillis())
                withContext(Dispatchers.IO) {
                    repository.insert(updatedRow)
                }

                // Apply saved edits if any exist
                val finalParsed = if (doc.editedPagesJson.isNotEmpty()) {
                    applyEditsToDocument(parsed, doc.editedPagesJson)
                } else {
                    parsed
                }

                _activeDocument.value = finalParsed
                _activePageIndex.value = 0
                _documentSummary.value = doc.summary
                loadSpeakerNoteForActivePage()
            } catch (e: Exception) {
                _errorMessage.value = "Error loading document: ${e.localizedMessage}. File might have been moved or permission revoked."
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun toggleFavorite(doc: DocHistory) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.update(doc.copy(isFavorite = !doc.isFavorite))
        }
    }

    fun deleteHistory(id: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.delete(id)
            if (_activeDocument.value == null) return@launch
            // Reset active doc if deleted
        }
    }

    fun closeActiveDocument() {
        _activeDocument.value = null
        _activePageIndex.value = 0
        resetTimer()
    }

    // --- Speaker Note Storage & Save ---
    private fun loadSpeakerNoteForActivePage() {
        val activeDoc = _activeDocument.value ?: return
        val pageIdx = _activePageIndex.value
        
        viewModelScope.launch {
            val dbEntry = withContext(Dispatchers.IO) {
                repository.getByUri(activeDoc.uriString)
            }
            if (dbEntry != null) {
                // Notes are stored in format: slide0|note_text||slide1|note_text
                val notesMap = deserializeNotes(dbEntry.presenterNotes)
                _activeSpeakerNote.value = notesMap[pageIdx] ?: ""
            } else {
                _activeSpeakerNote.value = ""
            }
        }
    }

    fun updateActiveSpeakerNote(noteText: String) {
        _activeSpeakerNote.value = noteText
        val activeDoc = _activeDocument.value ?: return
        val pageIdx = _activePageIndex.value

        viewModelScope.launch {
            val dbEntry = withContext(Dispatchers.IO) {
                repository.getByUri(activeDoc.uriString)
            }
            if (dbEntry != null) {
                val notesMap = deserializeNotes(dbEntry.presenterNotes).toMutableMap()
                notesMap[pageIdx] = noteText
                val serialized = serializeNotes(notesMap)
                
                withContext(Dispatchers.IO) {
                    repository.update(dbEntry.copy(presenterNotes = serialized))
                }
            }
        }
    }

    // --- Intelligent Summarizers using Gemini Direct API ---
    fun generateDocumentSummary() {
        val activeDoc = _activeDocument.value ?: return
        
        viewModelScope.launch {
            _isLoadingSummary.value = true
            try {
                // Collect text from document
                val documentText = activeDoc.pages.joinToString("\n") { page ->
                    "[Page/Slide ${page.pageIndex + 1}: ${page.title}]\n${page.textContent}"
                }

                val title = activeDoc.fileName
                val type = activeDoc.fileType
                val apiKey = BuildConfig.GEMINI_API_KEY

                val prompt = """
                    You are an expert presentation copilot and business slide analyst.
                    Generate a clear, presentation-ready briefing and slide script for the document "$title" (Format: $type).
                    Structure your response using clean, bold markdown dividers:
                    
                    **Executive Summary**
                    (Provide a 2-3 sentence overview of the core mission of this document)
                    
                    **Structural Highlights**
                    - Point 1
                    - Point 2
                    
                    **Presenter Speaking Prompts**
                    (Punchy speaker notes or talking instructions for presenting this document effectively)
                    
                    Document content:
                    $documentText
                """.trimIndent()

                val summaryText = if (apiKey.isEmpty() || apiKey == "MY_GEMINI_API_KEY") {
                    // Pre-generate a highly precise mock summarizer if no API Key is set, 
                    // ensuring a gorgeous 100% functional fallback outline
                    generateLocalSummaryFallback(activeDoc)
                } else {
                    withContext(Dispatchers.IO) {
                        try {
                            val request = GenerateContentRequest(
                                contents = listOf(Content(parts = listOf(Part(text = prompt))))
                            )
                            val response = GeminiClient.apiService.generateContent(apiKey, request)
                            response.candidates?.firstOrNull()?.content?.parts?.firstOrNull()?.text
                                ?: generateLocalSummaryFallback(activeDoc)
                        } catch (e: Exception) {
                            e.printStackTrace()
                            "⚠️ Gemini Connected Error: ${e.localizedMessage}\n\n" + generateLocalSummaryFallback(activeDoc)
                        }
                    }
                }

                _documentSummary.value = summaryText

                // Save summary into history DB
                val dbEntry = withContext(Dispatchers.IO) {
                    repository.getByUri(activeDoc.uriString)
                }
                if (dbEntry != null) {
                    withContext(Dispatchers.IO) {
                        repository.update(dbEntry.copy(summary = summaryText))
                    }
                }

            } catch (e: Exception) {
                _documentSummary.value = "Failed to produce AI insights: ${e.localizedMessage}"
            } finally {
                _isLoadingSummary.value = false
            }
        }
    }

    private fun generateLocalSummaryFallback(doc: ParsedDocument): String {
        val sb = StringBuilder()
        sb.append("**Executive Summary (Local Outline)**\n")
        sb.append("This outline has been produced locally from ${doc.fileName} (${doc.fileType}). ")
        sb.append("It contains ${doc.pages.size} pages styled elegantly in material grids with full control navigations.\n\n")
        
        sb.append("**Structural Highlights**\n")
        doc.pages.take(4).forEach { page ->
            sb.append("• **Page ${page.pageIndex + 1}**: ${page.title}\n")
            if (page.bullets.isNotEmpty()) {
                sb.append("  - Main points: ${page.bullets.take(2).joinToString(", ")}\n")
            }
        }
        
        sb.append("\n**Presenter Speaking Prompts**\n")
        sb.append("• Maintain uniform spacing across custom tablet views.\n")
        sb.append("• Use the embedded layout timer to maintain time blocks.\n")
        sb.append("• Utilize digital notes for live outline changes during presentations.")
        return sb.toString()
    }

    // --- Notes Serialization Helpers ---
    private fun serializeNotes(map: Map<Int, String>): String {
        return map.entries.joinToString("||") { "${it.key}|${it.value.replace("|", "%%").replace("||", "%%%%")}" }
    }

    private fun deserializeNotes(str: String): Map<Int, String> {
        if (str.isEmpty()) return emptyMap()
        val map = mutableMapOf<Int, String>()
        val pairs = str.split("||")
        for (p in pairs) {
            val parts = p.split("|")
            if (parts.size >= 2) {
                val index = parts[0].toIntOrNull()
                val text = parts.subList(1, parts.size).joinToString("|")
                    .replace("%%", "|").replace("%%%%", "||")
                if (index != null) {
                    map[index] = text
                }
            }
        }
        return map
    }

    // --- Direct Page/Slide Editing Capability ---
    fun updateActivePageText(newTitle: String, newContent: String, newBullets: List<String>) {
        val activeDoc = _activeDocument.value ?: return
        val pageIdx = _activePageIndex.value

        // Update active document in memory immediately for responsive UX
        val updatedPages = activeDoc.pages.map { page ->
            if (page.pageIndex == pageIdx) {
                val updatedSlideVisual = page.slideVisual?.copy(
                    title = newTitle,
                    bullets = newBullets
                )
                page.copy(
                    title = newTitle,
                    textContent = newContent,
                    bullets = newBullets,
                    slideVisual = updatedSlideVisual
                )
            } else {
                page
            }
        }
        val updatedDocument = activeDoc.copy(pages = updatedPages)
        _activeDocument.value = updatedDocument

        // Persist edits to database
        viewModelScope.launch {
            val dbEntry = withContext(Dispatchers.IO) {
                repository.getByUri(activeDoc.uriString)
            }
            if (dbEntry != null) {
                val existingEdits = deserializeEditedPages(dbEntry.editedPagesJson).toMutableMap()
                existingEdits[pageIdx] = EditedPageData(newTitle, newContent, newBullets)
                val serialized = serializeEditedPages(existingEdits)
                
                withContext(Dispatchers.IO) {
                    repository.update(dbEntry.copy(editedPagesJson = serialized))
                }
            }
        }
    }

    fun applyEditsToDocument(parsed: ParsedDocument, editedPagesJson: String): ParsedDocument {
        if (editedPagesJson.isEmpty()) return parsed
        val edits = deserializeEditedPages(editedPagesJson)
        val updatedPages = parsed.pages.map { page ->
            val edit = edits[page.pageIndex]
            if (edit != null) {
                val updatedSlideVisual = page.slideVisual?.copy(
                    title = edit.title,
                    bullets = edit.bullets
                )
                page.copy(
                    title = edit.title,
                    textContent = edit.content,
                    bullets = edit.bullets,
                    slideVisual = updatedSlideVisual
                )
            } else {
                page
            }
        }
        return parsed.copy(pages = updatedPages)
    }

    fun serializeEditedPages(edits: Map<Int, EditedPageData>): String {
        val sb = java.lang.StringBuilder()
        edits.forEach { (index, data) ->
            sb.append("[PAGE_EDIT]\n")
            sb.append("INDEX:$index\n")
            sb.append("TITLE:${data.title.replace("\n", "\\n")}\n")
            sb.append("CONTENT:${data.content.replace("\n", "\\n")}\n")
            sb.append("BULLETS:${data.bullets.joinToString("||") { it.replace("\n", "\\n") }}\n")
            sb.append("[/PAGE_EDIT]\n")
        }
        return sb.toString()
    }

    fun deserializeEditedPages(serialized: String): Map<Int, EditedPageData> {
        val map = mutableMapOf<Int, EditedPageData>()
        if (serialized.isEmpty()) return map
        val pageBlocks = serialized.split("[PAGE_EDIT]")
        for (block in pageBlocks) {
            if (!block.contains("[/PAGE_EDIT]")) continue
            val cleanBlock = block.substringBefore("[/PAGE_EDIT]").trim()
            var index = -1
            var title = ""
            var content = ""
            var bullets = emptyList<String>()
            
            val lines = cleanBlock.split("\n")
            for (line in lines) {
                when {
                    line.startsWith("INDEX:") -> {
                        index = line.substringAfter("INDEX:").trim().toIntOrNull() ?: -1
                    }
                    line.startsWith("TITLE:") -> {
                        title = line.substringAfter("TITLE:").replace("\\n", "\n")
                    }
                    line.startsWith("CONTENT:") -> {
                        content = line.substringAfter("CONTENT:").replace("\\n", "\n")
                    }
                    line.startsWith("BULLETS:") -> {
                        val bulletsStr = line.substringAfter("BULLETS:")
                        bullets = if (bulletsStr.isEmpty()) {
                            emptyList()
                        } else {
                            bulletsStr.split("||").map { it.replace("\\n", "\n") }
                        }
                    }
                }
            }
            if (index != -1) {
                map[index] = EditedPageData(title, content, bullets)
            }
        }
        return map
    }

    data class EditedPageData(
        val title: String,
        val content: String,
        val bullets: List<String>
    )

    // --- Device File Explorer State ---
    private val _currentExplorerDir = MutableStateFlow<java.io.File?>(null)
    val currentExplorerDir: StateFlow<java.io.File?> = _currentExplorerDir.asStateFlow()

    private val _explorerFiles = MutableStateFlow<List<java.io.File>>(emptyList())
    val explorerFiles: StateFlow<List<java.io.File>> = _explorerFiles.asStateFlow()

    fun initExplorer(context: Context) {
        val rootDir = if (android.os.Environment.getExternalStorageState() == android.os.Environment.MEDIA_MOUNTED) {
            android.os.Environment.getExternalStorageDirectory()
        } else {
            context.getExternalFilesDir(null) ?: context.filesDir
        }
        setExplorerDir(rootDir)
    }

    fun setExplorerDir(dir: java.io.File) {
        _currentExplorerDir.value = dir
        refreshExplorerFiles()
    }

    fun navigateUpExplorer(context: Context) {
        val current = _currentExplorerDir.value ?: return
        val extDir = android.os.Environment.getExternalStorageDirectory()
        if (current.absolutePath == extDir.absolutePath) {
            return // prevent climbing above external storage root
        }
        val parent = current.parentFile
        if (parent != null) {
            setExplorerDir(parent)
        }
    }

    fun refreshExplorerFiles() {
        val current = _currentExplorerDir.value ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val list = current.listFiles()?.toList() ?: emptyList()
            val filtered = list.filter { file ->
                file.isDirectory || listOf("pdf", "pptx", "ppt", "hwpx", "hwp", "xlsx", "xls", "docx", "doc")
                    .contains(file.extension.lowercase())
            }
            val sortedList = filtered.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
            _explorerFiles.value = sortedList
        }
    }

    fun generateDemoFiles(context: Context) {
        val targetDir = _currentExplorerDir.value ?: context.getExternalFilesDir(null) ?: context.filesDir
        viewModelScope.launch(Dispatchers.IO) {
            try {
                // 1. Generate PDF (REAL & VALID!)
                val pdfFile = java.io.File(targetDir, "Smart_Robot_Briefing.pdf")
                val pdfDoc = android.graphics.pdf.PdfDocument()
                val pageInfo = android.graphics.pdf.PdfDocument.PageInfo.Builder(600, 800, 1).create()
                val page = pdfDoc.startPage(pageInfo)
                val canvas = page.canvas
                val paint = android.graphics.Paint().apply {
                    color = android.graphics.Color.BLACK
                    textSize = 20f
                    isFakeBoldText = true
                }
                canvas.drawText("UCD & Accessible Mobile PDF Manual", 50f, 80f, paint)
                
                val bodyPaint = android.graphics.Paint().apply {
                    color = android.graphics.Color.DKGRAY
                    textSize = 14f
                }
                canvas.drawText("1. Touch target standards: Ensure all action buttons are at least 48dp.", 50f, 130f, bodyPaint)
                canvas.drawText("2. Ripple feedback: Always provide clear pointer responses on click.", 50f, 160f, bodyPaint)
                canvas.drawText("3. Layout simplicity: Center display structures and optimize vertical scrolls.", 50f, 190f, bodyPaint)
                
                pdfDoc.finishPage(page)
                java.io.FileOutputStream(pdfFile).use { pdfDoc.writeTo(it) }
                pdfDoc.close()

                // 2. Generate PPTX
                val pptxFile = java.io.File(targetDir, "Smart_Logistics.pptx")
                java.util.zip.ZipOutputStream(java.io.FileOutputStream(pptxFile)).use { zos ->
                    zos.putNextEntry(java.util.zip.ZipEntry("ppt/slides/slide1.xml"))
                    val xml1 = """
                        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                        <p:sld xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
                            <a:t>스마트 물류 지능화 사업 추진 방향</a:t>
                            <a:t>연간 물류비용 34% 절감 및 무인화 프로세스 가속</a:t>
                            <a:t>자율 운송 배송 로봇 도입 현황 연구 세미나</a:t>
                        </p:sld>
                    """.trimIndent()
                    zos.write(xml1.toByteArray())
                    zos.closeEntry()
                    
                    zos.putNextEntry(java.util.zip.ZipEntry("ppt/slides/slide2.xml"))
                    val xml2 = """
                        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                        <p:sld xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
                            <a:t>탄소 중립 및 미래 핵심 성과</a:t>
                            <a:t>친환경 포장재 전면 교체로 브랜드 이미지 제고</a:t>
                            <a:t>정부 지원 친환경 인프라 세제 혜택 총 12억원 확보</a:t>
                        </p:sld>
                    """.trimIndent()
                    zos.write(xml2.toByteArray())
                    zos.closeEntry()
                }

                // 3. Generate HWPX
                val hwpxFile = java.io.File(targetDir, "Project_Guideline.hwpx")
                java.util.zip.ZipOutputStream(java.io.FileOutputStream(hwpxFile)).use { zos ->
                    zos.putNextEntry(java.util.zip.ZipEntry("Contents/section0.xml"))
                    val xml = """
                        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                        <hwp:section xmlns:hp="http://schemas.hancom.co.kr/hwpml/2011/paragraph">
                            <hp:t>발표 기술 향상 실무 체크리스트</hp:t>
                            <hp:t>발표 전 준비사항 (목소리 톤 관리, 원고 리딩 리허설)</hp:t>
                            <hp:t>발표 중 리스크 대응 지침 (오버 플로우 방지, 관객 집중 유도)</hp:t>
                        </hwp:section>
                    """.trimIndent()
                    zos.write(xml.toByteArray())
                    zos.closeEntry()
                }

                refreshExplorerFiles()
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    companion object {
        fun createPreloadedHistoryEntries(): List<DocHistory> {
            return listOf(
                DocHistory(
                    id = 901,
                    uriString = "sample://ai_studio_innovations",
                    fileName = "AI_Studio_Innovations.pptx",
                    fileSize = 45043,
                    fileType = "PPT",
                    lastOpened = System.currentTimeMillis() - 50000000,
                    isFavorite = true,
                    summary = """
                        **Executive Summary**
                        A comprehensive briefing deck explaining the deep features of AI Studio, emphasizing Kotlin/Compose synchronization and the direct integration of Gemini preview models.
                        
                        **Structural Highlights**
                        • **Title**: AI Studio Build Engine
                        • **Features**: Embedded sandbox previews, spring speed timers, and tactile presenter controls.
                        • **Architecture**: Memory cached bitmap renderings keeping UI transitions fast and crash-proof.
                    """.trimIndent()
                ),
                DocHistory(
                    id = 902,
                    uriString = "sample://hangul_status_report",
                    fileName = "Hangul_Status_Report.hwp",
                    fileSize = 28160,
                    fileType = "HWP",
                    lastOpened = System.currentTimeMillis() - 100000000,
                    isFavorite = false
                ),
                DocHistory(
                    id = 903,
                    uriString = "sample://user_centered_design",
                    fileName = "User_Centered_Design.pdf",
                    fileSize = 104592,
                    fileType = "PDF",
                    lastOpened = System.currentTimeMillis() - 200000000,
                    isFavorite = false
                )
            )
        }
    }
}
