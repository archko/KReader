package com.archko.reader.viewer

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.archko.reader.pdf.cache.APageSizeLoader
import com.archko.reader.pdf.cache.CustomImageFetcher
import com.archko.reader.pdf.cache.ReflowCacheLoader
import com.archko.reader.pdf.entity.CropMode
import com.archko.reader.pdf.entity.CustomImageData
import com.archko.reader.pdf.entity.DocumentInfo
import com.archko.reader.pdf.entity.Recent
import com.archko.reader.pdf.util.FileTypeUtils
import com.archko.reader.pdf.util.getAbsolutePath
import com.archko.reader.pdf.util.inferName
import com.archko.reader.pdf.viewmodel.AIViewModel
import com.archko.reader.pdf.viewmodel.BackupViewModel
import com.archko.reader.pdf.viewmodel.BookmarkViewModel
import com.archko.reader.pdf.viewmodel.PdfViewModel
import com.archko.reader.pdf.viewmodel.ReadingStatsViewModel
import com.archko.reader.viewer.dialog.BookInfoDialog
import com.archko.reader.pdf.util.Logger
import com.dokar.sonner.ToastType
import com.dokar.sonner.Toaster
import com.dokar.sonner.rememberToasterState
import com.mohamedrejeb.calf.picker.FilePickerFileType
import com.mohamedrejeb.calf.picker.FilePickerSelectionMode
import com.mohamedrejeb.calf.picker.rememberFilePickerLauncher
import kotlinx.coroutines.launch
import kreader.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import java.io.File

data class OpenDocRequest(val documents: List<DocumentInfo>, val page: Int?)

@Composable
fun FileScreen(
    viewModel: PdfViewModel,
    backupViewModel: BackupViewModel,
    aiViewModel: AIViewModel,
    bookmarkViewModel: BookmarkViewModel,
    readingStatsViewModel: ReadingStatsViewModel,
    initialFilePath: String? = null,
    modifier: Modifier = Modifier,
    onShowBottomBarChanged: (Boolean) -> Unit = {}
) {
    Theme {
        val toaster = rememberToasterState()
        val scope = rememberCoroutineScope()
        val fileNotFoundMessage = stringResource(Res.string.file_not_found)
        val recentList by viewModel.recentList.collectAsState()
        val hasMoreData by viewModel.hasMoreData.collectAsState()
        val isLoading by viewModel.isLoading.collectAsState()
        var openDocRequest by remember { mutableStateOf<OpenDocRequest?>(null) }
        var showSettingDialog by remember { mutableStateOf(false) }
        var showDirectoryDialog by remember { mutableStateOf(false) }
        var pendingImagePath by remember { mutableStateOf<String?>(null) }
        var showBookInfoDialog by remember { mutableStateOf<Recent?>(null) }

        val gridState = rememberLazyGridState()

        SideEffect(Unit) {
            if (recentList.isEmpty()) {
                viewModel.loadRecents()
            }
        }

        // 确认对话框
        if (showDirectoryDialog) {
            AlertDialog(
                onDismissRequest = {
                    showDirectoryDialog = false
                    pendingImagePath = null
                },
                title = { Text(stringResource(Res.string.browse_directory_title)) },
                text = { Text(stringResource(Res.string.browse_directory_message)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            showDirectoryDialog = false
                            pendingImagePath?.let { imagePath ->
                                scope.launch {
                                    // 扫描整个目录
                                    val imageFile = File(imagePath)
                                    val parentDir = imageFile.parentFile
                                    if (parentDir != null && parentDir.exists()) {
                                        val allImageFiles = mutableListOf<File>()

                                        // 只扫描当前目录层级，不递归子目录
                                        parentDir.listFiles()?.forEach { file ->
                                            if (FileTypeUtils.isValidImageFile(file)) {
                                                allImageFiles.add(file)
                                            }
                                        }

                                        if (allImageFiles.isNotEmpty()) {
                                            // 按修改日期倒序排列，最新修改的在最前面
                                            allImageFiles.sortByDescending { it.lastModified() }

                                            val docs = allImageFiles.map { DocumentInfo(path = it.absolutePath, fileSize = it.length()) }
                                            openDocRequest = OpenDocRequest(docs, 0)
                                        }
                                    } else {
                                        // 如果父目录不存在，只打开当前图片
                                        openDocRequest = OpenDocRequest(listOf(DocumentInfo(path = imagePath, fileSize = File(imagePath).length())), 0)
                                    }
                                }
                            }
                            pendingImagePath = null
                        }
                    ) {
                        Text(stringResource(Res.string.confirm))
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            showDirectoryDialog = false
                            pendingImagePath?.let { imagePath ->
                                // 只打开单个图片
                                openDocRequest = OpenDocRequest(
                                    listOf(
                                        DocumentInfo(
                                            path = imagePath,
                                            fileSize = File(imagePath).length()
                                        )
                                    ), 0
                                )
                            }
                            pendingImagePath = null
                        }
                    ) {
                        Text(stringResource(Res.string.cancel))
                    }
                }
            )
        }

        // 书本信息对话框
        showBookInfoDialog?.let { recent ->
            BookInfoDialog(
                recent = recent,
                readingStatsViewModel = readingStatsViewModel,
                bookmarkViewModel = bookmarkViewModel,
                onDismiss = { showBookInfoDialog = null },
                onRead = { bookRecent ->
                    val path = getAbsolutePath(bookRecent.path)
                    val file = File(path)
                    if (file.exists()) {
                        scope.launch {
                            val docInfo = DocumentInfo(path = file.absolutePath, fileSize = file.length())
                            val docs = listOf(docInfo)
                            if (FileTypeUtils.shouldSaveProgress(docs)) {
                                viewModel.getRecent(bookRecent.path!!)
                                val startPage = viewModel.recent?.page?.toInt() ?: 0
                                openDocRequest = OpenDocRequest(docs, startPage)
                            } else {
                                openDocRequest = OpenDocRequest(docs, 0)
                            }
                        }
                    }
                    showBookInfoDialog = null
                }
            )
        }

        // 监听文件路径变化
        LaunchedEffect(initialFilePath) {
            initialFilePath?.let { filePath ->
                Logger.d("FileScreen", "处理文件路径: $filePath")
                val file = File(filePath)
                Logger.d("FileScreen", "文件是否存在: ${file.exists()}")

                val path = file.absolutePath
                if (file.exists() && (FileTypeUtils.isImageFile(path)
                            || FileTypeUtils.isDocumentFile(path)
                            || FileTypeUtils.isTiffFile(path))
                ) {
                    Logger.d("FileScreen", "文件类型支持，准备打开")
                    // 检查是否有历史记录，如果有则使用历史记录的页码，否则从第0页开始
                    viewModel.getRecent(path)
                    val startPage = viewModel.recent?.page?.toInt() ?: 0
                    Logger.i("FileScreen", "开始页码: $startPage")
                    openDocRequest = OpenDocRequest(listOf(DocumentInfo(path = path, fileSize = file.length())), startPage)
                    Logger.d("FileScreen", "已设置打开文档请求")
                } else {
                    Logger.w("FileScreen", "文件不存在或类型不支持")
                    toaster.show(
                        message = getString(Res.string.unsupported_document, path),
                        type = ToastType.Error,
                    )
                }
            }
        }

        Surface(
            modifier = modifier
                .fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            if (openDocRequest == null) {
                onShowBottomBarChanged(true)
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 10.dp)
                ) {
                    val pickerLauncher = rememberFilePickerLauncher(
                        type = FilePickerFileType.All,
                        selectionMode = FilePickerSelectionMode.Single
                    ) { files ->
                        scope.launch {
                            files.singleOrNull()?.let { file ->
                                val fileObj = file.file
                                val path = fileObj.absolutePath
                                if (!FileTypeUtils.isImageFile(path)
                                    && !FileTypeUtils.isDocumentFile(path)
                                    && !FileTypeUtils.isTiffFile(path)
                                ) {
                                    toaster.show(
                                        message = getString(Res.string.unsupported_document, path),
                                        type = ToastType.Error,
                                    )
                                    return@launch
                                }

                                if (FileTypeUtils.isImageFile(path)) {
                                    // 如果是图片文件，弹出对话框询问是否扫描目录
                                    pendingImagePath = path
                                    showDirectoryDialog = true
                                } else {
                                    // 如果是文档文件，直接打开
                                    val docInfo = DocumentInfo(path = path, fileSize = fileObj.length())
                                    val docs = listOf(docInfo)
                                    if (FileTypeUtils.shouldSaveProgress(docs)) {
                                        viewModel.getRecent(path)
                                        val startPage = viewModel.recent?.page?.toInt() ?: 0
                                        openDocRequest = OpenDocRequest(docs, startPage)
                                    } else {
                                        openDocRequest = OpenDocRequest(docs, 0)
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 32.dp)
                    ) {
                        if (recentList.isNotEmpty()) {
                            Button(
                                onClick = { viewModel.clear() },
                                modifier = Modifier.padding(start = 8.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                )
                            ) {
                                Text(stringResource(Res.string.clear_history))
                            }
                        }
                        Button(
                            onClick = pickerLauncher::launch,
                            modifier = Modifier.padding(start = 16.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            )
                        ) {
                            Text(stringResource(Res.string.select_pdf))
                        }
                        Button(
                            onClick = { showSettingDialog = true },
                            modifier = Modifier.padding(start = 16.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            )
                        ) {
                            Text(stringResource(Res.string.setting))
                        }
                    }

                    if (recentList.isNotEmpty()) {
                        // 监听滚动到底部自动加载更多
                        LaunchedEffect(gridState) {
                            snapshotFlow { gridState.layoutInfo.visibleItemsInfo }
                                .collect { visibleItems ->
                                    if (visibleItems.isNotEmpty()) {
                                        val lastVisibleItem = visibleItems.last()
                                        val totalItems = recentList.size

                                        // 当滚动到最后几个项目时，自动加载更多
                                        if (lastVisibleItem.index >= totalItems - 3 && hasMoreData && !isLoading) {
                                            viewModel.loadMoreRecents()
                                        }
                                    }
                                }
                        }

                        LazyVerticalGrid(
                            state = gridState,
                            columns = GridCells.Adaptive(160.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            // 顶部间距 - 占满一行
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Spacer(modifier = Modifier.height(0.dp))
                            }

                            items(
                                count = recentList.size,
                                key = { index -> recentList[index].path ?: "$index" }
                            ) { i ->
                                RecentItem(
                                    recent = recentList[i],
                                    onClick = {
                                        val path = getAbsolutePath(it.path)
                                        val file = File(path)
                                        if (file.exists()) {
                                            scope.launch {
                                                val docInfo = DocumentInfo(path = file.absolutePath, fileSize = file.length())
                                                val docs = listOf(docInfo)
                                                if (FileTypeUtils.shouldSaveProgress(docs)) {
                                                    viewModel.getRecent(it.path!!)
                                                    val startPage =
                                                        viewModel.recent?.page?.toInt() ?: 0
                                                    openDocRequest =
                                                        OpenDocRequest(docs, startPage)
                                                } else {
                                                    openDocRequest = OpenDocRequest(docs, 0)
                                                }
                                            }
                                        } else {
                                            toaster.show(
                                                message = fileNotFoundMessage,
                                                type = ToastType.Error,
                                            )
                                        }
                                    },
                                    onInfo = { recent ->
                                        showBookInfoDialog = recent
                                    },
                                    onDelete = {
                                        viewModel.deleteRecent(recentList[i])
                                    },
                                    onDeleteCache = {
                                        // 异步删除缓存文件
                                        scope.launch {
                                            val path = getAbsolutePath(recentList[i].path)
                                            CustomImageFetcher.deleteCache(path)
                                            APageSizeLoader.deletePageSizeFromFile(path)
                                            ReflowCacheLoader.deleteReflowCache(File(path))
                                        }
                                    }
                                )
                            }

                            // 加载更多按钮 - 占满一行
                            if (hasMoreData) {
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 16.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (isLoading) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(24.dp),
                                                strokeWidth = 2.dp
                                            )
                                        } else {
                                            Button(
                                                onClick = { viewModel.loadMoreRecents() },
                                                modifier = Modifier.padding(horizontal = 16.dp)
                                            ) {
                                                Text(
                                                    text = stringResource(Res.string.load_more),
                                                    color = MaterialTheme.colorScheme.onBackground
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Spacer(modifier = Modifier.height(8.dp))
                            }
                        }
                    }
                }
            } else {
                onShowBottomBarChanged(false)
                CustomView(
                    documents = openDocRequest!!.documents,
                    progressPage = openDocRequest!!.page,
                    onSaveDocument = { page, pageCount, zoom, scrollX, scrollY, scrollOri, reflow, crop, pageOffsetX, pageOffsetY ->
                        viewModel.updateRecent(
                            page = page.toLong(),
                            pageCount = pageCount.toLong(),
                            zoom = zoom,
                            crop = crop,
                            scrollX,
                            scrollY,
                            scrollOri,
                            reflow,
                            pageOffsetX = pageOffsetX,
                            pageOffsetY = pageOffsetY,
                            screenOrientation = 0L,
                        )
                    },
                    onCloseDocument = {
                        openDocRequest = null
                    },
                    initialScrollX = viewModel.recent?.scrollX ?: 0L,
                    initialScrollY = viewModel.recent?.scrollY ?: 0L,
                    initialPageOffsetX = viewModel.recent?.pageOffsetX,
                    initialPageOffsetY = viewModel.recent?.pageOffsetY,
                    initialZoom = viewModel.recent?.zoom ?: 1.0,
                    initialReflowWordSpacing = viewModel.recent?.reflowWordSpacing ?: 0.1f,
                    initialReflowFontSize = viewModel.recent?.reflowFontSize ?: 0.9f,
                    scrollOri = viewModel.recent?.scrollOri ?: 0,
                    reflow = viewModel.recent?.reflow ?: 0L,
                    cropMode = viewModel.recent?.crop?.toInt() ?: CropMode.NONE,
                    bookmarkViewModel = bookmarkViewModel,
                    readingStatsViewModel = readingStatsViewModel,
                    aiViewModel = aiViewModel,
                )
            }
        }
        if (showSettingDialog) {
            SettingScreen(
                backupViewModel,
                aiViewModel,
                onDismiss = { showSettingDialog = false }
            )
        }

        Toaster(
            state = toaster,
            maxVisibleToasts = 1,
            alignment = Alignment.Center,
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun RecentItem(
    recent: Recent,
    onClick: (Recent) -> Unit,
    onInfo: (Recent) -> Unit,
    onDelete: (Recent) -> Unit,
    onDeleteCache: (Recent) -> Unit
) {
    var showMenu by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .onPointerEvent(PointerEventType.Press) { event ->
                val button = event.button
                if (button == PointerButton.Primary) {
                    onClick(recent)
                } else if (button == PointerButton.Secondary) {
                    showMenu = true
                }
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1.0f / 1.3f)
        ) {
            val leftWidth = 15.dp  // 书脊宽度
            val topHeight = 10.dp  // 顶部厚度

            // 1. 底层封面图：向下和向右偏移，留出位置
            AsyncImage(
                model = recent.path?.let { CustomImageData(getAbsolutePath(it), 160, 200) },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .matchParentSize()
                    .padding(start = leftWidth, top = topHeight),
                alignment = Alignment.Center
            )

            // 2. 顶部厚度条
            Image(
                painter = painterResource(Res.drawable.components_thumbnail_top),
                contentDescription = null,
                contentScale = ContentScale.FillBounds, // 强制填满容器，防止缩放缝隙
                modifier = Modifier
                    .align(Alignment.TopEnd) // 靠右对齐
                    .fillMaxWidth()
                    .height(topHeight)
                    .padding(start = leftWidth) // 给左侧“角”留出位置
            )

            // 3. 左侧书脊条
            Image(
                painter = painterResource(Res.drawable.components_thumbnail_left),
                contentDescription = null,
                contentScale = ContentScale.FillBounds, // 强制填满容器
                modifier = Modifier
                    .align(Alignment.BottomStart) // 靠下对齐
                    .width(leftWidth)
                    .fillMaxHeight()
                    .padding(top = topHeight) // 给顶部“角”留出位置
            )

            // 4. 关键的“角”图片：不使用 offset，直接放在左上角，并确保大小与两条边完全一致
            Image(
                painter = painterResource(Res.drawable.components_thumbnail_corner),
                contentDescription = null,
                contentScale = ContentScale.FillBounds, // 关键：让图片拉伸填满这块小正方形/长方形
                modifier = Modifier
                    .size(width = leftWidth, height = topHeight)
                    .align(Alignment.TopStart)
            )

            // 4. 页码进度
            Text(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .background(Color.Black.copy(alpha = 0.20f), RoundedCornerShape(2.dp))
                    .padding(horizontal = 4.dp),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                text = "${recent.page?.plus(1)}/${recent.pageCount}",
                fontSize = 12.sp,
                overflow = TextOverflow.Ellipsis
            )
        }

        Text(
            modifier = Modifier.padding(2.dp),
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 2,
            text = "${recent.path?.inferName()}",
            fontSize = 13.sp,
            lineHeight = 15.sp, // 行间距更紧凑
            overflow = TextOverflow.Ellipsis
        )

        DropdownMenu(
            expanded = showMenu,
            onDismissRequest = { showMenu = false }
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.book_info)) },
                onClick = {
                    showMenu = false
                    onInfo(recent)
                }
            )
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.delete_history)) },
                onClick = {
                    showMenu = false
                    onDelete(recent)
                }
            )
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.delete_cache)) },
                onClick = {
                    showMenu = false
                    onDeleteCache(recent)
                }
            )
        }
    }
}