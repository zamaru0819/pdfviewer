package com.example

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.room.Room
import com.example.data.DocDatabase
import com.example.data.DocHistory
import com.example.data.DocRepository
import com.example.ui.theme.MyApplicationTheme
import com.example.utils.DocumentPage
import com.example.utils.DocumentParser
import com.example.utils.ParsedDocument
import com.example.viewmodel.DocumentViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private lateinit var database: DocDatabase
    private lateinit var repository: DocRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        database = Room.databaseBuilder(
            applicationContext,
            DocDatabase::class.java, "ppthwp_viewer_db"
        )
        .fallbackToDestructiveMigration()
        .build()

        repository = DocRepository(database.docHistoryDao)

        lifecycleScope.launch {
            try {
                val existingHistory = withContext(Dispatchers.IO) {
                    database.docHistoryDao.getAllHistory().first()
                }
                if (existingHistory.isEmpty()) {
                    withContext(Dispatchers.IO) {
                        DocumentViewModel.createPreloadedHistoryEntries().forEach {
                            database.docHistoryDao.insert(it)
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        val viewModel: DocumentViewModel by viewModels {
            ViewModelFactory(repository)
        }

        intent?.let { handleIntent(it, viewModel) }

        setContent {
            MyApplicationTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    DocumentViewerApp(viewModel)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val viewModel: DocumentViewModel by viewModels {
            ViewModelFactory(repository)
        }
        handleIntent(intent, viewModel)
    }

    private fun handleIntent(intent: Intent, viewModel: DocumentViewModel) {
        val action = intent.action
        val uri: Uri? = intent.data
        if ((Intent.ACTION_VIEW == action || Intent.ACTION_EDIT == action) && uri != null) {
            viewModel.loadDocumentFromUri(applicationContext, uri)
        }
    }
}

class ViewModelFactory(private val repository: DocRepository) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(DocumentViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return DocumentViewModel(repository) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}

@Composable
fun DocumentViewerApp(viewModel: DocumentViewModel) {
    val context = LocalContext.current
    val activeDoc by viewModel.activeDocument.collectAsStateWithLifecycle()
    val activePageIdx by viewModel.activePageIndex.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri ->
            if (uri != null) {
                viewModel.loadDocumentFromUri(context, uri)
            }
        }
    )

    LaunchedEffect(errorMessage) {
        errorMessage?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
        }
    }

    val focusManager = LocalFocusManager.current

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(onTap = {
                    focusManager.clearFocus()
                })
            }
    ) {
        if (activeDoc == null) {
            DashboardScreen(
                viewModel = viewModel,
                onImportClicked = {
                    filePickerLauncher.launch(
                        arrayOf(
                            "application/pdf",
                            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                            "application/vnd.ms-powerpoint",
                            "application/x-hwp",
                            "application/haansofthwp"
                        )
                    )
                }
            )
        } else {
            ViewerScreen(
                viewModel = viewModel,
                document = activeDoc!!,
                activePageIndex = activePageIdx
            )
        }

        if (isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.5f))
                    .clickable(enabled = false) {},
                contentAlignment = Alignment.Center
            ) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(16.dp),
                    elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "Analyzing Document...",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 16.sp
                        )
                        Text(
                            text = "Parsing layout structure & indexing pages",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun DashboardScreen(
    viewModel: DocumentViewModel,
    onImportClicked: () -> Unit
) {
    val history by viewModel.history.collectAsStateWithLifecycle()
    val favorites by viewModel.favorites.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var selectedTab by remember { mutableStateOf(0) } // 0 = Recent, 1 = Bookmarks

    Scaffold(
        floatingActionButton = {
            FloatingActionButton(
                onClick = onImportClicked,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier
                    .padding(16.dp)
                    .testTag("import_file_fab"),
                shape = RoundedCornerShape(16.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Import Document")
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Import File", fontWeight = FontWeight.Bold)
                }
            }
        },
        contentWindowInsets = WindowInsets.safeDrawing
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.05f),
                            MaterialTheme.colorScheme.background
                        )
                    )
                )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "DocCopilot",
                            fontSize = 28.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.primary,
                            letterSpacing = (-0.5).sp
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f))
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "✦ AI",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    Text(
                        text = "Seamlessly present PPTX, HWP & PDF files",
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                IconButton(
                    onClick = {
                        Toast.makeText(
                            context,
                            "File compatibility: PowerPoint (pptx/ppt), Hangul Word (hwp/hwpx), and PDFs.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                ) {
                    Icon(
                        Icons.Default.Info,
                        contentDescription = "Info",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }



            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                    .padding(2.dp)
            ) {
                TabButton(
                    title = "Recent Files",
                    isSelected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    modifier = Modifier.weight(1f)
                )
                TabButton(
                    title = "Favorites",
                    isSelected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    modifier = Modifier.weight(1f)
                )
                TabButton(
                    title = "Device Files",
                    isSelected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    modifier = Modifier.weight(1f)
                )
            }

            if (selectedTab == 2) {
                DeviceFileExplorer(
                    viewModel = viewModel,
                    modifier = Modifier.weight(1f)
                )
            } else {
                val currentList = if (selectedTab == 0) history else favorites

                if (currentList.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = if (selectedTab == 0) Icons.Default.Refresh else Icons.Default.Star,
                                contentDescription = "Empty list",
                                modifier = Modifier.size(64.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            Text(
                                text = if (selectedTab == 0) "No Documents Opened" else "No Bookmarks Saved",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = if (selectedTab == 0) "Import documents using the FAB or tap a demo deck to start presenting."
                                else "Mark documents as favorite in the viewer to inspect them here instantly.",
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                modifier = Modifier
                                    .padding(horizontal = 32.dp)
                                    .padding(top = 6.dp)
                                    .fillMaxWidth()
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 96.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        items(currentList, key = { it.id }) { docItem ->
                            HistoryRowItem(
                                docItem = docItem,
                                onClicked = { viewModel.selectDocument(docItem, context) },
                                onFavoriteToggled = { viewModel.toggleFavorite(docItem) },
                                onDeleteClicked = { viewModel.deleteHistory(docItem.id) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SampleDocumentCard(
    sampleDoc: ParsedDocument,
    onClicked: () -> Unit
) {
    val typeAccentColor = when (sampleDoc.fileType) {
        "PPT" -> Color(0xFFDC2626)
        "HWP" -> Color(0xFF2563EB)
        else -> Color(0xFF16A34A)
    }

    Card(
        onClick = onClicked,
        modifier = Modifier
            .width(260.dp)
            .height(130.dp),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(6.dp)
                    .background(typeAccentColor)
                    .align(Alignment.CenterStart)
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 18.dp, top = 16.dp, end = 16.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(typeAccentColor.copy(alpha = 0.15f))
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = sampleDoc.fileType,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = typeAccentColor
                            )
                        }

                        Text(
                            text = "${"%.1f".format(sampleDoc.size / 1024f)} KB",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Text(
                        text = sampleDoc.fileName,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 8.dp)
                    )

                    Text(
                        text = "Includes ${sampleDoc.pages.size} page previews",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Open Demo",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = typeAccentColor
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        Icons.Default.ArrowBack,
                        contentDescription = "Open",
                        tint = typeAccentColor,
                        modifier = Modifier
                            .size(14.dp)
                            .graphicsLayer(rotationZ = 180f)
                    )
                }
            }
        }
    }
}

@Composable
fun TabButton(
    title: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val containerColor = if (isSelected) MaterialTheme.colorScheme.surface else Color.Transparent
    val contentColor = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant

    Box(
        modifier = modifier
            .padding(2.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(containerColor)
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = title,
            fontSize = 14.sp,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
            color = contentColor
        )
    }
}

@Composable
fun HistoryRowItem(
    docItem: DocHistory,
    onClicked: () -> Unit,
    onFavoriteToggled: () -> Unit,
    onDeleteClicked: () -> Unit
) {
    val typeAccentColor = when (docItem.fileType) {
        "PPT" -> Color(0xFFDC2626)
        "HWP" -> Color(0xFF2563EB)
        else -> Color(0xFF16A34A)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("history_item_${docItem.id}"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        onClick = onClicked
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(typeAccentColor.copy(alpha = 0.1f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = docItem.fileType,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = typeAccentColor
                )
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = docItem.fileName,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(top = 2.dp)
                ) {
                    Text(
                        text = "${"%.1f".format(docItem.fileSize / 1024f)} KB",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    
                    if (docItem.summary.isNotEmpty()) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(Color(0xFFFAF5FF))
                                .border(0.5.dp, Color(0xFFE9D5FF), RoundedCornerShape(4.dp))
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                        ) {
                            Text(
                                text = "✦ Summary Saved",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF7E22CE)
                            )
                        }
                    }
                }
            }

            IconButton(onClick = onFavoriteToggled) {
                Icon(
                    imageVector = if (docItem.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    contentDescription = "Favorite",
                    tint = if (docItem.isFavorite) Color(0xFFEF4444) else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                )
            }

            IconButton(onClick = onDeleteClicked) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = "Delete",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                )
            }
        }
    }
}

@Composable
fun ViewerScreen(
    viewModel: DocumentViewModel,
    document: ParsedDocument,
    activePageIndex: Int
) {
    val isFullscreen by viewModel.isFullscreen.collectAsStateWithLifecycle()
    val timerSeconds by viewModel.presenterTimerSeconds.collectAsStateWithLifecycle()
    val isTimerRunning by viewModel.isTimerRunning.collectAsStateWithLifecycle()
    val showPresenterTools by viewModel.showPresenterTools.collectAsStateWithLifecycle()
    
    val activePage = document.pages.getOrNull(activePageIndex)
        ?: DocumentPage(0, "End of Document content", "Done")
 
    if (isFullscreen) {
        FullscreenCanvas(
            viewModel = viewModel,
            document = document,
            activePage = activePage,
            pageIndex = activePageIndex,
            timerSeconds = timerSeconds,
            isTimerRunning = isTimerRunning
        )
    } else {
        Scaffold(
            topBar = {
                ViewerTopAppBar(
                    viewModel = viewModel,
                    fileName = document.fileName,
                    fileType = document.fileType,
                    uriString = document.uriString
                )
            },
            contentWindowInsets = WindowInsets.safeDrawing
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .background(Color(0xFFF1F5F9))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1.5f)
                            .fillMaxHeight()
                            .padding(16.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .shadow(4.dp, shape = RoundedCornerShape(16.dp))
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color.White),
                            contentAlignment = Alignment.Center
                        ) {
                            if (document.fileType == "PDF" && activePage.renderedBitmap != null) {
                                PDFRenderCanvas(bitmap = activePage.renderedBitmap)
                            } else {
                                StyledSlideCanvas(
                                    activePage = activePage,
                                    fileType = document.fileType,
                                    totalPageCount = document.pages.size,
                                    viewModel = viewModel
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = { viewModel.prevPage() },
                                enabled = activePageIndex > 0,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(if (activePageIndex > 0) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surface.copy(alpha = 0.5f))
                            ) {
                                Icon(Icons.Default.ArrowBack, contentDescription = "Prev Slide")
                            }

                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                shape = RoundedCornerShape(20.dp)
                            ) {
                                Text(
                                    text = "Slide ${activePageIndex + 1} of ${document.pages.size}",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                                )
                            }

                            IconButton(
                                onClick = { viewModel.nextPage() },
                                enabled = activePageIndex < document.pages.size - 1,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(if (activePageIndex < document.pages.size - 1) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surface.copy(alpha = 0.5f))
                            ) {
                                Icon(
                                    Icons.Default.ArrowBack,
                                    contentDescription = "Next Slide",
                                    modifier = Modifier.graphicsLayer(rotationZ = 180f)
                                )
                            }
                        }
                    }

                    AnimatedVisibility(
                        visible = showPresenterTools,
                        enter = slideInHorizontally(initialOffsetX = { it }) + fadeIn(),
                        exit = slideOutHorizontally(targetOffsetX = { it }) + fadeOut(),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    ) {
                        PresenterCompanionTools(
                            viewModel = viewModel,
                            document = document,
                            activePageIndex = activePageIndex
                        )
                    }
                }

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    shape = RoundedCornerShape(8.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                ) {
                    Column(modifier = Modifier.padding(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Navigation Thumbnails",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.clickable { viewModel.togglePresenterTools() }
                            ) {
                                Icon(
                                    imageVector = if (showPresenterTools) Icons.Default.Close else Icons.Default.Edit,
                                    contentDescription = "Presenter Notes",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(12.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (showPresenterTools) "Hide Notes" else "Presenter Tools",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }

                        LazyRow(
                            contentPadding = PaddingValues(top = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            items(document.pages) { pageItem ->
                                Box(
                                    modifier = Modifier
                                        .width(54.dp)
                                        .height(36.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .border(
                                            width = if (pageItem.pageIndex == activePageIndex) 2.dp else 1.dp,
                                            color = if (pageItem.pageIndex == activePageIndex) MaterialTheme.colorScheme.primary else Color.LightGray,
                                            shape = RoundedCornerShape(6.dp)
                                        )
                                        .background(
                                            if (pageItem.pageIndex == activePageIndex)
                                                MaterialTheme.colorScheme.primary.copy(alpha = 0.05f)
                                            else Color.White
                                        )
                                        .clickable { viewModel.setPageIndex(pageItem.pageIndex) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(
                                            text = "${pageItem.pageIndex + 1}",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            softWrap = false,
                                            color = if (pageItem.pageIndex == activePageIndex) MaterialTheme.colorScheme.primary else Color.DarkGray
                                        )
                                        Text(
                                            text = when (document.fileType) {
                                                "PDF" -> "PDF P."
                                                "PPT" -> "Slide"
                                                else -> "HWP P."
                                            },
                                            fontSize = 7.sp,
                                            maxLines = 1,
                                            softWrap = false,
                                            color = Color.LightGray
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ViewerTopAppBar(
    viewModel: DocumentViewModel,
    fileName: String,
    fileType: String,
    uriString: String
) {
    val history by viewModel.history.collectAsStateWithLifecycle()
    val isFavorite = history.firstOrNull { it.uriString == uriString }?.isFavorite == true

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(2.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(0.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .statusBarsPadding(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { viewModel.closeActiveDocument() }) {
                    Icon(Icons.Default.Close, contentDescription = "Back")
                }
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(
                                    when (fileType) {
                                        "PPT" -> Color(0xFFDC2626)
                                        "HWP" -> Color(0xFF2563EB)
                                        else -> Color(0xFF16A34A)
                                    }
                                )
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = fileType,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = fileName,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 240.dp)
                        )
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {

                IconButton(
                    onClick = {
                        val currentItem = history.firstOrNull { it.uriString == uriString }
                        if (currentItem != null) {
                            viewModel.toggleFavorite(currentItem)
                        }
                    }
                ) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        tint = if (isFavorite) Color(0xFFEF4444) else MaterialTheme.colorScheme.onSurfaceVariant,
                        contentDescription = "Bookmark"
                    )
                }

                Button(
                    onClick = {
                        viewModel.toggleFullscreen(true)
                        viewModel.startTimer()
                    },
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "Present Fullscreen",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Present", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
fun StyledSlideCanvas(
    activePage: DocumentPage,
    fileType: String,
    totalPageCount: Int,
    viewModel: DocumentViewModel
) {
    var localTitle by remember(activePage.pageIndex) { mutableStateOf(activePage.slideVisual?.title ?: activePage.title) }
    var localContent by remember(activePage.pageIndex) { mutableStateOf(activePage.textContent) }
    var localBullets by remember(activePage.pageIndex) { mutableStateOf(activePage.bullets) }

    if (fileType == "PPT" && activePage.slideVisual != null) {
        val slideThemeColor = Color(android.graphics.Color.parseColor(activePage.slideVisual.themeColorHex))
        
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "POWERPOINT PRESENTATION",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = slideThemeColor,
                    letterSpacing = 1.sp
                )
                
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(slideThemeColor)
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp)
            ) {
                BasicTextField(
                    value = localTitle,
                    onValueChange = { newValue ->
                        localTitle = newValue
                        viewModel.updateActivePageText(newValue, localContent, localBullets)
                    },
                    textStyle = TextStyle(
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Black,
                        color = Color(0xFF0F172A),
                        lineHeight = 32.sp
                    ),
                    modifier = Modifier.fillMaxWidth(),
                    decorationBox = { innerTextField ->
                        Box {
                            if (localTitle.isEmpty()) {
                                Text("Insert Title Here", fontSize = 24.sp, fontWeight = FontWeight.Black, color = Color.LightGray)
                            }
                            innerTextField()
                        }
                    }
                )
                
                Box(
                    modifier = Modifier
                        .padding(top = 10.dp, bottom = 16.dp)
                        .height(3.dp)
                        .width(64.dp)
                        .background(slideThemeColor)
                )

                if (localBullets.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        BasicTextField(
                            value = localContent,
                            onValueChange = { newValue ->
                                localContent = newValue
                                viewModel.updateActivePageText(localTitle, newValue, localBullets)
                            },
                            textStyle = TextStyle(
                                fontSize = 14.sp,
                                textAlign = TextAlign.Center,
                                color = Color.Gray,
                                lineHeight = 20.sp
                            ),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                            decorationBox = { innerTextField ->
                                Box(contentAlignment = Alignment.Center) {
                                    if (localContent.isEmpty()) {
                                        Text("Double-tap or tap to edit slide content", fontSize = 14.sp, color = Color.LightGray, textAlign = TextAlign.Center)
                                    }
                                    innerTextField()
                                }
                            }
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        localBullets.forEachIndexed { i, bullet ->
                            Row(
                                verticalAlignment = Alignment.Top,
                                modifier = Modifier.padding(vertical = 2.dp)
                            ) {
                                Text(
                                    text = "•",
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = slideThemeColor,
                                    modifier = Modifier.padding(end = 8.dp)
                                )
                                BasicTextField(
                                    value = bullet,
                                    onValueChange = { newValue ->
                                        val newList = localBullets.toMutableList()
                                        if (i < newList.size) {
                                            newList[i] = newValue
                                        }
                                        localBullets = newList
                                        viewModel.updateActivePageText(localTitle, localContent, newList)
                                    },
                                    textStyle = TextStyle(
                                        fontSize = 13.sp,
                                        color = Color(0xFF334155),
                                        lineHeight = 18.sp
                                    ),
                                    modifier = Modifier.fillMaxWidth(),
                                    decorationBox = { innerTextField ->
                                        Box {
                                            if (bullet.isEmpty()) {
                                                Text("bullet edit...", fontSize = 13.sp, color = Color.LightGray)
                                            }
                                            innerTextField()
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Slide ${activePage.pageIndex + 1} of $totalPageCount",
                    fontSize = 10.sp,
                    color = Color.LightGray
                )
                Text(
                    text = "DocCopilot AI Pro",
                    fontSize = 10.sp,
                    color = Color.LightGray
                )
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, Color.LightGray)
                        .padding(8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Hangul Office Viewer (한글 문서)",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF1E3A8A)
                    )
                    Text(
                        text = "Page ${activePage.pageIndex + 1}",
                        fontSize = 10.sp,
                        color = Color.Gray
                    )
                }

                Spacer(modifier = Modifier.height(20.dp))

                BasicTextField(
                    value = localTitle,
                    onValueChange = { newValue ->
                        localTitle = newValue
                        viewModel.updateActivePageText(newValue, localContent, localBullets)
                    },
                    textStyle = TextStyle(
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF1E293B)
                    ),
                    modifier = Modifier.fillMaxWidth(),
                    decorationBox = { innerTextField ->
                        Box {
                            if (localTitle.isEmpty()) {
                                Text("Insert HWP Title Here", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.LightGray)
                            }
                            innerTextField()
                        }
                    }
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp)
                        .height(1.dp)
                        .background(Color.LightGray)
                )

                BasicTextField(
                    value = localContent,
                    onValueChange = { newValue ->
                        localContent = newValue
                        viewModel.updateActivePageText(localTitle, newValue, localBullets)
                    },
                    textStyle = TextStyle(
                        fontSize = 13.sp,
                        color = Color(0xFF334155),
                        lineHeight = 22.sp
                    ),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    decorationBox = { innerTextField ->
                        Box {
                            if (localContent.isEmpty()) {
                                Text("Double-tap or tap to edit document content", fontSize = 13.sp, color = Color.LightGray)
                            }
                            innerTextField()
                        }
                    }
                )

                if (localBullets.isNotEmpty() && localBullets.size > 1) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFFF8FAFC))
                            .padding(12.dp)
                            .border(width = 0.5.dp, color = Color.LightGray)
                    ) {
                        Text(
                            text = "[한글 구조적 단락 개요]",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF2563EB)
                        )
                        localBullets.forEachIndexed { i, bullet ->
                            Row(
                                verticalAlignment = Alignment.Top,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
                            ) {
                                Text(
                                    text = "${i + 1}. ",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF2563EB),
                                    modifier = Modifier.padding(end = 4.dp)
                                )
                                BasicTextField(
                                    value = bullet,
                                    onValueChange = { newValue ->
                                        val newList = localBullets.toMutableList()
                                        if (i < newList.size) {
                                            newList[i] = newValue
                                        }
                                        localBullets = newList
                                        viewModel.updateActivePageText(localTitle, localContent, newList)
                                    },
                                    textStyle = TextStyle(
                                        fontSize = 12.sp,
                                        color = Color(0xFF475569)
                                    ),
                                    modifier = Modifier.fillMaxWidth(),
                                    decorationBox = { innerTextField ->
                                        Box {
                                            if (bullet.isEmpty()) {
                                                Text("bullet edit...", fontSize = 12.sp, color = Color.LightGray)
                                            }
                                            innerTextField()
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PDFRenderCanvas(bitmap: Bitmap) {
    var scaleFactor by remember { mutableStateOf(1f) }

    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(8.dp)
                .verticalScroll(rememberScrollState()),
            contentAlignment = Alignment.Center
        ) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "PDF Page",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(
                        scaleX = scaleFactor,
                        scaleY = scaleFactor
                    )
            )
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)),
            modifier = Modifier
                .padding(horizontal = 24.dp, vertical = 8.dp)
                .fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Icon(
                    Icons.Default.Search,
                    contentDescription = "Zoom Out",
                    modifier = Modifier
                        .size(16.dp)
                        .clickable { scaleFactor = maxOf(0.8f, scaleFactor - 0.2f) }
                )
                
                Slider(
                    value = scaleFactor,
                    onValueChange = { scaleFactor = it },
                    valueRange = 0.8f..2.5f,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp)
                )

                Icon(
                    Icons.Default.Search,
                    contentDescription = "Zoom In",
                    modifier = Modifier
                        .size(18.dp)
                        .clickable { scaleFactor = minOf(2.5f, scaleFactor + 0.2f) }
                )
                
                Spacer(modifier = Modifier.width(8.dp))
                
                Text(
                    text = "${(scaleFactor * 100).toInt()}%",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun PresenterCompanionTools(
    viewModel: DocumentViewModel,
    document: ParsedDocument,
    activePageIndex: Int
) {
    var activeTab by remember { mutableStateOf(0) } // 0 = Speaker Notes, 1 = AI Summary
    val speakerNote by viewModel.activeSpeakerNote.collectAsStateWithLifecycle()
    val isSummaryLoading by viewModel.isLoadingSummary.collectAsStateWithLifecycle()
    val summaryResult by viewModel.documentSummary.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.White)
            .border(width = 1.dp, color = Color.LightGray)
    ) {
        TabRow(selectedTabIndex = activeTab) {
            Tab(
                selected = activeTab == 0,
                onClick = { activeTab = 0 },
                text = { Text("Speaker Notes") }
            )
            Tab(
                selected = activeTab == 1,
                onClick = { activeTab = 1 },
                text = { Text("✦ AI Summary") }
            )
        }

        if (activeTab == 0) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Card ${activePageIndex + 1} Prompt Scripts",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.DarkGray
                        )
                        Icon(
                            Icons.Default.Edit,
                            contentDescription = "Editable",
                            tint = Color.Gray,
                            modifier = Modifier.size(14.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    OutlinedTextField(
                        value = speakerNote,
                        onValueChange = { viewModel.updateActiveSpeakerNote(it) },
                        placeholder = {
                            Text(
                                "Type custom presentation script outlines, reminders, or speech structures here. Notes are automatically saved.",
                                fontSize = 12.sp,
                                color = Color.Gray
                            )
                        },
                        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        shape = RoundedCornerShape(10.dp)
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = "✓ Synced to Room local persistence",
                    fontSize = 11.sp,
                    color = Color.LightGray,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Document Intel Summary",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.DarkGray
                        )
                        
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(0xFFFAF5FF))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "Gemini-3.5-flash",
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF7E22CE)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    if (summaryResult.isEmpty() && !isSummaryLoading) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(160.dp)
                                .border(
                                    width = 1.dp,
                                    color = Color.LightGray,
                                    shape = RoundedCornerShape(10.dp)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(16.dp)
                            ) {
                                Icon(
                                    Icons.Default.Build,
                                    contentDescription = "Analysis",
                                    tint = Color.LightGray
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = "Ready to generate summaries",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.Gray
                                )
                                Text(
                                    text = "Automatically indexes sections, core slides, and speaking notes.",
                                    fontSize = 10.sp,
                                    color = Color.LightGray,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    } else if (isSummaryLoading) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(160.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator(modifier = Modifier.size(24.dp))
                                Spacer(modifier = Modifier.height(10.dp))
                                Text("Analyzing full text slides...", fontSize = 11.sp, color = Color.Gray)
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFFFAF8FF))
                                .border(0.5.dp, Color(0xFFE5DEFF), RoundedCornerShape(10.dp))
                                .padding(12.dp)
                        ) {
                            Text(
                                text = summaryResult,
                                fontSize = 12.sp,
                                color = Color(0xFF3B0764),
                                lineHeight = 18.sp
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    onClick = { viewModel.generateDocumentSummary() },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF7E22CE))
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.Refresh,
                            contentDescription = "Briefing",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Analyze with Gemini", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
fun FullscreenCanvas(
    viewModel: DocumentViewModel,
    document: ParsedDocument,
    activePage: DocumentPage,
    pageIndex: Int,
    timerSeconds: Long,
    isTimerRunning: Boolean
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF020617))
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(48.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(Color.White),
            contentAlignment = Alignment.Center
        ) {
            if (document.fileType == "PDF" && activePage.renderedBitmap != null) {
                Image(
                    bitmap = activePage.renderedBitmap.asImageBitmap(),
                    contentDescription = "Active Slide",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                StyledSlideCanvas(
                    activePage = activePage,
                    fileType = document.fileType,
                    totalPageCount = document.pages.size,
                    viewModel = viewModel
                )
            }
        }

        if (pageIndex > 0) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(60.dp)
                    .align(Alignment.CenterStart)
                    .clickable { viewModel.prevPage() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.ArrowBack,
                    contentDescription = "Prev",
                    tint = Color.White.copy(alpha = 0.25f),
                    modifier = Modifier.size(36.dp)
                )
            }
        }

        if (pageIndex < document.pages.size - 1) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(60.dp)
                    .align(Alignment.CenterEnd)
                    .clickable { viewModel.nextPage() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.ArrowBack,
                    contentDescription = "Next",
                    tint = Color.White.copy(alpha = 0.25f),
                    modifier = Modifier
                        .size(36.dp)
                        .graphicsLayer(rotationZ = 180f)
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(24.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color.Black.copy(alpha = 0.7f)),
                shape = RoundedCornerShape(25.dp),
                modifier = Modifier.clickable { viewModel.toggleTimer() }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (isTimerRunning) Color.Green else Color.Red)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "TIMER %02d:%02d".format(timerSeconds / 60, timerSeconds % 60),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Black,
                        color = Color.White,
                        letterSpacing = 1.sp
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Icon(
                        imageVector = if (isTimerRunning) Icons.Default.Close else Icons.Default.PlayArrow,
                        contentDescription = "Toggle Timer",
                        tint = Color.White,
                        modifier = Modifier.size(12.dp)
                    )
                }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primary),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.clickable { viewModel.toggleFullscreen(false) }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Default.ExitToApp,
                        contentDescription = "Exit Presentation",
                        tint = Color.White,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Exit Present",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
            }
        }
    }
}



@Composable
fun DeviceFileExplorer(
    viewModel: DocumentViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val currentDir by viewModel.currentExplorerDir.collectAsStateWithLifecycle()
    val files by viewModel.explorerFiles.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        if (currentDir == null) {
            viewModel.initExplorer(context)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp)
    ) {
        // Folder Path Header Row
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
            )
        ) {
            Column(
                modifier = Modifier.padding(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = "📁",
                            fontSize = 20.sp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = currentDir?.name?.ifEmpty { "내 기기" } ?: "파일 보관 기기",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (currentDir?.parentFile != null && currentDir != context.getExternalFilesDir(null)) {
                        IconButton(
                            onClick = { viewModel.navigateUpExplorer(context) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ArrowBack,
                                contentDescription = "상위 폴더",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
                Text(
                    text = currentDir?.absolutePath ?: "",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }

        // Programmatic File Spawning Helper
        Card(
            onClick = {
                viewModel.generateDemoFiles(context)
                Toast.makeText(context, "기기 내에 PPTX, HWPX, PDF 가상 실물 파일이 생성되었습니다!", Toast.LENGTH_SHORT).show()
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
            ),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.2f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "스폰",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "기기 내 테스트용 파일 즉시 생성",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "실제 PPTX, HWPX, PDF 파일을 로컬 저장소에 기입합니다. 파일 브라우저에서 탭하여 자유롭게 수정해 보세요.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // File Browser Items
        if (files.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "로컬 폴더가 현재 비어 있습니다.\n위 덤프 생성 버튼을 눌러보세요!",
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 96.dp),
                modifier = Modifier.weight(1f)
            ) {
                if (currentDir?.parentFile != null && currentDir != context.getExternalFilesDir(null)) {
                    item {
                        Card(
                            onClick = { viewModel.navigateUpExplorer(context) },
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ArrowBack,
                                    contentDescription = "상위 로드",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = ".. (상위 폴더)",
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                items(files) { file ->
                    val isDir = file.isDirectory
                    val extension = file.extension.lowercase()
                    val isValidFile = isDir || extension in listOf("pdf", "pptx", "ppt", "hwpx", "hwp")

                    if (isValidFile) {
                        val fileAccentColor = when {
                            isDir -> Color(0xFFF59E0B)
                            extension in listOf("pptx", "ppt") -> Color(0xFFDC2626)
                            extension in listOf("hwp", "hwpx") -> Color(0xFF2563EB)
                            else -> Color(0xFF16A34A)
                        }

                        Card(
                            onClick = {
                                if (isDir) {
                                    viewModel.setExplorerDir(file)
                                } else {
                                    viewModel.loadDocumentFromUri(context, Uri.fromFile(file))
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    if (isDir) {
                                        Text(
                                            text = "📁",
                                            fontSize = 22.sp
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Default.List,
                                            contentDescription = null,
                                            tint = fileAccentColor,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = file.name,
                                            fontSize = 14.sp,
                                            fontWeight = if (isDir) FontWeight.Bold else FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (!isDir) {
                                            Text(
                                                text = "${"%.1f".format(file.length() / 1024f)} KB | ${extension.uppercase()}",
                                                fontSize = 11.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = "열기",
                                    tint = fileAccentColor.copy(alpha = 0.7f),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
