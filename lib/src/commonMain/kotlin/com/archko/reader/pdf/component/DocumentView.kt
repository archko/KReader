package com.archko.reader.pdf.component

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastAny
import androidx.compose.ui.util.fastForEach
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.archko.reader.pdf.decoder.internal.ImageDecoder
import com.archko.reader.pdf.entity.APage
import com.archko.reader.pdf.entity.CropMode
import com.archko.reader.pdf.entity.DocQuad
import com.archko.reader.pdf.state.AnnotationManager
import com.archko.reader.pdf.util.HyperLinkUtils
import com.archko.reader.pdf.util.ViewUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private const val max_zoom = 30f

// 点击翻页时保留的上下文高度
private val tap_page_keep_dp = 16.dp

// 平移/惯性过程中重建 tile 的最小间隔，避免每帧都做完整重建
private const val tile_refresh_interval_ms = 32L

/**
 * 文档视图状态封装
 */
internal class DocumentViewState(
    val viewSize: MutableState<IntSize>,
    val offset: MutableState<Offset>,
    val vZoom: MutableState<Float>,
    val orientation: MutableState<Int>,
    val toPage: MutableState<Int>,
    val isJumping: MutableState<Boolean>,
    val pageViewState: PageViewState,
    // 文本选择相关状态
    val isTextSelecting: MutableState<Boolean>,
    val selectedPage: MutableState<Page?>,
    val showTextActionToolbar: MutableState<Boolean>,
    val selectionStartPos: MutableState<Offset?>,
    val selectionEndPos: MutableState<Offset?>,
    val toolbarBounds: MutableState<Rect>,
    // 绘图相关状态
    val drawingPoints: MutableList<Offset>,
    val activeDrawingPage: MutableState<Int>,
    // 手势相关状态
    val flingJob: MutableState<Job?>,
    val lastTapTime: MutableState<Long>,
    val tapDelayJob: MutableState<Job?>,
    val scope: CoroutineScope,
) {
    internal fun clearTextSelection() {
        selectedPage.value?.clearTextSelection()
        selectedPage.value = null
        showTextActionToolbar.value = false
        selectionStartPos.value = null
        selectionEndPos.value = null
        isTextSelecting.value = false
        toolbarBounds.value = Rect.Zero
    }
}

/**
 * 记住文档视图状态
 */
@Composable
internal fun rememberDocumentViewState(
    list: MutableList<APage>,
    decoder: ImageDecoder,
    initialScrollX: Long,
    initialScrollY: Long,
    initialZoom: Double,
    initialOrientation: Int,
    cropMode: Int,
    columnCount: Int,
    currentPath: String,
    annotationManager: AnnotationManager,
    speakingPageIndex: Int?,
    closeDecoderOnShutdown: Boolean = true,
): DocumentViewState {
    val viewSize = remember { mutableStateOf(IntSize.Zero) }
    val offset = remember {
        mutableStateOf(
            Offset(
                initialScrollX.toFloat(),
                initialScrollY.toFloat()
            )
        )
    }
    val vZoom = remember { mutableFloatStateOf(initialZoom.toFloat()) }
    val orientation = remember { mutableIntStateOf(initialOrientation) }
    val toPage = remember { mutableIntStateOf(-1) }
    val scope = rememberCoroutineScope()
    val flingJob = remember { mutableStateOf<Job?>(null) }
    val isJumping = remember { mutableStateOf(false) }
    val lastTapTime = remember { mutableLongStateOf(0L) }
    val tapDelayJob = remember { mutableStateOf<Job?>(null) }

    val textSelector = remember {
        createTextSelector(currentPath) { pageIndex ->
            val structuredText = decoder.getStructuredText(pageIndex)
            if (structuredText != null) {
                createStructuredTextImpl(currentPath, structuredText)
            } else {
                null
            }
        }
    }

    val pageViewState = remember(list) {
        PageViewState(
            list,
            decoder,
            annotationManager,
            orientation.intValue,
            cropMode,
            columnCount = columnCount,
            textSelector = textSelector,
            closeDecoderOnShutdown = closeDecoderOnShutdown
        ).also { pvs ->
            // 任何交互入口开始时都取消上一次点击遗留的 300ms 延迟任务，
            // 避免“拖动后仍然触发点击/翻页”。
            pvs.onInteractionStart = { tapDelayJob.value?.cancel() }
        }
    }

    val isTextSelecting = remember { mutableStateOf(false) }
    val selectedPage = remember { mutableStateOf<Page?>(null) }
    val showTextActionToolbar = remember { mutableStateOf(false) }
    val selectionStartPos = remember { mutableStateOf<Offset?>(null) }
    val selectionEndPos = remember { mutableStateOf<Offset?>(null) }
    val toolbarBounds = remember { mutableStateOf(Rect.Zero) }

    val drawingPoints = remember { mutableListOf<Offset>() }
    // 直接持有 MutableIntState，避免 by 解构后又用 mutableStateOf 包一层
    val activeDrawingPage = remember { mutableIntStateOf(-1) }

    return DocumentViewState(
        viewSize = viewSize,
        offset = offset,
        vZoom = vZoom,
        orientation = orientation,
        toPage = toPage,
        isJumping = isJumping,
        pageViewState = pageViewState,
        isTextSelecting = isTextSelecting,
        selectedPage = selectedPage,
        showTextActionToolbar = showTextActionToolbar,
        selectionStartPos = selectionStartPos,
        selectionEndPos = selectionEndPos,
        toolbarBounds = toolbarBounds,
        drawingPoints = drawingPoints,
        activeDrawingPage = activeDrawingPage,
        flingJob = flingJob,
        lastTapTime = lastTapTime,
        tapDelayJob = tapDelayJob,
        scope = scope,
    )
}

/**
 * 文档视图的所有副作用效果
 */
@Composable
internal fun DocumentViewEffects(
    state: DocumentViewState,
    list: MutableList<APage>,
    jumpToPage: Int?,
    jumpMode: JumpMode,
    jumpOffsetY: Float? = null,
    initialOrientation: Int,
    initialScrollX: Long,
    initialScrollY: Long,
    initialZoom: Double,
    initialPageOffsetX: Long? = null,
    initialPageOffsetY: Long? = null,
    reflow: Long,
    cropMode: Int,
    manualCropRect: Rect? = null,
    manualCropSameParityIndex: Int? = null,
    onManualCropApplied: (() -> Unit)? = null,
    speakingPageIndex: Int?,
    columnCount: Int,
    searchHighlightQuads: Map<Int, List<DocQuad>>,
    currentSearchPageIndex: Int?,
    onSaveDocument: ((page: Int, pageCount: Int, zoom: Double, scrollX: Long, scrollY: Long, scrollOri: Long, reflow: Long, crop: Long, pageOffsetX: Long, pageOffsetY: Long) -> Unit)?,
    onCloseDocument: (() -> Unit)?,
    onPageChanged: ((page: Int) -> Unit)?,
    styleRequest: ReflowStyleRequest? = null,
    onStyleApplied: ((pageCount: Int, pageIndex: Int) -> Unit)? = null,
) {
    val pageViewState = state.pageViewState
    val viewSize = state.viewSize
    val vZoom = state.vZoom
    val offset = state.offset
    val orientation = state.orientation
    val isJumping = state.isJumping
    val flingJob = state.flingJob

    SideEffect(columnCount) {
        pageViewState.updateColumnCount(columnCount)
        offset.value = pageViewState.viewOffset
    }

    SideEffect(speakingPageIndex) {
        flingJob.value?.cancel()
        pageViewState.endInteraction()
        pageViewState.updateSpeakingPageIndex(speakingPageIndex)
    }

    SideEffect(searchHighlightQuads, currentSearchPageIndex) {
        pageViewState.updateSearchHighlight(searchHighlightQuads, currentSearchPageIndex)
    }

    SideEffect(pageViewState) {
        pageViewState.onPageLinkClick = { pageIndex ->
            isJumping.value = true
            pageViewState.updateOffset(pageViewState.offsetForPage(pageIndex))
            offset.value = pageViewState.viewOffset
            isJumping.value = false
        }

        pageViewState.onUrlLinkClick = { url ->
            HyperLinkUtils.openSystemBrowser(url)
        }
    }

    SideEffect(pageViewState.layoutVersion) {
        offset.value = pageViewState.viewOffset
    }

    SideEffect(pageViewState, viewSize.value) {
        if (viewSize.value != IntSize.Zero) {
            pageViewState.updateViewSize(
                viewSize.value,
                vZoom.value,
                orientation.value
            )
            offset.value = pageViewState.viewOffset
        }
    }

    SideEffect(jumpToPage, jumpOffsetY, initialOrientation, pageViewState.init) {
        if (pageViewState.init && initialOrientation != orientation.value) {
            isJumping.value = true
            orientation.value = initialOrientation
            pageViewState.updateViewSize(viewSize.value, vZoom.value, initialOrientation)
            offset.value = pageViewState.viewOffset
            isJumping.value = false
        }

        if (jumpToPage != null && pageViewState.init &&
            (state.toPage.value != jumpToPage || jumpOffsetY != null)
        ) {
            isJumping.value = true
            state.toPage.value = jumpToPage

            val newOffset = when (jumpMode) {
                JumpMode.PageRestore -> {
                    if (initialPageOffsetX != null && initialPageOffsetY != null) {
                        // 新记录：先用页码定位到页面，再用页面内偏移量精确恢复位置。
                        // 页面内偏移量相对页面自身，不依赖屏幕方向/缩放等绝对坐标。
                        pageViewState.offsetForPageAt(
                            jumpToPage,
                            initialPageOffsetX,
                            initialPageOffsetY
                        )
                    } else if (initialScrollX == 0L && initialScrollY == 0L) {
                        pageViewState.offsetForPage(jumpToPage)
                    } else {
                        val restored = pageViewState.offsetForDoc(
                            Offset(initialScrollX.toFloat(), initialScrollY.toFloat())
                        )
                        // 保存的偏移量是文档坐标系下的绝对像素，依赖视口尺寸/方向/缩放等。
                        // 例如横屏时保存的偏移量在竖屏下打开就无法套用，
                        // 换算出的页码与保存的页码不一致时，以页码为准。
                        if (pageViewState.pageIndexAtViewportOffset(restored) != jumpToPage) {
                            pageViewState.offsetForPage(jumpToPage)
                        } else {
                            restored
                        }
                    }
                }

                JumpMode.PageNavigation -> {
                    pageViewState.offsetForPage(jumpToPage, jumpOffsetY)
                }
            }

            flingJob.value?.cancel()
            pageViewState.updateOffset(newOffset)
            pageViewState.endInteraction()
            offset.value = pageViewState.viewOffset
            isJumping.value = false
        }
    }

    SideEffect(cropMode to manualCropRect to manualCropSameParityIndex) {
        pageViewState.setCropMode(cropMode)
        if (cropMode == CropMode.MANUAL && manualCropRect != null) {
            pageViewState.applyManualCrop(manualCropRect, manualCropSameParityIndex)
            onManualCropApplied?.invoke()
        }
        offset.value = pageViewState.viewOffset
    }

    LaunchedEffect(pageViewState) {
        snapshotFlow { pageViewState.firstVisiblePageIndex() }
            .distinctUntilChanged()
            .collect { page ->
                onPageChanged?.invoke(page)
            }
    }

    val currentStyleRequest by rememberUpdatedState(styleRequest)
    val currentOnStyleApplied by rememberUpdatedState(onStyleApplied)

    LaunchedEffect(pageViewState) {
        snapshotFlow { currentStyleRequest }
            .filterNotNull()
            .collect { request ->
                if (pageViewState.isShutdown()) {
                    return@collect
                }
                val receiver = pageViewState.state as? ReflowStyleReceiver
                if (receiver == null || !receiver.supportsReflowStyle()) {
                    return@collect
                }
                val progress = pageViewState.visibleProgress()
                // 旧排版的 tile/缩略图已经无意义，尽量不占用解码线程
                pageViewState.cancelPendingDecodes()
                val result = withContext(Dispatchers.Default) {
                    receiver.applyReflowStyle(request.style)
                }
                if (result == null || pageViewState.isShutdown()) {
                    return@collect
                }
                val targetPage = pageViewState.reloadPages(result.pages, progress)
                offset.value = pageViewState.viewOffset
                currentOnStyleApplied?.invoke(result.pageCount, targetPage)
            }
    }

    val lifecycleOwner = LocalLifecycleOwner.current

    fun saveDocumentState() {
        val pageCount = list.size
        val zoom = vZoom.value.toDouble()
        val currentPage = pageViewState.firstVisiblePageIndex()
        val docX = -offset.value.x / vZoom.value
        val docY = -offset.value.y / vZoom.value
        // 页面内偏移量：可见区域左上角相对当前页左上角的文档空间偏移。
        // 恢复时先按页码定位页面，再叠加该偏移，避免绝对坐标受屏幕方向/尺寸影响。
        val page = pageViewState.pages.getOrNull(currentPage)
        val pageOffsetX = if (page != null) {
            (docX - page.baseRect.left).toLong()
        } else {
            0L
        }
        val pageOffsetY = if (page != null) {
            (docY - page.baseRect.top).toLong()
        } else {
            0L
        }

        if (!list.isEmpty()) {
            onSaveDocument?.invoke(
                currentPage,
                pageCount,
                zoom,
                docX.toLong(),
                docY.toLong(),
                orientation.value.toLong(),
                reflow,
                pageViewState.getCropMode().toLong(),
                pageOffsetX,
                pageOffsetY
            )
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                saveDocumentState()
            }
        }

        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            state.tapDelayJob.value?.cancel()
            saveDocumentState()
            onCloseDocument?.invoke()
            pageViewState.shutdown()
        }
    }
}

/**
 * 统一的手势处理器
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun CommonGestureHandler(
    state: DocumentViewState,
    gestureMode: GestureMode,
    pathConfig: PathConfig,
    viewSize: IntSize,
    onDoubleTapToolbar: () -> Unit,
    onTapNonPageArea: (pageIndex: Int) -> Unit,
    onPageChanged: (page: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pageViewState = state.pageViewState
    val offset = state.offset
    val vZoom = state.vZoom
    val scope = state.scope
    val flingJob = state.flingJob
    val isTextSelecting = state.isTextSelecting
    val selectedPage = state.selectedPage
    val showTextActionToolbar = state.showTextActionToolbar
    val selectionStartPos = state.selectionStartPos
    val selectionEndPos = state.selectionEndPos
    val drawingPoints = state.drawingPoints
    val activeDrawingPage = state.activeDrawingPage

    val viewConfiguration = LocalViewConfiguration.current
    val tapPageKeepPx = with(LocalDensity.current) { tap_page_keep_dp.toPx() }
    val handleWidthPx = with(LocalDensity.current) { TextSelectionHandleWidth.toPx() }
    val handleHeightPx = with(LocalDensity.current) { TextSelectionHandleHeight.toPx() }
    val handleHitPaddingPx = with(LocalDensity.current) { 10.dp.toPx() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .pointerInput(viewSize, gestureMode, pathConfig, tapPageKeepPx, handleWidthPx, handleHeightPx, handleHitPaddingPx) {
                when (gestureMode) {
                    GestureMode.SELECTION -> {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            state.tapDelayJob.value?.cancel()

                            // 点在浮条上时交给浮条内的按钮处理，避免空白区域触发新的选择。
                            val currentToolbarBounds = state.toolbarBounds.value
                            if (showTextActionToolbar.value &&
                                currentToolbarBounds.width > 0f &&
                                currentToolbarBounds.height > 0f &&
                                currentToolbarBounds.contains(down.position)
                            ) {
                                return@awaitEachGesture
                            }

                            val currentPage = selectedPage.value
                            val currentSelection = currentPage?.currentSelection
                            val hasVisibleSelection = currentSelection != null &&
                                (currentSelection.text.isNotBlank() || currentSelection.quads.isNotEmpty())

                            var activeHandle: SelectedHandle? = null
                            if (currentPage != null && currentSelection != null && hasVisibleSelection) {
                                val geometry = computeSelectionGeometry(
                                    currentPage,
                                    offset.value,
                                    vZoom.value
                                )
                                if (geometry != null) {
                                    // 以整个手柄（含水滴）的矩形作为可点击区域，而不是只判断端点附近。
                                    val startBounds = Rect(
                                        left = geometry.startHandle.x - handleWidthPx / 2f - handleHitPaddingPx,
                                        top = geometry.startHandle.y - handleHeightPx - handleHitPaddingPx,
                                        right = geometry.startHandle.x + handleWidthPx / 2f + handleHitPaddingPx,
                                        bottom = geometry.startHandle.y + handleHitPaddingPx,
                                    )
                                    val endBounds = Rect(
                                        left = geometry.endHandle.x - handleWidthPx / 2f - handleHitPaddingPx,
                                        top = geometry.endHandle.y - handleHitPaddingPx,
                                        right = geometry.endHandle.x + handleWidthPx / 2f + handleHitPaddingPx,
                                        bottom = geometry.endHandle.y + handleHeightPx + handleHitPaddingPx,
                                    )
                                    val startCenter = Offset(geometry.startHandle.x, geometry.startHandle.y - handleHeightPx / 2f)
                                    val endCenter = Offset(geometry.endHandle.x, geometry.endHandle.y + handleHeightPx / 2f)
                                    val hitsStart = startBounds.contains(down.position)
                                    val hitsEnd = endBounds.contains(down.position)
                                    if (hitsStart && hitsEnd) {
                                        activeHandle = if ((down.position - startCenter).getDistance() <=
                                            (down.position - endCenter).getDistance()
                                        ) {
                                            SelectedHandle.START
                                        } else {
                                            SelectedHandle.END
                                        }
                                    } else if (hitsStart) {
                                        activeHandle = SelectedHandle.START
                                    } else if (hitsEnd) {
                                        activeHandle = SelectedHandle.END
                                    }
                                }
                            }

                            if (activeHandle != null && currentPage != null) {
                                // 拖动首尾手柄调整已有选区，不触发新的选择。
                                isTextSelecting.value = true
                                showTextActionToolbar.value = false
                                val pointerId = down.id
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                                    if (!change.pressed) {
                                        break
                                    }
                                    if (change.positionChanged()) {
                                        change.consume()
                                        val doc = pageViewState.viewport.toDoc(change.position)
                                        when (activeHandle) {
                                            SelectedHandle.START ->
                                                currentPage.updateTextSelectionStart(doc.x, doc.y)
                                            SelectedHandle.END ->
                                                currentPage.updateTextSelectionEnd(doc.x, doc.y)
                                        }
                                        selectionEndPos.value = change.position
                                    }
                                }
                                isTextSelecting.value = false
                                val finalSelection = currentPage.endTextSelection()
                                if (finalSelection != null) {
                                    showTextActionToolbar.value = true
                                } else {
                                    state.clearTextSelection()
                                }
                                return@awaitEachGesture
                            }

                            // 普通拖拽：创建新的文本选择；轻点空白：清除当前选区。
                            val pointerId = down.id
                            val touchSlop = viewConfiguration.touchSlop
                            var isDragging = false
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                                if (!change.pressed) {
                                    break
                                }
                                if (!isDragging) {
                                    if ((change.position - down.position).getDistance() > touchSlop) {
                                        isDragging = true
                                        isTextSelecting.value = true
                                        showTextActionToolbar.value = false

                                        val startDoc = pageViewState.viewport.toDoc(down.position)
                                        val clickedPageIndex =
                                            ViewUtils.calculateClickedPage(startDoc, pageViewState)
                                        val targetPage = pageViewState.pages.getOrNull(clickedPageIndex)
                                        if (targetPage != null) {
                                            selectedPage.value?.clearTextSelection()
                                            targetPage.startTextSelection(startDoc.x, startDoc.y)
                                            selectedPage.value = targetPage
                                            selectionStartPos.value = down.position

                                            val doc = pageViewState.viewport.toDoc(change.position)
                                            targetPage.updateTextSelection(doc.x, doc.y)
                                            selectionEndPos.value = change.position
                                        }
                                        change.consume()
                                    }
                                } else {
                                    val targetPage = selectedPage.value
                                    if (targetPage != null) {
                                        val doc = pageViewState.viewport.toDoc(change.position)
                                        targetPage.updateTextSelection(doc.x, doc.y)
                                        selectionEndPos.value = change.position
                                    }
                                    change.consume()
                                }
                            }

                            if (isDragging) {
                                isTextSelecting.value = false
                                val selection = selectedPage.value?.endTextSelection()
                                if (selection != null) {
                                    showTextActionToolbar.value = true
                                } else {
                                    state.clearTextSelection()
                                }
                            } else if (showTextActionToolbar.value ||
                                selectedPage.value?.currentSelection != null
                            ) {
                                state.clearTextSelection()
                            }
                        }
                    }

                    GestureMode.DRAW -> {
                        detectDragGestures(
                            onDragStart = { startOffset ->
                                drawingPoints.clear()
                                val doc = pageViewState.viewport.toDoc(startOffset)
                                val targetPage =
                                    pageViewState.pageToRender.find { it.baseRect.contains(doc) }
                                activeDrawingPage.value = targetPage?.index ?: -1

                                if (targetPage != null) {
                                    val startRel = Offset(
                                        (doc.x - targetPage.baseRect.left) / targetPage.baseRect.width,
                                        (doc.y - targetPage.baseRect.top) / targetPage.baseRect.height
                                    )
                                    drawingPoints.add(startRel)
                                }
                            },
                            onDrag = { change, _ ->
                                if (activeDrawingPage.value != -1) {
                                    val targetPage = pageViewState.pageToRender.find {
                                        it.index == activeDrawingPage.value
                                    }
                                    if (targetPage != null) {
                                        val doc = pageViewState.viewport.toDoc(change.position)
                                        val currentRel = Offset(
                                            (doc.x - targetPage.baseRect.left) / targetPage.baseRect.width,
                                            (doc.y - targetPage.baseRect.top) / targetPage.baseRect.height
                                        )

                                        if (pathConfig.drawType == DrawType.LINE) {
                                            val startRel = drawingPoints.first()
                                            val linePoints =
                                                ViewUtils.calculateLinePoints(startRel, currentRel)
                                            pageViewState.updateDrawing(
                                                activeDrawingPage.value,
                                                linePoints,
                                                pathConfig
                                            )
                                        } else {
                                            drawingPoints.add(currentRel)
                                            pageViewState.updateDrawing(
                                                activeDrawingPage.value,
                                                drawingPoints.toList(),
                                                pathConfig
                                            )
                                        }
                                        change.consume()
                                    }
                                }
                            },
                            onDragEnd = {
                                if (activeDrawingPage.value != -1) {
                                    val finalPoints =
                                        if (pathConfig.drawType == DrawType.LINE) {
                                            pageViewState.activeDrawingAnno?.second?.points
                                                ?: emptyList()
                                        } else {
                                            drawingPoints.toList()
                                        }
                                    pageViewState.finalizeDrawing(
                                        activeDrawingPage.value,
                                        finalPoints,
                                        pathConfig
                                    )
                                }
                                drawingPoints.clear()
                                activeDrawingPage.value = -1
                            }
                        )
                    }

                    GestureMode.VIEW -> {
                        val touchSlop = viewConfiguration.touchSlop

                        awaitEachGesture {
                            val velocityTracker = VelocityTracker()
                            var isZooming = false
                            var isDragging = false
                            var totalPan = Offset.Zero
                            var lastChange: PointerInputChange? = null
                            var lastTileRefreshAt = 0L

                            val down = awaitFirstDown(requireUnconsumed = false)
                            // 按下时如果正在惯性滚动，这次手势只用于“停止滚动”，
                            // 抬起时不应再触发点击（否则滚动后想停下会误弹出页码 toast）。
                            val wasFlinging = flingJob.value?.isActive == true
                            // 新一次按下即视为交互开始：取消上一次点击遗留的 300ms 延迟任务，
                            // 否则用户按下后立刻拖动，拖动结束时不会触发 tap，
                            // 但旧任务到期仍会执行翻页/链接逻辑（表现为“拖了还翻页”）。
                            state.tapDelayJob.value?.cancel()
                            pageViewState.beginInteraction()
                            flingJob.value?.cancel()

                            do {
                                val event = awaitPointerEvent()
                                if (!event.changes.fastAny { it.isConsumed }) {
                                    lastChange = event.changes.firstOrNull()
                                    val zoomChange = event.calculateZoom()
                                    val panChange = event.calculatePan()

                                    if (!isZooming && event.changes.size > 1) {
                                        isZooming = true
                                    }

                                    if (isZooming) {
                                        val centroid = event.calculateCentroid(useCurrent = false)
                                        if (centroid.isSpecified && zoomChange != 1f) {
                                            val newZoom =
                                                (vZoom.value * zoomChange).coerceIn(1f, max_zoom)
                                            if (newZoom != vZoom.value) {
                                                val content =
                                                    pageViewState.viewport.toDoc(centroid)
                                                val newOffset = Offset(
                                                    centroid.x - content.x * newZoom,
                                                    centroid.y - content.y * newZoom
                                                )
                                                vZoom.value = newZoom
                                                pageViewState.updateViewport(
                                                    newZoom,
                                                    newOffset,
                                                    false
                                                )
                                                offset.value = pageViewState.viewOffset
                                            }
                                        }
                                    } else {
                                        totalPan += panChange
                                        val delta = when {
                                            !isDragging && totalPan.getDistance() > touchSlop -> {
                                                isDragging = true
                                                // 兜底：拖动开始后再取消一次 pending tap，
                                                // 并重置双击判定基准，避免拖动结束后紧跟的点击被误判为双击。
                                                state.tapDelayJob.value?.cancel()
                                                state.lastTapTime.value = 0L
                                                totalPan
                                            }

                                            isDragging -> panChange
                                            else -> Offset.Zero
                                        }
                                        if (delta != Offset.Zero) {
                                            val now = System.currentTimeMillis()
                                            val requestTiles =
                                                now - lastTileRefreshAt >= tile_refresh_interval_ms
                                            if (requestTiles) {
                                                lastTileRefreshAt = now
                                            }
                                            pageViewState.updateViewport(
                                                vZoom.value,
                                                offset.value + delta,
                                                requestTiles
                                            )
                                            offset.value = pageViewState.viewOffset
                                            velocityTracker.addPosition(
                                                lastChange?.uptimeMillis ?: 0,
                                                lastChange?.position ?: Offset(0f, 0f)
                                            )
                                        }
                                    }
                                    event.changes.fastForEach {
                                        if (it.positionChanged()) it.consume()
                                    }
                                }
                            } while (event.changes.fastAny { it.pressed })

                            val finalChange = lastChange ?: return@awaitEachGesture

                            if (!isZooming) {
                                val dragDistance =
                                    (finalChange.position - down.position).getDistance()
                                if (!isDragging && !wasFlinging && dragDistance < touchSlop) {
                                    handleTapGestureInternal(
                                        finalChange.position,
                                        offset,
                                        state.lastTapTime,
                                        state.tapDelayJob,
                                        scope,
                                        pageViewState,
                                        tapPageKeepPx,
                                        onDoubleTapToolbar,
                                        onTapNonPageArea,
                                    )
                                }

                                if (isDragging) {
                                    val velocity = velocityTracker.calculateVelocity()
                                    performFling(
                                        velocity,
                                        pageViewState,
                                        offset,
                                        vZoom.value,
                                        scope,
                                        flingJob,
                                    )
                                }
                            }

                            if (!isDragging) {
                                pageViewState.endInteraction()
                            }
                            pageViewState.updateViewport(vZoom.value, offset.value, true)
                            offset.value = pageViewState.viewOffset
                        }
                    }
                }
            }
    )
}

/**
 * 文档视图绘制器：内容与覆盖层共用同一个 GPU 图层，均以文档坐标绘制。
 * 平移只更新图层位移，不触发 Canvas 重绘。
 */
@Composable
internal fun DocumentViewCanvas(
    state: DocumentViewState,
    viewSize: IntSize,
    showSelectionHandles: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val pageViewState = state.pageViewState

    Box(modifier = modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationX = state.offset.value.x
                    translationY = state.offset.value.y
                    scaleX = state.vZoom.value
                    scaleY = state.vZoom.value
                    transformOrigin = TransformOrigin(0f, 0f)
                    clip = false
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                pageViewState.revision
                pageViewState.drawVisiblePages(this)
            }
            // 覆盖层独立成一张 Canvas：tile 解码只让内容层失效，不再连带重算链接/选区/搜索高亮
            Canvas(modifier = Modifier.fillMaxSize()) {
                pageViewState.drawOverlay(this)
            }
        }
        if (showSelectionHandles) {
            SelectionHandlesOverlay(state)
        }
    }
}

private enum class SelectedHandle {
    START,
    END,
}

internal data class SelectionScreenGeometry(
    val bounds: Rect,
    val startHandle: Offset,
    val endHandle: Offset,
)

/**
 * 把当前选区换算到屏幕坐标：
 * 包围盒用于定位浮条；首尾手柄分别对齐起点、终点所在的选区行。
 */
internal fun computeSelectionGeometry(
    page: Page?,
    offset: Offset,
    zoom: Float,
): SelectionScreenGeometry? {
    val selection = page?.currentSelection ?: return null
    val quads = selection.quads
    if (quads.isEmpty()) return null
    val geometry = page.geometry
    val base = page.baseRect

    fun toDoc(x: Float, y: Float): Offset = geometry.originalToDoc(x, y, base)
    fun toScreen(point: Offset): Offset =
        Offset(point.x * zoom + offset.x, point.y * zoom + offset.y)

    var left = Float.MAX_VALUE
    var top = Float.MAX_VALUE
    var right = -Float.MAX_VALUE
    var bottom = -Float.MAX_VALUE

    fun includeDoc(point: Offset) {
        val screen = toScreen(point)
        if (screen.x < left) left = screen.x
        if (screen.x > right) right = screen.x
        if (screen.y < top) top = screen.y
        if (screen.y > bottom) bottom = screen.y
    }

    fun cornersDoc(quad: MuPdfQuad): Array<Offset> = arrayOf(
        toDoc(quad.ul_x, quad.ul_y),
        toDoc(quad.ur_x, quad.ur_y),
        toDoc(quad.ll_x, quad.ll_y),
        toDoc(quad.lr_x, quad.lr_y),
    )

    quads.forEach { quad ->
        cornersDoc(quad).forEach { includeDoc(it) }
    }

    fun midpoint(a: Offset, b: Offset): Offset = Offset((a.x + b.x) / 2f, (a.y + b.y) / 2f)

    fun quadEdgeDistance(point: Offset, quad: MuPdfQuad): Float {
        val corners = cornersDoc(quad)
        val minX = minOf(corners[0].x, corners[1].x, corners[2].x, corners[3].x)
        val maxX = maxOf(corners[0].x, corners[1].x, corners[2].x, corners[3].x)
        val minY = minOf(corners[0].y, corners[1].y, corners[2].y, corners[3].y)
        val maxY = maxOf(corners[0].y, corners[1].y, corners[2].y, corners[3].y)
        val dx = when {
            point.x < minX -> minX - point.x
            point.x > maxX -> point.x - maxX
            else -> 0f
        }
        val dy = when {
            point.y < minY -> minY - point.y
            point.y > maxY -> point.y - maxY
            else -> 0f
        }
        return dx * dx + dy * dy
    }

    fun nearestQuad(point: Offset): MuPdfQuad {
        var nearest = quads[0]
        var nearestDistance = quadEdgeDistance(point, nearest)
        for (index in 1 until quads.size) {
            val quad = quads[index]
            val distance = quadEdgeDistance(point, quad)
            if (distance < nearestDistance) {
                nearest = quad
                nearestDistance = distance
            }
        }
        return nearest
    }

    val startPointDoc = toDoc(selection.startPoint.x, selection.startPoint.y)
    val endPointDoc = toDoc(selection.endPoint.x, selection.endPoint.y)

    // 手柄跟随各自端点所在的选区行，不依赖 highlight 返回的 quad 数组顺序。
    val startQuad = nearestQuad(startPointDoc)
    val endQuad = nearestQuad(endPointDoc)

    fun edgeMidpoint(quad: MuPdfQuad, left: Boolean): Offset {
        val corners = cornersDoc(quad)
        return if (left) {
            midpoint(corners[0], corners[2])   // ul - ll
        } else {
            midpoint(corners[1], corners[3])   // ur - lr
        }
    }

    fun pickEdgeMidpoint(
        quad: MuPdfQuad,
        target: Offset,
        preferLeftOnTie: Boolean,
    ): Offset {
        val leftEdge = edgeMidpoint(quad, left = true)
        val rightEdge = edgeMidpoint(quad, left = false)
        val leftDistance = (leftEdge - target).getDistance()
        val rightDistance = (rightEdge - target).getDistance()
        return when {
            leftDistance < rightDistance -> leftEdge
            rightDistance < leftDistance -> rightEdge
            preferLeftOnTie -> leftEdge
            else -> rightEdge
        }
    }

    var startHandleDoc = pickEdgeMidpoint(startQuad, startPointDoc, preferLeftOnTie = true)
    var endHandleDoc = pickEdgeMidpoint(endQuad, endPointDoc, preferLeftOnTie = false)

    // 同一行选区如果两个端点落到同一条边，强制分到两侧，避免两个手柄重叠。
    if (startQuad == endQuad && (startHandleDoc - endHandleDoc).getDistance() < 0.001f) {
        val leftEdge = edgeMidpoint(startQuad, left = true)
        val rightEdge = edgeMidpoint(startQuad, left = false)
        if ((startPointDoc - leftEdge).getDistance() <= (endPointDoc - leftEdge).getDistance()) {
            startHandleDoc = leftEdge
            endHandleDoc = rightEdge
        } else {
            startHandleDoc = rightEdge
            endHandleDoc = leftEdge
        }
    }

    return SelectionScreenGeometry(
        bounds = Rect(left, top, right, bottom),
        startHandle = toScreen(startHandleDoc),
        endHandle = toScreen(endHandleDoc),
    )
}

@Composable
private fun SelectionHandlesOverlay(state: DocumentViewState) {
    val page = state.selectedPage.value ?: return
    val selection = page.currentSelection ?: return
    if (selection.text.isBlank() && selection.quads.isEmpty()) {
        return
    }
    val geometry = computeSelectionGeometry(page, state.offset.value, state.vZoom.value) ?: return

    val density = LocalDensity.current
    val handleWidthPx = with(density) { TextSelectionHandleWidth.toPx() }
    val handleHeightPx = with(density) { TextSelectionHandleHeight.toPx() }
    val handleColor = MaterialTheme.colorScheme.primary

    Box(modifier = Modifier.fillMaxSize()) {
        // 起点手柄的竖线在底部，终点手柄的竖线在顶部，分别对准各自的选区端点。
        fun Modifier.placeHandle(anchor: Offset, alignToBottom: Boolean): Modifier = offset {
            IntOffset(
                x = (anchor.x - handleWidthPx / 2f).roundToInt(),
                y = (if (alignToBottom) anchor.y - handleHeightPx else anchor.y).roundToInt(),
            )
        }
        TextSelectionHandle(
            color = handleColor,
            isStart = true,
            modifier = Modifier.placeHandle(geometry.startHandle, alignToBottom = true),
        )
        TextSelectionHandle(
            color = handleColor,
            isStart = false,
            modifier = Modifier.placeHandle(geometry.endHandle, alignToBottom = false),
        )
    }
}

private fun calculateToolbarOffset(
    selectionBounds: Rect,
    toolbarWidth: Int,
    toolbarHeight: Int,
    parentWidth: Int,
    parentHeight: Int,
    margin: Float,
    gap: Float,
): Offset {
    if (parentWidth <= 0 || parentHeight <= 0) {
        return Offset.Zero
    }
    val maxX = (parentWidth - toolbarWidth - margin).coerceAtLeast(margin)
    val centeredX = selectionBounds.center.x - toolbarWidth / 2f
    val x = centeredX.coerceIn(margin, maxX)

    val maxY = (parentHeight - toolbarHeight - margin).coerceAtLeast(margin)
    val aboveY = selectionBounds.top - toolbarHeight - gap
    val belowY = selectionBounds.bottom + gap
    val y = when {
        aboveY >= margin -> aboveY
        belowY <= maxY -> belowY
        else -> aboveY
    }.coerceIn(margin, maxY)
    return Offset(x, y)
}

/**
 * 统一的点击处理（包含双击检测）
 */
internal fun handleTapGestureInternal(
    tapPos: Offset,
    offset: MutableState<Offset>,
    lastTapTime: MutableState<Long>,
    tapDelayJob: MutableState<Job?>,
    scope: CoroutineScope,
    pageViewState: PageViewState,
    tapPageKeepPx: Float,
    onDoubleTapToolbar: () -> Unit,
    onTapNonPageArea: (pageIndex: Int) -> Unit,
) {
    val currentTime = System.currentTimeMillis()
    val isDoubleTap = currentTime - lastTapTime.value < 300

    if (isDoubleTap) {
        tapDelayJob.value?.cancel()
        val height = pageViewState.viewSize.height
        if (tapPos.y in (height / 4f)..(height * 3 / 4f)) {
            onDoubleTapToolbar()
        }
        lastTapTime.value = 0L
    } else {
        lastTapTime.value = currentTime
        tapDelayJob.value?.cancel()

        tapDelayJob.value = scope.launch {
            delay(300)

            val doc = pageViewState.viewport.toDoc(tapPos)
            val linkHandled = pageViewState.handleClick(doc.x, doc.y)

            if (!linkHandled) {
                val isPageTurned = ViewUtils.handleTapGesture(
                    tapPos,
                    pageViewState,
                    tapPageKeepPx
                ) { newOffset ->
                    offset.value = newOffset
                    pageViewState.updateOffset(newOffset)
                    offset.value = pageViewState.viewOffset
                }

                if (!isPageTurned) {
                    val clickedPage = ViewUtils.calculateClickedPage(doc, pageViewState)
                    onTapNonPageArea(clickedPage)
                }
            }
        }
    }
}

/**
 * 惯性动画
 */
internal fun performFling(
    velocity: Velocity,
    pageViewState: PageViewState,
    offset: MutableState<Offset>,
    vZoom: Float,
    scope: CoroutineScope,
    flingJob: MutableState<Job?>,
) {
    val decay = exponentialDecay<Offset>(
        frictionMultiplier = 0.35f,
        absVelocityThreshold = 0.50f,
    )

    val scaledVelocity = Offset(velocity.x * 1.1f, velocity.y * 1.1f)
    val job = scope.launch {
        val animationState = AnimationState(
            typeConverter = OffsetToVector,
            initialValue = offset.value,
            initialVelocity = scaledVelocity
        )

        var lastTileRefreshAt = 0L
        animationState.animateDecay(decay) {
            val bounded = pageViewState.viewport.clampOffset(value)
            offset.value = bounded
            val now = System.currentTimeMillis()
            val requestTiles = now - lastTileRefreshAt >= tile_refresh_interval_ms
            if (requestTiles) {
                lastTileRefreshAt = now
            }
            pageViewState.updateViewport(vZoom, bounded, requestTiles)
            // 已经顶到边界且速度还在往外推，继续跑只会空转
            val current = this.velocity
            val blockedX = current.x == 0f || current.x * (value.x - bounded.x) > 0f
            val blockedY = current.y == 0f || current.y * (value.y - bounded.y) > 0f
            if (blockedX && blockedY) {
                cancelAnimation()
            }
        }
        pageViewState.updateViewport(vZoom, offset.value, true)
        pageViewState.endInteraction()
    }
    flingJob.value = job
}

private val OffsetToVector: TwoWayConverter<Offset, AnimationVector2D> = TwoWayConverter(
    convertFromVector = { Offset(it.v1, it.v2) },
    convertToVector = { AnimationVector2D(it.x, it.y) }
)

/**
 * 文本操作工具栏：浮在选区上方/下方，并随选区坐标变化重新定位。
 */
@Composable
internal fun TextActionToolbarWrapper(
    state: DocumentViewState,
    onCopy: (text: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val show = state.showTextActionToolbar.value
    val selectedPage = state.selectedPage.value
    val selection = selectedPage?.currentSelection
    if (!show || selectedPage == null || selection == null || selection.text.isBlank()) {
        SideEffect { state.toolbarBounds.value = Rect.Zero }
        return
    }

    val geometry = computeSelectionGeometry(
        selectedPage,
        state.offset.value,
        state.vZoom.value,
    )
    if (geometry == null) {
        SideEffect { state.toolbarBounds.value = Rect.Zero }
        return
    }

    val density = LocalDensity.current
    val marginPx = with(density) { 8.dp.toPx() }
    val gapPx = with(density) { 10.dp.toPx() }
    val selectionBounds = geometry.bounds

    var toolbarSize by remember { mutableStateOf(IntSize.Zero) }
    val placement = if (toolbarSize.width > 0 && toolbarSize.height > 0) {
        calculateToolbarOffset(
            selectionBounds = selectionBounds,
            toolbarWidth = toolbarSize.width,
            toolbarHeight = toolbarSize.height,
            parentWidth = state.viewSize.value.width,
            parentHeight = state.viewSize.value.height,
            margin = marginPx,
            gap = gapPx,
        )
    } else {
        null
    }

    SideEffect {
        state.toolbarBounds.value = if (placement != null) {
            Rect(
                left = placement.x,
                top = placement.y,
                right = placement.x + toolbarSize.width,
                bottom = placement.y + toolbarSize.height,
            )
        } else {
            Rect.Zero
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        TextActionToolbar(
            selectedPage = selectedPage,
            onCopy = onCopy,
            onDismiss = onDismiss,
            modifier = Modifier
                .onSizeChanged { toolbarSize = it }
                .then(
                    if (placement != null) {
                        Modifier.offset {
                            IntOffset(placement.x.roundToInt(), placement.y.roundToInt())
                        }
                    } else {
                        Modifier.alpha(0f)
                    }
                ),
        )
    }
}
