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
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.geometry.Offset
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

        checkAndRequestStoragePermissions()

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

    override fun onResume() {
        super.onResume()
        val viewModel: DocumentViewModel by viewModels {
            ViewModelFactory(repository)
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            if (android.os.Environment.isExternalStorageManager()) {
                viewModel.initExplorer(applicationContext)
            }
        } else {
            if (checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                viewModel.initExplorer(applicationContext)
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1001) {
            val viewModel: DocumentViewModel by viewModels {
                ViewModelFactory(repository)
            }
            viewModel.initExplorer(applicationContext)
        }
    }

    private fun checkAndRequestStoragePermissions() {
        val viewModel: DocumentViewModel by viewModels {
            ViewModelFactory(repository)
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            if (!android.os.Environment.isExternalStorageManager()) {
                try {
                    val intent = android.content.Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                        data = android.net.Uri.parse("package:$packageName")
                    }
                    startActivity(intent)
                } catch (e: Exception) {
                    try {
                        val intent = android.content.Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                        startActivity(intent)
                    } catch (ex: Exception) {
                        ex.printStackTrace()
                    }
                }
            } else {
                viewModel.initExplorer(applicationContext)
            }
        } else {
            val permissions = arrayOf(
                android.Manifest.permission.READ_EXTERNAL_STORAGE,
                android.Manifest.permission.WRITE_EXTERNAL_STORAGE
            )
            val missing = permissions.filter {
                checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED
            }
            if (missing.isNotEmpty()) {
                requestPermissions(missing.toTypedArray(), 1001)
            } else {
                viewModel.initExplorer(applicationContext)
            }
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
                            "application/haansofthwp",
                            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                            "application/msword",
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                            "application/vnd.ms-excel"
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
                    Icon(Icons.Default.Add, contentDescription = "문서 가져오기")
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("파일 가져오기", fontWeight = FontWeight.Bold)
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
                    Text(
                        text = "문서 Copilot",
                        fontSize = 28.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.primary,
                        letterSpacing = (-0.5).sp
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "PPTX, HWP, PDF 파일을 완벽하게 프레젠테이션해보세요",
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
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
                    title = "최근 파일",
                    isSelected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    modifier = Modifier.weight(1f)
                )
                TabButton(
                    title = "즐겨찾기",
                    isSelected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    modifier = Modifier.weight(1f)
                )
                TabButton(
                    title = "기기 파일",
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
                                contentDescription = "빈 목록",
                                modifier = Modifier.size(64.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            Text(
                                text = if (selectedTab == 0) "최근 열린 문서가 없습니다" else "즐겨찾기한 문서가 없습니다",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = if (selectedTab == 0) "우측 하단의 [+] 버튼을 눌러 문서를 가져오거나 기기 탭의 데모 파일을 열어 발표를 시작하세요."
                                else "문서 뷰어에서 즐겨찾기 아이콘을 누르면 이곳에 바로 추가됩니다.",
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
                        text = "${sampleDoc.pages.size}개의 페이지 미리보기 포함",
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
                        text = "데모 열기",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = typeAccentColor
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        Icons.Default.ArrowBack,
                        contentDescription = "열기",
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
                    
                    if (docItem.presenterNotes.isNotEmpty()) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(Color(0xFFE0F2FE))
                                .border(0.5.dp, Color(0xFFBAE6FD), RoundedCornerShape(4.dp))
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                        ) {
                            Text(
                                text = "✓ 메모 저장됨",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF0369A1)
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
                        ZoomableBox(
                            key = activePageIndex,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .shadow(4.dp, shape = RoundedCornerShape(16.dp))
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color.White)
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
                                Icon(Icons.Default.ArrowBack, contentDescription = "이전 페이지")
                            }

                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                shape = RoundedCornerShape(20.dp)
                            ) {
                                val pageIndicatorText = when (document.fileType) {
                                    "PPT" -> "슬라이드 ${activePageIndex + 1} / ${document.pages.size}"
                                    "PDF" -> "PDF 페이지 ${activePageIndex + 1} / ${document.pages.size}"
                                    "XLS" -> "엑셀 시트 ${activePageIndex + 1} / ${document.pages.size}"
                                    "DOC" -> "워드 페이지 ${activePageIndex + 1} / ${document.pages.size}"
                                    else -> "한글 페이지 ${activePageIndex + 1} / ${document.pages.size}"
                                }
                                Text(
                                    text = pageIndicatorText,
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
                                    contentDescription = "다음 페이지",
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
                                text = "페이지 이동 일람",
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
                                    contentDescription = "발표자 메모",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(12.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (showPresenterTools) "메모 숨기기" else "발표자 도구",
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
                                                "XLS" -> "XLS S."
                                                "DOC" -> "Word P."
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
            Row(
                modifier = Modifier.weight(1f, fill = false),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { viewModel.closeActiveDocument() }) {
                    Icon(Icons.Default.Close, contentDescription = "Back")
                }
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f, fill = false)) {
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
                            modifier = Modifier.weight(1f, fill = false)
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End
            ) {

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
                    contentPadding = PaddingValues(0.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = "Present Fullscreen",
                        modifier = Modifier.size(20.dp)
                    )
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
    var offset by remember { mutableStateOf(Offset.Zero) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(androidx.compose.ui.graphics.RectangleShape)
            .pointerInput(bitmap) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scaleFactor = (scaleFactor * zoom).coerceIn(1f, 5f)
                    if (scaleFactor > 1f) {
                        offset += pan
                    } else {
                        offset = Offset.Zero
                    }
                }
            },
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
                    scaleY = scaleFactor,
                    translationX = offset.x,
                    translationY = offset.y
                )
        )

        // Floating Zoom indicator and reset trigger
        if (scaleFactor > 1f) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp)
            ) {
                Button(
                    onClick = {
                        scaleFactor = 1f
                        offset = Offset.Zero
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.9f),
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.height(32.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Reset Zoom",
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "${(scaleFactor * 100).toInt()}%",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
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
    val speakerNote by viewModel.activeSpeakerNote.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.White)
            .border(width = 1.dp, color = Color.LightGray)
    ) {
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
                    val promptTitle = when (document.fileType) {
                        "PPT" -> "슬라이드 ${activePageIndex + 1} 발표 스크립트"
                        "PDF" -> "PDF 페이지 ${activePageIndex + 1} 발표 스크립트"
                        else -> "한글 페이지 ${activePageIndex + 1} 발표 스크립트"
                    }
                    Text(
                        text = promptTitle,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.DarkGray
                    )
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = "수정 가능",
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
                            "발표용 스크립트, 메모, 할 일 등을 여기에 작성하세요. 작성한 메모는 로컬 DB에 자동으로 실시간 저장됩니다.",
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
                text = "✓ 로컬 DB에 실시간 안전 저장됨",
                fontSize = 11.sp,
                color = Color.LightGray,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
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
        ZoomableBox(
            key = pageIndex,
            modifier = Modifier
                .fillMaxSize()
                .padding(48.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(Color.White)
        ) {
            if (document.fileType == "PDF" && activePage.renderedBitmap != null) {
                Image(
                    bitmap = activePage.renderedBitmap.asImageBitmap(),
                    contentDescription = "활성 슬라이드",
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
                    contentDescription = "이전",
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
                    contentDescription = "다음",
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
                        text = "타이머 %02d:%02d".format(timerSeconds / 60, timerSeconds % 60),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Black,
                        color = Color.White,
                        letterSpacing = 1.sp
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Icon(
                        imageVector = if (isTimerRunning) Icons.Default.Close else Icons.Default.PlayArrow,
                        contentDescription = "타이머 조작",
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
                        contentDescription = "발표 종료",
                        tint = Color.White,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "발표 종료",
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

        // File Browser Items
        if (files.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "가져온 문서 또는 폴더 내에 문서가 없습니다.",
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
                    val isValidFile = isDir || extension in listOf("pdf", "pptx", "ppt", "hwpx", "hwp", "xlsx", "xls", "docx", "doc")

                    if (isValidFile) {
                        val fileAccentColor = when {
                            isDir -> Color(0xFFF59E0B)
                            extension in listOf("pptx", "ppt") -> Color(0xFFDC2626)
                            extension in listOf("hwp", "hwpx") -> Color(0xFF2563EB)
                            extension in listOf("xlsx", "xls") -> Color(0xFF107C41)
                            extension in listOf("docx", "doc") -> Color(0xFF0A66C2)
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

@Composable
fun ZoomableBox(
    key: Any,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    var scaleFactor by remember(key) { mutableStateOf(1f) }
    var offset by remember(key) { mutableStateOf(Offset.Zero) }

    Box(
        modifier = modifier
            .clip(androidx.compose.ui.graphics.RectangleShape)
            .pointerInput(key) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scaleFactor = (scaleFactor * zoom).coerceIn(1f, 6f)
                    if (scaleFactor > 1f) {
                        offset += pan
                    } else {
                        offset = Offset.Zero
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(
                    scaleX = scaleFactor,
                    scaleY = scaleFactor,
                    translationX = offset.x,
                    translationY = offset.y
                ),
            contentAlignment = Alignment.Center
        ) {
            content()
        }

        // Reset indicator
        if (scaleFactor > 1f) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp)
            ) {
                Button(
                    onClick = {
                        scaleFactor = 1f
                        offset = Offset.Zero
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.Black.copy(alpha = 0.65f),
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.height(32.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "원래대로",
                            tint = Color.White,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "${(scaleFactor * 100).toInt()}%",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}
