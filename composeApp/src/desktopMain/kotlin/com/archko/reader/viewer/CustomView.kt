package com.archko.reader.viewer

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.archko.reader.pdf.cache.APageSizeLoader
import com.archko.reader.pdf.cache.ReflowCacheLoader
import com.archko.reader.pdf.component.DesktopDocumentView
import com.archko.reader.pdf.component.GestureMode
import com.archko.reader.pdf.component.Horizontal
import com.archko.reader.pdf.component.JumpIntent
import com.archko.reader.pdf.component.JumpMode
import com.archko.reader.pdf.component.PathConfig
import com.archko.reader.pdf.component.ReflowStyle
import com.archko.reader.pdf.component.ReflowStyleRequest
import com.archko.reader.pdf.component.ReflowView
import com.archko.reader.pdf.component.Vertical
import com.archko.reader.pdf.decoder.DjvuDecoder
import com.archko.reader.pdf.decoder.ImagesDecoder
import com.archko.reader.pdf.decoder.PdfDecoder
import com.archko.reader.pdf.decoder.TiffDecoder
import com.archko.reader.pdf.decoder.internal.ImageDecoder
import com.archko.reader.pdf.entity.APage
import com.archko.reader.pdf.entity.CropMode
import com.archko.reader.pdf.entity.DocQuad
import com.archko.reader.pdf.entity.DocumentInfo
import com.archko.reader.pdf.entity.ReflowBean
import com.archko.reader.pdf.state.AnnotationManager
import com.archko.reader.pdf.tts.SpeechService
import com.archko.reader.pdf.tts.TtsProgressListener
import com.archko.reader.pdf.util.FileTypeUtils
import com.archko.reader.pdf.util.FontCSSGenerator
import com.archko.reader.pdf.util.ReadingTimeTracker
import com.archko.reader.pdf.viewmodel.AIViewModel
import com.archko.reader.pdf.viewmodel.BookmarkViewModel
import com.archko.reader.pdf.viewmodel.ReadingStatsViewModel
import com.archko.reader.viewer.component.CropModeMenuItem
import com.archko.reader.viewer.component.DrawingToolbar
import com.archko.reader.viewer.component.SearchBar
import com.archko.reader.viewer.component.ThinSeekBar
import com.archko.reader.viewer.dialog.AIPageDialog
import com.archko.reader.viewer.dialog.AddBookmarkDialog
import com.archko.reader.viewer.dialog.ManualCropDialog
import com.archko.reader.viewer.dialog.OutlineDialog
import com.archko.reader.viewer.dialog.PasswordDialog
import com.archko.reader.viewer.dialog.QueueDialog
import com.archko.reader.viewer.dialog.ReflowStyleDialog
import com.archko.reader.viewer.dialog.ThumbnailDialog
import com.archko.reader.viewer.tts.TtsQueueService
import com.archko.reader.pdf.util.Logger
import com.dokar.sonner.ToastType
import com.dokar.sonner.Toaster
import com.dokar.sonner.rememberToasterState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kreader.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import java.io.File
import kotlin.time.Duration.Companion.milliseconds

/**
 * @author: archko 2025/7/23 :09:09
 */
@Composable
private fun ToolbarContent(
    isVertical: Boolean,
    onOrientationChange: () -> Unit,
    onCloseDocument: (() -> Unit)?,
    paths: List<DocumentInfo>,
    currentPath: String,
    columnCount: Int,
    speechService: SpeechService,
    currentPage: Int,
    decoder: ImageDecoder,
    onGestureModeChange: (gestureMode: GestureMode) -> Unit,
    gestureMode: GestureMode,
    cropMode: Int,
    onCropModeSelected: (Int) -> Unit,
    onZoomChange: (zoom: Double) -> Unit,
    vZoom: Double,
    onOutlineDialogShow: () -> Unit,
    onAIDialogShow: () -> Unit,
    onBookmarkDialogShow: () -> Unit,
    onSearchBarShow: () -> Unit,
    onStyleDialogShow: () -> Unit,
    onQueueDialogShow: () -> Unit,
    onThumbnailDialogShow: () -> Unit,
    onColumnCountChanged: (Int) -> Unit,
    scope: CoroutineScope,
    onStartSpeaking: (Int, ImageDecoder, SpeechService) -> Unit,
    isReflow: Boolean,
    onToggleReflow: () -> Unit,
    onRequestDocumentFocus: () -> Unit = {},
) {
    Surface(
        color = Color(0xff000000),
        shadowElevation = 8.dp, // 添加阴影确保层级
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
    ) {
        var showColumn by remember {
            mutableStateOf(
                if (paths.size > 1 || FileTypeUtils.isImageFile(currentPath)) {
                    false
                } else {
                    true
                }
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(36.dp)
                .padding(horizontal = 8.dp, vertical = 0.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ToolbarIconButton(onRequestDocumentFocus, onClick = { onCloseDocument?.invoke() }) {
                Icon(
                    painter = painterResource(Res.drawable.ic_back),
                    contentDescription = stringResource(Res.string.back),
                    tint = Color.White
                )
            }
            Text(
                text = currentPath,
                modifier = Modifier.weight(1f),
                color = Color.White,
                style = MaterialTheme.typography.bodySmall,
            )

            if (columnCount <= 1) {
                ToolbarIconButton(onRequestDocumentFocus, onClick = { onOrientationChange() }) {
                    Icon(
                        painter = painterResource(if (isVertical) Res.drawable.ic_vertical else Res.drawable.ic_horizontal),
                        contentDescription = if (isVertical) stringResource(Res.string.vertical) else stringResource(
                            Res.string.horizontal
                        ),
                        tint = Color.White
                    )
                }
            }

            if (showColumn && isVertical) {
                if (columnCount == 1) {
                    ToolbarIconButton(
                        onRequestDocumentFocus,
                        onClick = { onColumnCountChanged(2) },
                    ) {
                        Icon(
                            painter = painterResource(Res.drawable.ic_column_two),
                            contentDescription = "",
                            tint = Color.White
                        )
                    }
                } else {
                    ToolbarIconButton(
                        onRequestDocumentFocus,
                        onClick = { onColumnCountChanged(1) },
                    ) {
                        Icon(
                            painter = painterResource(Res.drawable.ic_column_one),
                            contentDescription = "",
                            tint = Color.White
                        )
                    }
                }
            }

            if (FileTypeUtils.isDocumentFile(currentPath)) {
                val isSpeaking by speechService.isSpeakingFlow.collectAsState()

                ToolbarIconButton(onRequestDocumentFocus, onClick = {
                    scope.launch {
                        onStartSpeaking(currentPage, decoder, speechService)
                    }
                }) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_tts),
                        contentDescription = stringResource(Res.string.tts),
                        tint = if (isSpeaking) Color.Green else Color.White
                    )
                }
                if (isSpeaking) {
                    ToolbarIconButton(
                        onRequestDocumentFocus,
                        onClick = { onQueueDialogShow() }
                    ) {
                        Icon(
                            painter = painterResource(Res.drawable.ic_toc),
                            contentDescription = stringResource(Res.string.outline),
                            tint = Color.White
                        )
                    }
                }
                ToolbarIconButton(onRequestDocumentFocus, onClick = {
                    var nMode = gestureMode
                    if (nMode == GestureMode.SELECTION) {
                        nMode = GestureMode.VIEW
                    } else {
                        nMode = GestureMode.SELECTION
                    }
                    onGestureModeChange(nMode)
                }) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_select),
                        contentDescription = stringResource(Res.string.text_selection),
                        tint = if (gestureMode == GestureMode.SELECTION) Color.Green else Color.White
                    )
                }
                ToolbarIconButton(onRequestDocumentFocus, onClick = {
                    var nMode = gestureMode
                    if (nMode == GestureMode.DRAW) {
                        nMode = GestureMode.VIEW
                    } else {
                        nMode = GestureMode.DRAW
                    }
                    onGestureModeChange(nMode)
                }) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_draw_pen),
                        contentDescription = stringResource(Res.string.draw_annotation),
                        tint = if (gestureMode == GestureMode.DRAW) Color.Green else Color.White
                    )
                }
            }

            ToolbarIconButton(onRequestDocumentFocus, onClick = {
                val newZoom = vZoom + 0.1
                if (newZoom <= 5f) {
                    onZoomChange(newZoom)
                }
            }) {
                Icon(
                    painter = painterResource(Res.drawable.ic_zoom_in),
                    contentDescription = "",
                    tint = Color.White
                )
            }

            ToolbarIconButton(onRequestDocumentFocus, onClick = {
                val newZoom = vZoom - 0.1
                if (newZoom >= 0.51f) {
                    onZoomChange(newZoom)
                }
            }) {
                Icon(
                    painter = painterResource(Res.drawable.ic_zoom_out),
                    contentDescription = "",
                    tint = Color.White
                )
            }

            ToolbarIconButton(onRequestDocumentFocus, onClick = {
                onZoomChange(1.0)
            }) {
                Icon(
                    painter = painterResource(Res.drawable.ic_zoom_reset),
                    contentDescription = "",
                    tint = Color.White
                )
            }

            // 只有文档文件才显示其他按钮
            if (FileTypeUtils.isDocumentFile(currentPath)) {
                var showCropMenu by remember { mutableStateOf(false) }
                LaunchedEffect(showCropMenu) {
                    if (!showCropMenu) {
                        withFrameNanos { }
                        onRequestDocumentFocus()
                    }
                }
                Box {
                    ToolbarIconButton(onRequestDocumentFocus, onClick = { showCropMenu = true }) {
                        Icon(
                            painter = painterResource(
                                when (cropMode) {
                                    CropMode.NONE -> Res.drawable.ic_no_crop
                                    CropMode.MANUAL -> Res.drawable.ic_manual_crop
                                    else -> Res.drawable.ic_crop
                                }
                            ),
                            contentDescription = when (cropMode) {
                                CropMode.NONE -> stringResource(Res.string.no_crop)
                                CropMode.MANUAL -> stringResource(Res.string.manual_crop)
                                else -> stringResource(Res.string.auto_crop)
                            },
                            tint = Color.White
                        )
                    }
                    DropdownMenu(
                        expanded = showCropMenu,
                        onDismissRequest = { showCropMenu = false }
                    ) {
                        CropModeMenuItem(
                            mode = CropMode.NONE,
                            currentMode = cropMode,
                            iconRes = Res.drawable.ic_no_crop,
                            label = stringResource(Res.string.no_crop),
                            onClick = {
                                showCropMenu = false
                                onCropModeSelected(CropMode.NONE)
                            }
                        )
                        CropModeMenuItem(
                            mode = CropMode.AUTO,
                            currentMode = cropMode,
                            iconRes = Res.drawable.ic_crop,
                            label = stringResource(Res.string.auto_crop),
                            onClick = {
                                showCropMenu = false
                                onCropModeSelected(CropMode.AUTO)
                            }
                        )
                        CropModeMenuItem(
                            mode = CropMode.MANUAL,
                            currentMode = cropMode,
                            iconRes = Res.drawable.ic_manual_crop,
                            label = stringResource(Res.string.manual_crop),
                            onClick = {
                                showCropMenu = false
                                onCropModeSelected(CropMode.MANUAL)
                            }
                        )
                    }
                }
                // 只有单文档文件才显示大纲按钮
                if (FileTypeUtils.shouldShowOutline(paths)) {
                    ToolbarIconButton(onRequestDocumentFocus, onClick = { onOutlineDialogShow() }) {
                        Icon(
                            painter = painterResource(Res.drawable.ic_toc),
                            contentDescription = stringResource(Res.string.outline),
                            tint = Color.White
                        )
                    }
                }

                if (!FileTypeUtils.isReflowable(currentPath)) {
                    ToolbarIconButton(onRequestDocumentFocus, onClick = { onToggleReflow() }) {
                        Icon(
                            painter = painterResource(Res.drawable.ic_reflow),
                            contentDescription = stringResource(Res.string.reflow),
                            tint = if (isReflow) Color.Green else Color.White
                        )
                    }
                }

                if (FileTypeUtils.isReflowable(currentPath) && !isReflow) {
                    ToolbarIconButton(onRequestDocumentFocus, onClick = { onStyleDialogShow() }) {
                        Icon(
                            painter = painterResource(Res.drawable.ic_font),
                            contentDescription = stringResource(Res.string.font),
                            tint = Color.White
                        )
                    }
                }

                // AI按钮
                if (FileTypeUtils.isDocumentFile(currentPath)) {
                    ToolbarIconButton(onRequestDocumentFocus, onClick = { onAIDialogShow() }) {
                        Icon(
                            painter = painterResource(Res.drawable.ic_ai),
                            contentDescription = stringResource(Res.string.ai_assistant),
                            tint = Color.White
                        )
                    }
                }

                // 书签按钮
                if (FileTypeUtils.isDocumentFile(currentPath)) {
                    ToolbarIconButton(onRequestDocumentFocus, onClick = { onBookmarkDialogShow() }) {
                        Icon(
                            painter = painterResource(Res.drawable.ic_bookmark),
                            contentDescription = stringResource(Res.string.bookmark),
                            tint = Color.White
                        )
                    }
                }

                // 搜索按钮
                ToolbarIconButton(onRequestDocumentFocus, onClick = { onSearchBarShow() }) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_search),
                        contentDescription = stringResource(Res.string.search),
                        tint = Color.White
                    )
                }
            }

            ToolbarIconButton(onRequestDocumentFocus, onClick = { onThumbnailDialogShow() }) {
                Icon(
                    painter = painterResource(Res.drawable.ic_thumb),
                    contentDescription = stringResource(Res.string.thumbnail),
                    tint = Color.White
                )
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ToolbarIconButton(
    onRequestDocumentFocus: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    IconButton(
        onClick = {
            onClick()
            onRequestDocumentFocus()
        },
        modifier = modifier.focusProperties { canFocus = false }
    ) {
        content()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomView(
    documents: List<DocumentInfo>,
    progressPage: Int? = null,
    onSaveDocument: ((page: Int, pageCount: Int, zoom: Double, scrollX: Long, scrollY: Long, scrollOri: Long, reflow: Long, crop: Long, pageOffsetX: Long, pageOffsetY: Long) -> Unit)? = null,
    onCloseDocument: (() -> Unit)? = null,
    initialScrollX: Long = 0L,
    initialScrollY: Long = 0L,
    initialPageOffsetX: Long? = null,
    initialPageOffsetY: Long? = null,
    initialZoom: Double = 1.0,
    initialReflowWordSpacing: Float = 0.1f,
    initialReflowFontSize: Float = 0.9f,
    scrollOri: Long = 0,
    reflow: Long = 0,
    cropMode: Int = CropMode.NONE,
    bookmarkViewModel: BookmarkViewModel,
    readingStatsViewModel: ReadingStatsViewModel,
    aiViewModel: AIViewModel,
) {
    var vZoom by remember { mutableDoubleStateOf(initialZoom) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var decoder: ImageDecoder? by remember { mutableStateOf(null) }
    var loadingError by remember { mutableStateOf<String?>(null) }

    // 密码相关状态
    var showPasswordDialog by remember { mutableStateOf(false) }
    var isPasswordError by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val toaster = rememberToasterState()
    val documentFocusRequester = remember { FocusRequester() }
    val requestDocumentFocus: () -> Unit = remember {
        {
            runCatching { documentFocusRequester.requestFocus() }
        }
    }

    var showStyleDialog by remember { mutableStateOf(false) }
    var styleFontSize by remember { mutableFloatStateOf(FontCSSGenerator.getFontSize()) }
    var styleFontWeight by remember { mutableIntStateOf(FontCSSGenerator.getFontWeight()) }
    var styleMarginEnabled by remember { mutableStateOf(FontCSSGenerator.getMarginPx() > 0) }
    var styleRequest by remember { mutableStateOf<ReflowStyleRequest?>(null) }
    val styleRequestSeq = remember { intArrayOf(0) }
    val styleApplyJob = remember { arrayOfNulls<Job>(1) }

    fun currentReflowStyle(): ReflowStyle {
        return ReflowStyle(
            fontPath = null,
            fontSize = styleFontSize,
            fontWeight = styleFontWeight,
            marginPx = if (styleMarginEnabled) 30 else 10,
        )
    }

    fun submitReflowStyle(immediate: Boolean) {
        val style = currentReflowStyle()
        styleApplyJob[0]?.cancel()
        styleApplyJob[0] = scope.launch {
            if (!immediate) {
                delay(400)
            }
            FontCSSGenerator.saveReflowStyle(style)
            styleRequestSeq[0]++
            styleRequest = ReflowStyleRequest(styleRequestSeq[0], style)
        }
    }

    var isCropMode by remember { mutableStateOf(cropMode) }
    var manualCropRect by remember { mutableStateOf<Rect?>(null) }
    var manualCropSameParityIndex by remember { mutableStateOf<Int?>(null) }
    var isNeedPass by remember { mutableStateOf(false) }
    var pathConfig by remember { mutableStateOf(PathConfig()) }

    // TTS 朗读服务
    val speechService: SpeechService = remember { TtsQueueService() }

    // AI对话相关状态
    var showAIDialog by remember { mutableStateOf(false) }

    // 书签相关状态
    var showAddBookmarkDialog by remember { mutableStateOf(false) }

    // 用于保存当前页码的引用
    var currentPageRef = remember { mutableIntStateOf(progressPage ?: 0) }

    // 搜索相关状态
    var showSearchBar by remember { mutableStateOf(false) }
    var showSearchResultDialog by remember { mutableStateOf(false) }
    val searchState by bookmarkViewModel.searchState.collectAsState()

    // 构建搜索高亮映射（按页面分组）
    // 当前结果的quads放在最前面，这样Page.kt绘制时第一个quad会被特殊高亮
    val searchHighlightQuads = remember(searchState.results, searchState.currentIndex) {
        val highlightMap = mutableMapOf<Int, MutableList<DocQuad>>()

        // 先添加当前结果的quads
        val currentResult = searchState.currentResult
        if (currentResult != null) {
            highlightMap.getOrPut(currentResult.pageIndex) { mutableListOf() }
                .addAll(currentResult.quads)
        }

        // 再添加其他结果的quads
        searchState.results.forEachIndexed { index, r ->
            if (index != searchState.currentIndex) {
                highlightMap.getOrPut(r.pageIndex) { mutableListOf() }.addAll(r.quads)
            }
        }

        highlightMap
    }

    val currentSearchPageIndex = searchState.currentResult?.pageIndex

    // 多文件支持
    val currentDoc = documents.getOrNull(0) ?: documents.first()
    val currentPath = currentDoc.path ?: currentDoc.uri ?: ""
    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { viewportSize = it }
    ) {
        LaunchedEffect(currentPath) {
            withContext(Dispatchers.IO) {
                delay(20.milliseconds)
                Logger.d("init", "$viewportSize, reflow:$reflow, cropMode:$cropMode, $currentPath")
                if (!FileTypeUtils.isDocumentFile(currentPath)
                    && !FileTypeUtils.isImageFile(currentPath)
                    && !FileTypeUtils.isTiffFile(currentPath)
                ) {
                    loadingError = "document_open_failed"
                    decoder = null
                    return@withContext
                }
                try {
                    val newDecoder: ImageDecoder? = if (viewportSize == IntSize.Zero) {
                        null
                    } else {
                        if (documents.size > 1) {
                            isCropMode = CropMode.NONE
                            ImagesDecoder(documents)
                        } else {
                            if (FileTypeUtils.isDjvuFile(currentPath)) {
                                val djvuDecoder = DjvuDecoder(currentDoc)
                                djvuDecoder
                            } else if (FileTypeUtils.isDocumentFile(currentPath)) {
                                val pdfDecoder = PdfDecoder(currentDoc)

                                if (pdfDecoder.needsPassword) {
                                    showPasswordDialog = true
                                    isPasswordError = false
                                    decoder = pdfDecoder
                                    isNeedPass = true
                                    return@withContext
                                }

                                pdfDecoder
                            } else if (FileTypeUtils.isTiffFile(currentPath)) {
                                isCropMode = CropMode.NONE
                                val tiffDecoder = TiffDecoder(currentDoc)
                                tiffDecoder
                            } else {
                                isCropMode = CropMode.NONE
                                ImagesDecoder(documents)
                            }
                        }
                    }
                    if (newDecoder != null) {
                        newDecoder.size(viewportSize)
                        Logger.d(
                            "init.size",
                            "${newDecoder.imageSize.width}-${newDecoder.imageSize.height}"
                        )
                        decoder = newDecoder
                        loadingError = null
                    }
                } catch (e: Exception) {
                    Logger.d("文档加载失败", "$currentPath, 错误: ${e.message}")
                    loadingError = "document_open_failed"
                    decoder = null
                }
            }
        }

        // 处理密码输入
        fun handlePasswordEntered(password: String) {
            scope.launch {
                withContext(Dispatchers.IO) {
                    decoder?.let { pdfDecoder ->
                        val success = (pdfDecoder as PdfDecoder).authenticatePassword(password)
                        if (success) {
                            pdfDecoder.size(viewportSize)
                            loadingError = null
                            showPasswordDialog = false
                            isPasswordError = false
                            isNeedPass = false
                        } else {
                            // 密码错误，重新显示对话框并显示错误信息
                            showPasswordDialog = true
                            isPasswordError = true
                        }
                    }
                }
            }
        }

        // 处理密码对话框取消
        fun handlePasswordDialogDismiss() {
            showPasswordDialog = false
            isPasswordError = false
            onCloseDocument?.invoke()
        }

        // 显示密码输入对话框
        if (showPasswordDialog) {
            PasswordDialog(
                fileName = File(currentPath).name,
                onPasswordEntered = { password ->
                    handlePasswordEntered(password)
                },
                onDismiss = {
                    handlePasswordDialogDismiss()
                },
                isPasswordError = isPasswordError
            )
        }

        if (isNeedPass) {
        } else if (null == decoder) {
            if (loadingError != null) {
                // 显示错误信息
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = when (loadingError) {
                            "document_open_failed" -> stringResource(Res.string.document_open_failed)
                            else -> stringResource(Res.string.document_open_failed)
                        },
                        style = MaterialTheme.typography.headlineMedium,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = currentPath,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = stringResource(Res.string.support_format),
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(24.dp))
                    Button(
                        onClick = { onCloseDocument?.invoke() }
                    ) {
                        Text(stringResource(Res.string.close))
                    }
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator()
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        stringResource(Res.string.loading),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        } else {
            fun createList(decoder: ImageDecoder): MutableList<APage> {
                if (!decoder.aPageList.isNullOrEmpty()) {
                    return decoder.aPageList!!
                }
                val list = mutableListOf<APage>()
                for (i in 0 until decoder.originalPageSizes.size) {
                    val page = decoder.originalPageSizes[i]
                    val aPage = APage(i, page.width, page.height, 1f)
                    list.add(aPage)
                }
                return list
            }

            val list: MutableList<APage> = remember {
                createList(decoder!!)
            }
            // 工具栏显示状态 - 顶部工具栏始终显示，底部可以隐藏
            var showBottomToolbar by remember { mutableStateOf(true) }
            var showOutlineDialog by remember { mutableStateOf(false) }
            var showThumbnailDialog by remember { mutableStateOf(false) }
            var showManualCropDialog by remember { mutableStateOf(false) }

            var isVertical by remember { mutableStateOf(scrollOri.toInt() == Vertical) }
            var isReflow by remember { mutableStateOf(reflow == 1L) }
            var reflowWordSpacing by remember { mutableFloatStateOf(initialReflowWordSpacing) }
            var reflowFontSize by remember { mutableFloatStateOf(initialReflowFontSize) }
            var gestureMode by remember { mutableStateOf(GestureMode.VIEW) }

            var showQueueDialog by remember { mutableStateOf(false) }

            val hasOpenDialog = showQueueDialog || showOutlineDialog || showThumbnailDialog ||
                showManualCropDialog || showStyleDialog || showAIDialog ||
                showAddBookmarkDialog || showSearchResultDialog
            LaunchedEffect(hasOpenDialog, showSearchBar) {
                if (!hasOpenDialog && !showSearchBar) {
                    withFrameNanos { }
                    requestDocumentFocus()
                }
            }

            // 阅读时长追踪
            val readingTimeTracker = remember { ReadingTimeTracker() }

            // 对于单图片文件，根据尺寸自动调整滚动方向
            SideEffect(decoder) {
                decoder?.let { dec ->
                    if (documents.size == 1 &&
                        (FileTypeUtils.isTiffFile(currentPath) || FileTypeUtils.isImageFile(
                            currentPath
                        ))
                    ) {
                        if (dec.originalPageSizes.isNotEmpty()) {
                            val firstPageSize = dec.originalPageSizes[0]
                            val width = firstPageSize.width
                            val height = firstPageSize.height
                            Logger.d(
                                "isVertical",
                                "$isVertical, width:$width-$height, $currentPath"
                            )
                            // 如果图片的高度小于宽度的1/3，则切换为横向滚动
                            if (height < width / 3) {
                                isVertical = false
                            }
                        }
                    }
                }
            }

            // 阅读时长追踪 - 启动
            LaunchedEffect(currentPath) {
                if (FileTypeUtils.isDocumentFile(currentPath)) {
                    readingTimeTracker.startSession()
                    // 初始化统计数据
                    decoder?.let { dec ->
                        readingStatsViewModel.startSession(currentPath, dec.originalPageSizes.size)
                    }
                }
            }

            // 使用 derivedStateOf 来避免 orientation 变化时重新组合 DocumentView
            val orientation by remember { derivedStateOf { if (isVertical) Vertical else Horizontal } }
            val currentPage by remember { derivedStateOf { currentPageRef.intValue } }
            var pageCount by remember { mutableIntStateOf(list.size) }

            // 正在朗读的页面索引
            var speakingPageIndex by remember { mutableStateOf<Int?>(null) }

            var jumpIntent by remember {
                mutableStateOf(
                    when {
                        progressPage != null && (initialPageOffsetX != null || initialScrollX != 0L || initialScrollY != 0L) ->
                            JumpIntent(progressPage, JumpMode.PageRestore)

                        progressPage != null ->
                            JumpIntent(progressPage, JumpMode.PageNavigation)

                        else -> JumpIntent(0, JumpMode.PageRestore)
                    }
                )
            }

            var columnCount by remember { mutableIntStateOf(1) }

            // 切换重排模式时，以当前页码为目标，避免回到第一页
            fun toggleReflow() {
                val page = currentPageRef.intValue
                jumpIntent = JumpIntent(page, JumpMode.PageNavigation)
                isReflow = !isReflow
            }

            // 搜索辅助函数 - 必须在performSearch之前定义
            fun goToSearchResult(index: Int) {
                val state = bookmarkViewModel.searchState.value
                if (index < 0 || index >= state.results.size) return

                val result = state.results[index]
                bookmarkViewModel.goToSearchResult(index)

                // 计算搜索结果在页面中的Y坐标（取第一个quad的顶部）
                // 减去80dp避免被工具栏覆盖
                val offsetY = result.quads.firstOrNull()?.ul?.y?.let { y ->
                    (y - 80f).coerceAtLeast(0f)
                }

                // 跳转到结果所在页面，带上精确偏移
                jumpIntent = JumpIntent(
                    page = result.pageIndex,
                    mode = JumpMode.PageNavigation,
                    offsetY = offsetY
                )
            }

            // 设置TTS进度监听器
            SideEffect(speechService) {
                speechService.setProgressListener(object : TtsProgressListener {
                    override fun onStart(bean: ReflowBean) {
                        // Segment开始朗读，更新speakingPageIndex和跳转
                        val newPageStr = bean.page?.split("-")?.firstOrNull()
                        val newPage = newPageStr?.toIntOrNull()
                        Logger.d(
                            "TTS",
                            "onStart - page: ${bean.page}, newPage: $newPage, currentPage: $currentPage"
                        )
                        if (newPage != null) {
                            scope.launch {
                                speakingPageIndex = newPage
                                if (newPage != currentPage && newPage != jumpIntent.page) {
                                    jumpIntent = JumpIntent(newPage, JumpMode.PageNavigation)
                                }
                            }
                        }
                    }

                    override fun onDone(bean: ReflowBean) {
                        // Segment完成
                        val newPageStr = bean.page?.split("-")?.firstOrNull()
                        val newPage = newPageStr?.toIntOrNull()
                        Logger.d(
                            "TTS",
                            "onDone - page: ${bean.page}, newPage: $newPage, currentPage: $currentPage"
                        )
                    }

                    override fun onFinish() {
                        // 朗读完成
                        Logger.d("TTS", "onFinish")
                        scope.launch {
                            speakingPageIndex = null
                        }
                    }
                })
            }

            // 监听朗读状态
            LaunchedEffect(speechService) {
                speechService.isSpeakingFlow.collect { speaking ->
                    if (!speaking) {
                        speakingPageIndex = null
                    }
                }
            }

            val annotationManager = remember(documents.map { it.path ?: it.uri ?: "" }) {
                var absolutePath = ""
                if (documents.size == 1) {
                    val first = documents[0].path ?: documents[0].uri ?: ""
                    if (FileTypeUtils.isDocumentFile(first)) {
                        absolutePath = first
                    }
                }
                AnnotationManager(absolutePath)
            }

            // 清理资源
            DisposableEffect(currentPath) {
                onDispose {
                    Logger.d("CustomView.onDispose", "$currentPath, $decoder")
                    decoder?.close()
                    if (speechService is TtsQueueService) {
                        speechService.setProgressListener(null)
                        speechService.destroy()
                    } else {
                        speechService.stop()
                    }

                    // 重置BookmarkViewModel的所有数据
                    bookmarkViewModel.resetAll()

                    // 保存阅读统计
                    if (FileTypeUtils.isDocumentFile(currentPath)) {
                        val sessionDuration = readingTimeTracker.pauseSession()
                        val annotationCount = annotationManager.annotations.values.sumOf { it.size }
                        val bookmarkCount = bookmarkViewModel.currentPathBookmarks.value.size
                        readingStatsViewModel.endSession(
                            path = currentPath,
                            sessionDuration = sessionDuration,
                            currentPage = currentPageRef.intValue,
                            annotationCount = annotationCount,
                            bookmarkCount = bookmarkCount
                        )
                    }
                }
            }

            Column(
                modifier = Modifier.fillMaxSize()
            ) {
                // 顶部工具栏 - 始终显示
                ToolbarContent(
                    isVertical = isVertical,
                    onOrientationChange = { isVertical = !isVertical },
                    onCloseDocument = onCloseDocument,
                    paths = documents,
                    currentPath = currentPath,
                    speechService = speechService,
                    currentPage = currentPage,
                    columnCount = columnCount,
                    decoder = decoder!!,
                    onGestureModeChange = { mode -> gestureMode = mode },
                    gestureMode = gestureMode,
                    cropMode = isCropMode,
                    onCropModeSelected = { mode ->
                        if (mode == CropMode.MANUAL) {
                            val hasManual = list.any { it.manualCropBounds != null }
                            if (isCropMode == CropMode.MANUAL || !hasManual) {
                                showManualCropDialog = true
                            } else {
                                isCropMode = CropMode.MANUAL
                            }
                        } else {
                            isCropMode = mode
                        }
                    },
                    onOutlineDialogShow = { showOutlineDialog = true },
                    onAIDialogShow = { showAIDialog = true },
                    onBookmarkDialogShow = { showAddBookmarkDialog = true },
                    onSearchBarShow = { showSearchBar = !showSearchBar },
                    onStyleDialogShow = { showStyleDialog = true },
                    onQueueDialogShow = { showQueueDialog = true },
                    onThumbnailDialogShow = { showThumbnailDialog = true },
                    onColumnCountChanged = { columnCount = it },
                    scope = scope,
                    onStartSpeaking = { page, dec, binder ->
                        scope.launch {
                            speakingPageIndex = page
                            speakFromCurrentPage(page, decoder!!, speechService, currentPath)
                            if (!speechService.isSpeaking()) {
                                showQueueDialog = false
                                speakingPageIndex = null
                            }
                        }
                    },
                    vZoom = vZoom,
                    onZoomChange = { zoom ->
                        vZoom = zoom
                    },
                    isReflow = isReflow,
                    onToggleReflow = { toggleReflow() },
                    onRequestDocumentFocus = requestDocumentFocus,
                )

                // 队列列表弹窗
                if (showQueueDialog) {
                    QueueDialog(
                        decoder!!.cacheBean,
                        currentSpeakingPage = speechService.getCurrentReflowBean()?.page?.split("-")
                            ?.firstOrNull() ?: jumpIntent.page.toString(),
                        count = 30,
                        onDismiss = { showQueueDialog = false },
                        onItemClick = { reflowBean ->
                            showQueueDialog = false

                            // 从选中的页面重新开始朗读
                            reflowBean.page?.let { pageStr ->
                                val targetPageStr = pageStr.split("-").firstOrNull()
                                val targetPage = targetPageStr?.toIntOrNull() ?: 0
                                // 跳转到目标页面
                                jumpIntent = JumpIntent(targetPage, JumpMode.PageNavigation)

                                scope.launch {
                                    speechService.stop()

                                    // 等待一小段时间确保停止操作完成
                                    delay(500)

                                    speakingPageIndex = targetPage
                                    speakFromCurrentPage(targetPage, decoder!!, speechService)
                                    if (!speechService.isSpeaking()) {
                                        speakingPageIndex = null
                                    }
                                }
                            }
                        }
                    )
                }

                // 文档视图 - 占据剩余空间
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clipToBounds() // 确保内容不会绘制到边界外
                ) {
                    if (isReflow && FileTypeUtils.isDocumentFile(currentPath)) {
                        // Reflow视图
                        ReflowView(
                            decoder = decoder!!,
                            pageCount = pageCount,
                            currentPath = currentPath,
                            onSaveDocument = onSaveDocument,
                            onDoubleTapToolbar = { showBottomToolbar = !showBottomToolbar },
                            onPageChanged = { page ->
                                currentPageRef.intValue = page
                            },
                            onTapNonPageArea = { clickedPageIndex ->
                                if (showBottomToolbar) {
                                    showBottomToolbar = false
                                } else {
                                    scope.launch {
                                        toaster.show(
                                            message = getString(Res.string.current_page)
                                                .format(clickedPageIndex + 1, pageCount),
                                            type = ToastType.Error,
                                        )
                                    }
                                }
                            },
                            jumpToPage = jumpIntent.page,
                            initialPage = currentPageRef.intValue,
                            initialScrollX = initialScrollX,
                            initialScrollY = initialScrollY,
                            initialZoom = vZoom,
                            initialOrientation = orientation,
                            reflow = 1L,
                            wordSpacing = reflowWordSpacing,
                            fontSize = reflowFontSize,
                        )
                    } else {
                        DesktopDocumentView(
                            list = list,
                            decoder = decoder!!,
                            jumpToPage = jumpIntent.page,
                            jumpMode = jumpIntent.mode,
                            jumpOffsetY = jumpIntent.offsetY,
                            initialOrientation = orientation,
                            columnCount = columnCount,
                            onSaveDocument = onSaveDocument,
                            onCloseDocument = {
                                Logger.d("onCloseDocument.isReflow", "$isReflow")
                                if (!isReflow) {
                                    onCloseDocument?.invoke()
                                }
                            }, // 只在非重排模式下传递关闭回调
                            onDoubleTapToolbar = { showBottomToolbar = !showBottomToolbar },
                            onPageChanged = { page ->
                                currentPageRef.intValue = page
                            },
                            onTapNonPageArea = { clickedPageIndex ->
                                // 点击非翻页区域时隐藏底部工具栏
                                if (showBottomToolbar) {
                                    showBottomToolbar = false
                                } else {
                                    // 如果底部工具栏已经隐藏，则显示toast
                                    scope.launch {
                                        toaster.show(
                                            message = getString(Res.string.current_page)
                                                .format(clickedPageIndex + 1, pageCount),
                                            type = ToastType.Error,
                                        )
                                    }
                                }
                            },
                            initialScrollX = initialScrollX,
                            initialScrollY = initialScrollY,
                            initialPageOffsetX = initialPageOffsetX,
                            initialPageOffsetY = initialPageOffsetY,
                            zoom = vZoom,
                            cropMode = isCropMode,
                            manualCropRect = manualCropRect,
                            manualCropSameParityIndex = manualCropSameParityIndex,
                            onManualCropApplied = {
                                val path = currentDoc.path ?: currentDoc.uri ?: ""
                                scope.launch(Dispatchers.IO) {
                                    APageSizeLoader.savePageSizeToFile(
                                        CropMode.MANUAL,
                                        path,
                                        currentDoc.fileSize,
                                        list,
                                        FontCSSGenerator.getStyleFingerprint()
                                    )
                                }
                                manualCropRect = null
                                manualCropSameParityIndex = null
                            },
                            speakingPageIndex = speakingPageIndex,
                            gestureMode = gestureMode,
                            pathConfig = pathConfig,
                            annotationManager = annotationManager,
                            currentPath = currentPath,
                            searchHighlightQuads = searchHighlightQuads,
                            currentSearchPageIndex = currentSearchPageIndex,
                            styleRequest = styleRequest,
                            onStyleApplied = { newPageCount, newPageIndex ->
                                pageCount = newPageCount
                                currentPageRef.intValue = newPageIndex
                                styleRequest = null
                            },
                            closeDecoderOnShutdown = false,
                            focusRequester = documentFocusRequester,
                        )
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = gestureMode == GestureMode.DRAW,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                    ) {
                        DrawingToolbar(
                            annotationManager = annotationManager,
                            pathConfig = pathConfig,
                            onClose = { config ->
                                pathConfig = config
                            }
                        )
                    }

                    // 搜索栏 - 在画线工具条下方
                    androidx.compose.animation.AnimatedVisibility(
                        visible = showSearchBar,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = if (gestureMode == GestureMode.DRAW) 48.dp else 0.dp)
                    ) {
                        SearchBar(
                            searchState = searchState,
                            onQueryChange = { query ->
                                bookmarkViewModel.updateSearchQuery(query)
                            },
                            onSearch = {
                                decoder?.let { dec ->
                                    bookmarkViewModel.performSearch(searchState.query, dec)
                                    // 如果有结果，跳转到第一个结果
                                    scope.launch {
                                        delay(100) // 等待搜索完成
                                        val state = bookmarkViewModel.searchState.value
                                        if (state.results.isNotEmpty()) {
                                            goToSearchResult(0)
                                        }
                                    }
                                }
                            },
                            onPrevious = {
                                bookmarkViewModel.goToPreviousResult()
                                val state = bookmarkViewModel.searchState.value
                                if (state.currentIndex >= 0) {
                                    goToSearchResult(state.currentIndex)
                                }
                            },
                            onNext = {
                                bookmarkViewModel.goToNextResult()
                                val state = bookmarkViewModel.searchState.value
                                if (state.currentIndex >= 0) {
                                    goToSearchResult(state.currentIndex)
                                }
                            },
                            onShowResultList = {
                                showSearchResultDialog = true
                            },
                            onClose = {
                                showSearchBar = false
                                bookmarkViewModel.resetSearch()
                            }
                        )
                    }

                    // 大纲弹窗（最上层）- 只有单文档文件才显示
                    if (showOutlineDialog && FileTypeUtils.shouldShowOutline(documents)) {
                        val outlineList = decoder?.outlineItems ?: emptyList()
                        OutlineDialog(
                            currentPage = currentPage,
                            currentPath = currentPath,
                            outlineList = outlineList,
                            annotationManager = annotationManager,
                            bookmarkViewModel = bookmarkViewModel,
                            aiViewModel = aiViewModel,
                            onOutlineClick = { item ->
                                jumpIntent = JumpIntent(item.page, JumpMode.PageNavigation)
                                showOutlineDialog = false
                            },
                            onAnnotationClick = { pageIndex ->
                                jumpIntent = JumpIntent(pageIndex, JumpMode.PageNavigation)
                                showOutlineDialog = false
                            },
                            onBookmarkClick = { bookmark ->
                                jumpIntent = JumpIntent(bookmark.pageIndex, JumpMode.PageNavigation)
                                showOutlineDialog = false
                            },
                            onEditBookmark = { bookmark ->
                                showAddBookmarkDialog = true
                            },
                            onAIConversationClick = { pageIndex ->
                                jumpIntent = JumpIntent(pageIndex, JumpMode.PageNavigation)
                                showOutlineDialog = false
                            },
                            onDismiss = { showOutlineDialog = false },
                        )
                    }

                    // 底部SeekBar - 覆盖在文档上方
                    androidx.compose.animation.AnimatedVisibility(
                        visible = showBottomToolbar,
                        modifier = Modifier.align(Alignment.BottomCenter)
                    ) {
                        Surface(
                            color = Color(0xCC222222),
                            modifier = Modifier
                                .fillMaxWidth()
                                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 4.dp) // 减小垂直padding
                            ) {
                                Text(
                                    text = "${currentPage + 1} / $pageCount",
                                    color = Color.White,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.align(Alignment.CenterHorizontally)
                                )
                                ThinSeekBar(
                                    currentPage = currentPage,
                                    pageCount = pageCount,
                                    onJumpPage = { targetPage ->
                                        if (targetPage != currentPage && targetPage >= 0 && targetPage < pageCount) {
                                            jumpIntent =
                                                JumpIntent(targetPage, JumpMode.PageNavigation)
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }

                    if (showThumbnailDialog) {
                        ThumbnailDialog(
                            currentPage,
                            list,
                            decoder!!,
                            onPageClick = { page ->
                                jumpIntent = JumpIntent(page, JumpMode.PageNavigation)
                                showThumbnailDialog = false
                            },
                            onDismiss = { showThumbnailDialog = false },
                        )
                    }

                    if (showManualCropDialog && list.isNotEmpty()) {
                        val pageIndex = currentPage.coerceIn(0, list.lastIndex)
                        val aPage = list[pageIndex]
                        ManualCropDialog(
                            page = aPage,
                            decoder = decoder!!,
                            initialCrop = aPage.manualCropBounds ?: aPage.autoCropBounds,
                            onConfirm = { rect, sameParityOnly ->
                                manualCropRect = rect
                                manualCropSameParityIndex = if (sameParityOnly) aPage.index else null
                                isCropMode = CropMode.MANUAL
                                showManualCropDialog = false
                            },
                            onDismiss = { showManualCropDialog = false }
                        )
                    }

                    if (showStyleDialog) {
                        ReflowStyleDialog(
                            fontSize = styleFontSize,
                            fontWeight = styleFontWeight,
                            marginEnabled = styleMarginEnabled,
                            showFont = false,
                            onFontSizeChange = {
                                styleFontSize = it
                                submitReflowStyle(immediate = false)
                            },
                            onFontWeightChange = {
                                styleFontWeight = it
                                submitReflowStyle(immediate = false)
                            },
                            onMarginChange = {
                                styleMarginEnabled = it
                                submitReflowStyle(immediate = true)
                            },
                            onDismiss = { showStyleDialog = false }
                        )
                    }

                    // AI对话框
                    if (showAIDialog) {
                        AIPageDialog(
                            currentPath = currentPath,
                            pageIndex = currentPage,
                            decoder = decoder!!,
                            aiViewModel = aiViewModel,
                            onDismiss = { showAIDialog = false },
                            onShowToast = { message ->
                                scope.launch {
                                    toaster.show(message, type = ToastType.Info)
                                }
                            }
                        )
                    }

                    // 添加/编辑书签对话框
                    if (showAddBookmarkDialog) {
                        AddBookmarkDialog(
                            pageIndex = currentPage,
                            bookmarks = bookmarkViewModel.currentPathBookmarks.value,
                            onSave = { existingBookmark, title, note, color ->
                                if (existingBookmark != null) {
                                    // 更新现有书签
                                    existingBookmark.apply {
                                        this.title = title
                                        this.note = note
                                        this.color = color
                                    }
                                    bookmarkViewModel.updateBookmark(existingBookmark)
                                } else {
                                    // 添加新书签
                                    bookmarkViewModel.addBookmark(
                                        path = currentPath,
                                        pageIndex = currentPage,
                                        title = title,
                                        note = note,
                                        color = color
                                    )
                                }
                            },
                            onDismiss = {
                                showAddBookmarkDialog = false
                            }
                        )
                    }

                    // 搜索结果列表弹窗
                    if (showSearchResultDialog && searchState.hasResults) {
                        com.archko.reader.viewer.dialog.SearchResultDialog(
                            query = searchState.query,
                            results = searchState.results,
                            currentIndex = searchState.currentIndex,
                            onResultClick = { index ->
                                goToSearchResult(index)
                                showSearchResultDialog = false
                            },
                            onDismiss = { showSearchResultDialog = false }
                        )
                    }
                }
            }
        }

        Toaster(
            state = toaster,
            maxVisibleToasts = 1,
            alignment = Alignment.Center,
        )
    }
}

suspend fun speakFromCurrentPage(
    startPage: Int,
    imageDecoder: ImageDecoder,
    speechService: SpeechService,
    docPath: String = ""
) {
    if (speechService.isSpeaking()) {
        Logger.d("TTS", "正在朗读，停止当前朗读")
        speechService.stop()
        return
    }

    withContext(Dispatchers.IO) {
        try {
            speechService.clearQueue()

            val totalPages = imageDecoder.originalPageSizes.size
            var cacheBean = imageDecoder.cacheBean
            if (cacheBean == null) {
                cacheBean = ReflowCacheLoader.loadReflowFromFile(
                    totalPages,
                    docPath
                )
            }

            if (cacheBean != null) {
                imageDecoder.cacheBean = cacheBean
                Logger.d("TTS", "从缓存获取文本，从第${startPage + 1}页开始")
                val cachedTexts = ReflowCacheLoader.getTextsFromPage(
                    cacheBean,
                    startPage
                )

                for (pageText in cachedTexts) {
                    speechService.addToQueue(pageText)
                }

                val queueSize = speechService.getQueueSize()
                Logger.d("TTS", "从缓存添加完成,队列中共有$queueSize 个文本段落")
            } else {
                try {
                    val reflowBean = imageDecoder.decodeReflowSinglePage(startPage)
                    if (reflowBean != null) {
                        speechService.addToQueue(reflowBean)
                        Logger.d("TTS", "当前页解析完成，立即开始朗读")
                    }
                } catch (e: Exception) {
                    Logger.d("TTS", "当前页解析失败: ${e.message}")
                    speechService.addToQueue(
                        ReflowBean(
                            data = getString(Res.string.speech_page_parse_failed),
                            type = ReflowBean.TYPE_STRING,
                            page = startPage.toString()
                        )
                    )
                }

                try {
                    Logger.d("TTS", "开始后台解析整个文档，共${totalPages}页")
                    val allTexts = imageDecoder.decodeReflowAllPages()

                    cacheBean = ReflowCacheLoader.saveReflowToFile(
                        totalPages,
                        docPath,
                        allTexts
                    )
                    imageDecoder.cacheBean = cacheBean

                    for (pageIndex in (startPage + 1) until allTexts.size) {
                        val pageText = allTexts[pageIndex]
                        speechService.addToQueue(pageText)
                    }

                    val queueSize = speechService.getQueueSize()
                    Logger.d("TTS", "解析完成，队列中共有$queueSize 个文本段落")
                } catch (e: Exception) {
                    Logger.d("TTS", "解析失败: ${e.message}")
                }
            }
        } catch (e: Exception) {
            Logger.d("TTS", "朗读初始化失败: ${e.message}")
            speechService.addToQueue(
                ReflowBean(
                    data = getString(Res.string.speech_text_decode_failed),
                    type = ReflowBean.TYPE_STRING,
                    page = startPage.toString()
                )
            )
        }
    }
}
