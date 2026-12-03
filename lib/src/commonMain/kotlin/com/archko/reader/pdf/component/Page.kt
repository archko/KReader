package com.archko.reader.pdf.component

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.archko.reader.pdf.cache.BitmapState
import com.archko.reader.pdf.cache.ImageCache
import com.archko.reader.pdf.entity.APage
import com.archko.reader.pdf.entity.CropMode
import com.archko.reader.pdf.entity.Hyperlink
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.round

/**
 * 页面：
 *
 * 1. thumbnail 永远作为页面底图
 * 2. 当前 LOD tile 覆盖 thumbnail
 * 3. 只有发生 LOD 切换时，旧 LOD tile 才进入 fallback
 * 4. 普通平移只增加/删除当前 LOD 的可见 tile，不产生 fallback
 *
 * 这里有一个非常重要的原则：
 *      thumbnail != LOD fallback
 * thumbnail 是页面稳定底图，不能关闭。
 * fallback 只是缩放过程中旧 LOD 的临时高清过渡层。
 */
public class Page internal constructor(
    private val pageViewState: PageViewState,
    internal var aPage: APage,
    internal var geometry: PageGeometry,
    initialRect: Rect
) {
    public var baseRect: Rect = initialRect
        internal set

    public val index: Int get() = aPage.index
    public val width: Float get() = baseRect.width
    public val height: Float get() = baseRect.height
    public val bounds: Rect get() = baseRect
    public val xOffset: Float get() = baseRect.left
    public val yOffset: Float get() = baseRect.top

    // =========================================================
    // LOD
    // =========================================================
    private var currentLevel: Int = Int.MIN_VALUE

    /**
     * 当前页面所有已经创建的 tile。
     *
     * key = tileKey(level,row,col)
     */
    private val tileNodes = HashMap<Long, PageNode>()

    /**
     * 当前 viewport 真正需要绘制的 tile。
     */
    private var visibleTiles: List<PageNode> = emptyList()

    /**
     * 只有 LOD 切换时才存在。
     *
     * 例如：
     *
     * level 3 -> level 5
     * level 3 的已解码 tile 保留在这里，
     * 等 level 5 的 tile 完成后再释放。
     */
    private var fallbackTiles: List<PageNode> = emptyList()

    // =========================================================
    // 当前可见 tile 范围缓存
    // =========================================================
    private var lastColStart: Int = -1
    private var lastColEnd: Int = -1
    private var lastRowStart: Int = -1
    private var lastRowEnd: Int = -1

    // =========================================================
    // Thumbnail
    // =========================================================

    /**
     * thumbnail 永远是最终底图。
     *
     * 不允许因为 visibleTiles 全部 READY 就把它关闭。
     */
    private var thumbBitmap: BitmapState? by mutableStateOf(null)
    private val thumbLoading: AtomicBoolean = AtomicBoolean(false)
    private var thumbKey: String? = null

    // =========================================================
    // Crop
    // =========================================================
    internal var cropProbed: Boolean =
        !pageViewState.isCropEnabled() ||
            pageViewState.cropMode != CropMode.AUTO ||
            aPage.autoCropBounds != null

    internal val isCropPending: Boolean
        get() = pageViewState.isCropEnabled() && !cropProbed

    // =========================================================
    // Links
    // =========================================================
    public var links: List<Hyperlink> by mutableStateOf(emptyList())
    private var linksLoaded = false

    // =========================================================
    // Text selection
    // =========================================================
    private var structuredText: StructuredText? = null
    private var textLoaded = false
    public var currentSelection: TextSelection? by mutableStateOf(null)
    private var isSelecting = false
    private var selectionStartPoint: Offset? = null

    // =========================================================
    // Layout
    // =========================================================
    internal fun updateLayout(rect: Rect) {
        baseRect = rect
        resetVisibleRange()
    }

    private fun resetVisibleRange() {
        lastColStart = -1
        lastColEnd = -1
        lastRowStart = -1
        lastRowEnd = -1
    }

    // =========================================================
    // Geometry
    // =========================================================
    internal fun updateGeometry(newGeometry: PageGeometry, keepThumbnail: Boolean = false) {
        if (newGeometry == geometry) {
            return
        }

        releaseAllContent(releaseThumb = !keepThumbnail)
        geometry = newGeometry
        currentSelection = null
    }

    /**
     * 切边开关变化。
     * 没有切边数据时需要重新探测。
     */
    internal fun prepareForCropChange(mode: Int) {
        if (mode == CropMode.AUTO && aPage.autoCropBounds == null) {
            cropProbed = false
            releaseAllContent(releaseThumb = true)
        } else {
            cropProbed = true
        }
    }

    // =========================================================
    // Tile geometry
    // =========================================================
    private fun colsAt(level: Int): Int {
        val scale = textureScale(level)
        val target = if (geometry.width > geometry.height * 3f) {
            TILE_LONG_CONTENT_PX
        } else {
            TILE_CONTENT_PX
        }

        return ceil(geometry.width * scale / target).toInt().coerceAtLeast(1)
    }

    private fun rowsAt(level: Int): Int {
        val scale = textureScale(level)
        val target = if (geometry.height > geometry.width * 3f) {
            TILE_LONG_CONTENT_PX
        } else {
            TILE_CONTENT_PX
        }

        return ceil(geometry.height * scale / target).toInt().coerceAtLeast(1)
    }

    private fun textureScale(level: Int): Float {
        return 2.0.pow(level.toDouble() / LEVEL_STEPS_PER_OCTAVE).toFloat()
    }

    internal fun levelFor(zoom: Float): Int {
        val vertical = pageViewState.orientation == Vertical || pageViewState.columnCount > 1

        val baseMain = if (vertical) baseRect.width else baseRect.height
        val contentMain = if (vertical) geometry.width else geometry.height

        if (baseMain <= 0f || contentMain <= 0f || zoom <= 0f) {
            return 0
        }

        val baseScale = baseMain / contentMain
        val needed = baseScale * zoom

        if (needed <= 0.0001f) {
            return MIN_TILE_LEVEL
        }

        val level = ceil(log2(needed.toDouble()) * LEVEL_STEPS_PER_OCTAVE).toInt()

        /*
         * LOD hysteresis。
         *
         * 这个非常重要。
         * zoom 在两个 level 边界附近抖动时，不要反复：
         *
         * level 3
         * -> level 4
         * -> level 3
         * -> level 4
         *
         * 否则会不断创建 tile / 释放 tile / 解码。
         */
        val current = currentLevel
        if (current != Int.MIN_VALUE) {
            val currentScale = textureScale(current)

            if (needed <= currentScale * LEVEL_HYSTERESIS_BLUR &&
                currentScale <= needed * LEVEL_HYSTERESIS_OVERSCALE
            ) {
                return current
            }
        }

        return level.coerceIn(MIN_TILE_LEVEL, MAX_TILE_LEVEL)
    }

    // =========================================================
    // Visible tiles
    // =========================================================

    /**
     * 更新当前页面可见 tile。
     *
     * 普通平移：
     *      level 不变
     *      ↓
     *      只计算新的 row/col
     *      ↓
     *      不产生 fallback
     *      不释放当前 LOD
     *
     * 缩放：
     *      level 改变
     *      ↓
     *      当前已解码 tile -> fallback
     *      ↓
     *      创建新的 LOD
     */
    internal fun updateVisibleTiles(visibleDoc: Rect, zoom: Float, request: Boolean): Boolean {
        // -----------------------------------------------------
        // Crop 尚未完成
        // -----------------------------------------------------
        if (isCropPending) {
            val hadTiles = visibleTiles.isNotEmpty()

            if (hadTiles) {
                releaseAllContent(releaseThumb = false)
            }

            return hadTiles
        }

        // -----------------------------------------------------
        // 页面不在 viewport
        // -----------------------------------------------------
        if (baseRect.width <= 0f ||
            baseRect.height <= 0f ||
            visibleDoc.left >= baseRect.right ||
            visibleDoc.right <= baseRect.left ||
            visibleDoc.top >= baseRect.bottom ||
            visibleDoc.bottom <= baseRect.top
        ) {
            val hadTiles = visibleTiles.isNotEmpty()
            clearVisibleTiles()
            return hadTiles
        }

        val previousVisible = visibleTiles

        // =====================================================
        // 1. 判断 LOD
        // =====================================================

        /*
         * request == false：
         * 普通拖动过程中不要因为每一帧 zoom 浮点变化就重新计算 LOD。
         * request == true：
         * 才允许根据 zoom 检查是否需要切换 LOD。
         */
        val level = if (request || currentLevel == Int.MIN_VALUE) {
            levelFor(zoom)
        } else {
            currentLevel
        }

        val levelChanged = level != currentLevel

        // =====================================================
        // 2. LOD 改变
        // =====================================================
        if (levelChanged) {
            /*
             * 只有这里产生 fallback。
             * thumbnail 永远存在。
             */
            releaseFallbackTiles()

            val retained = ArrayList<PageNode>(tileNodes.size)

            /*
             * 当前所有已经成功解码的 tile 都可以成为旧 LOD fallback。
             *
             * 未解码的 node 没必要留下。
             */
            for (node in tileNodes.values) {
                val bitmap = node.bitmap

                if (bitmap != null && !bitmap.isRecycled() && !node.removed.get()) {
                    retained.add(node)
                } else {
                    node.release()
                }
            }
            fallbackTiles = retained

            /*
             * 新 LOD 使用新的 tileNodes。
             *
             * 旧 node 仍然被 fallbackTiles 持有，
             * 所以不会被释放。
             */
            tileNodes.clear()
            visibleTiles = emptyList()
            currentLevel = level
            resetVisibleRange()
        }

        // =====================================================
        // 3. 当前 LOD 的 tile 范围
        // =====================================================
        val cols = colsAt(level)
        val rows = rowsAt(level)

        val localLeft = ((visibleDoc.left - baseRect.left) / baseRect.width).coerceIn(0f, 1f)
        val localRight = ((visibleDoc.right - baseRect.left) / baseRect.width).coerceIn(0f, 1f)
        val localTop = ((visibleDoc.top - baseRect.top) / baseRect.height).coerceIn(0f, 1f)
        val localBottom = ((visibleDoc.bottom - baseRect.top) / baseRect.height).coerceIn(0f, 1f)

        val colStart = floor(localLeft * cols).toInt().coerceIn(0, cols - 1)
        val colEnd = (ceil(localRight * cols).toInt() - 1).coerceIn(0, cols - 1)
        val rowStart = floor(localTop * rows).toInt().coerceIn(0, rows - 1)
        val rowEnd = (ceil(localBottom * rows).toInt() - 1).coerceIn(0, rows - 1)

        // =====================================================
        // 4. 最重要的平移优化
        // =====================================================

        /*
         * 如果 viewport 只是移动，
         * 但仍然处于完全相同的 tile row/col 范围：
         *
         *      不创建 node
         *      不重建 visibleTiles
         *      不重新计算 geometry
         *
         * 唯一需要做的就是检查：
         *
         *      是否有 bitmap 被回收
         *
         * 如果没有，直接 return。
         *
         * 这是纯平移路径最重要的优化。
         */
        if (colStart == lastColStart &&
            colEnd == lastColEnd &&
            rowStart == lastRowStart &&
            rowEnd == lastRowEnd
        ) {
            /*
             * requestPendingDecodes() 本身只处理：
             * bitmap == null
             * 且状态允许重新提交的 node。
             * 不会重新创建 tile。
             */
            return if (request) {
                requestPendingDecodes(visibleTiles)
            } else {
                false
            }
        }

        // =====================================================
        // 5. viewport 跨越了新的 tile
        // =====================================================
        lastColStart = colStart
        lastColEnd = colEnd
        lastRowStart = rowStart
        lastRowEnd = rowEnd

        val scale = textureScale(level)
        val nodes = ArrayList<PageNode>((colEnd - colStart + 1) * (rowEnd - rowStart + 1))

        // =====================================================
        // 6. 创建 / 复用 tile
        // =====================================================
        for (row in rowStart..rowEnd) {
            var col = colStart
            while (col <= colEnd) {
                val key = tileKey(level, row, col)
                val existing = findNode(key)
                val node = existing ?: createNode(
                    key,
                    level,
                    row,
                    col,
                    Rect(
                        col.toFloat() / cols,
                        row.toFloat() / rows,
                        (col + 1).toFloat() / cols,
                        (row + 1).toFloat() / rows
                    ),
                    scale
                )?.also { tileNodes[it.key] = it }

                if (node != null) {
                    nodes.add(node)
                }
                col++
            }
        }

        // =====================================================
        // 7. 清理离屏 tile
        // =====================================================
        var retainedOffscreen = tileNodes.size - nodes.size
        val iterator = tileNodes.values.iterator()

        while (iterator.hasNext()) {
            val node = iterator.next()
            val inRange = node.level == level &&
                node.row >= rowStart && node.row <= rowEnd &&
                node.col >= colStart && node.col <= colEnd

            if (!inRange && (node.bitmap == null || retainedOffscreen > MAX_RETAINED_TILES)) {
                node.release()
                iterator.remove()
                retainedOffscreen--
            }
        }

        visibleTiles = nodes

        // =====================================================
        // 8. 判断可见 tile 集合是否真的改变
        // =====================================================
        var changed = levelChanged || previousVisible.size != nodes.size

        if (!changed) {
            for (i in nodes.indices) {
                if (previousVisible[i] !== nodes[i]) {
                    changed = true
                    break
                }
            }
        }

        // =====================================================
        // 9. 请求 bitmap
        // =====================================================
        if (request && requestPendingDecodes(nodes)) {
            changed = true
        }

        // =====================================================
        // 10. 当前 LOD 全部 READY
        // =====================================================

        // 这里允许释放 fallback。但 thumbnail 永远不会受到影响。
        if (fallbackTiles.isNotEmpty() && nodes.isNotEmpty() &&
            nodes.all {
                val bitmap = it.bitmap
                bitmap != null && !bitmap.isRecycled()
            }
        ) {
            releaseFallbackTiles()
        }

        return changed
    }

    // =========================================================
    // Decode request
    // =========================================================

    /**
     * 检查当前可见 tile。
     * 已经：
     *      READY
     *      QUEUED
     *      RUNNING
     * 都不能重复提交。
     */
    private fun requestPendingDecodes(nodes: List<PageNode>): Boolean {
        var changed = false
        val now = System.currentTimeMillis()

        for (node in nodes) {
            if (node.removed.get()) {
                continue
            }

            // -------------------------------------------------
            // Bitmap 已经正常存在
            // -------------------------------------------------
            val current = node.bitmap

            if (current != null && !current.isRecycled()) {
                if (node.decodeStatus.get() != DecodeStatus.READY) {
                    node.decodeStatus.set(DecodeStatus.READY)
                }
                continue
            }

            // -------------------------------------------------
            // Bitmap 已经被回收
            // -------------------------------------------------
            if (current != null && current.isRecycled()) {
                node.bitmap = null
                node.decodeStatus.set(DecodeStatus.IDLE)
                changed = true
            }

            when (node.decodeStatus.get()) {
                DecodeStatus.IDLE -> {
                    requestDecode(node)
                }

                DecodeStatus.QUEUED -> {
                    /*
                     * 已经进入 DecodeService。
                     *
                     * 不要重新提交。
                     */
                }

                DecodeStatus.RUNNING -> {
                    /*
                     * MuPDF 正在执行。
                     *
                     * 即使已经超过 3 秒，
                     * 也绝对不能在这里重新提交。
                     */
                }

                DecodeStatus.DECODED -> {
                    /*
                     * bitmap 已经从 native 解码完成，
                     * 正在等待主线程发布。
                     *
                     * 不能重新提交。
                     */
                }

                DecodeStatus.READY -> {
                    /*
                     * 正常情况下上面的 bitmap
                     * 已经 continue。
                     */
                }

                DecodeStatus.FAILED -> {
                    /*
                     * 只有明确失败，
                     * 并且冷却时间到了，
                     * 才允许重新提交。
                     */
                    if (now >= node.retryAfter) {
                        if (node.decodeStatus.compareAndSet(DecodeStatus.FAILED, DecodeStatus.IDLE)) {
                            requestDecode(node)
                        }
                    }
                }
            }
        }

        return changed
    }

    private fun findNode(key: Long): PageNode? {
        return tileNodes[key]
    }

    // =========================================================
    // Create node
    // =========================================================

    /**
     * 创建一个 LOD tile。
     *
     * 这里保留无缝方案。
     *
     * 不增加 bleed。
     * 不向外扩张 srcRect。
     * 不改变 fraction。
     *
     * 相邻 tile 仍然使用相同的 round 边界。
     */
    private fun createNode(
        key: Long,
        level: Int,
        row: Int,
        col: Int,
        fraction: Rect,
        scale: Float
    ): PageNode? {
        // -----------------------------------------------------
        // 文档空间目标矩形取整
        // -----------------------------------------------------
        val dstLeft = round(baseRect.left + fraction.left * baseRect.width)
        val dstTop = round(baseRect.top + fraction.top * baseRect.height)
        val dstRight = round(baseRect.left + fraction.right * baseRect.width)
        val dstBottom = round(baseRect.top + fraction.bottom * baseRect.height)

        if (dstRight <= dstLeft || dstBottom <= dstTop) {
            return null
        }

        // -----------------------------------------------------
        // 由目标矩形反算内容区域
        // -----------------------------------------------------
        val contentLeft = if (fraction.left <= 0f) {
            geometry.left
        } else {
            geometry.left + (dstLeft - baseRect.left) / baseRect.width * geometry.width
        }

        val contentTop = if (fraction.top <= 0f) {
            geometry.top
        } else {
            geometry.top + (dstTop - baseRect.top) / baseRect.height * geometry.height
        }

        val contentRight = if (fraction.right >= 1f) {
            geometry.left + geometry.width
        } else {
            geometry.left + (dstRight - baseRect.left) / baseRect.width * geometry.width
        }

        val contentBottom = if (fraction.bottom >= 1f) {
            geometry.top + geometry.height
        } else {
            geometry.top + (dstBottom - baseRect.top) / baseRect.height * geometry.height
        }

        // -----------------------------------------------------
        // 纹理像素边界
        // 注意：
        // 这里不要再增加 bleed。
        // -----------------------------------------------------
        val tx = round(contentLeft * scale)
        val ty = round(contentTop * scale)
        val tx2 = round(contentRight * scale)
        val ty2 = round(contentBottom * scale)
        val outWidth = (tx2 - tx).toInt().coerceAtLeast(1)
        val outHeight = (ty2 - ty).toInt().coerceAtLeast(1)

        if (outWidth > 4096 || outHeight > 4096) {
            return null
        }

        // -----------------------------------------------------
        // 归一化绘制矩形
        // -----------------------------------------------------
        val snappedFraction = Rect(
            (dstLeft - baseRect.left) / baseRect.width,
            (dstTop - baseRect.top) / baseRect.height,
            (dstRight - baseRect.left) / baseRect.width,
            (dstBottom - baseRect.top) / baseRect.height
        )

        return PageNode(
            key = key,
            cacheKey = "tile/$index/${geometry.id}/$level/$row/$col",
            level = level,
            row = row,
            col = col,
            fraction = snappedFraction,
            srcRect = Rect(tx, ty, tx2, ty2),
            outWidth = outWidth,
            outHeight = outHeight,
            textureScale = scale,
            crop = pageViewState.isCropEnabled()
        )
    }

    // =========================================================
    // Thumbnail
    // =========================================================

    internal fun requestThumbnail() {
        if (thumbBitmap?.isRecycled() == true) {
            releaseThumbnail()
        }

        val service = pageViewState.decodeService ?: return

        val (thumbWidth, thumbHeight) = DecoderAdapter.calculateThumbnailSize(aPage.width, aPage.height)

        val geometryId = geometry.id

        val key = "thumb-$index-" +
            "${thumbWidth}x${thumbHeight}-" +
            "$geometryId-" +
            "${pageViewState.isCropEnabled()}"

        // -----------------------------------------------------
        // geometry 已改变
        // -----------------------------------------------------
        if (thumbBitmap != null && thumbKey != key) {
            releaseThumbnail()
        }

        if (thumbBitmap != null || thumbLoading.get()) {
            return
        }

        // -----------------------------------------------------
        // Cache
        // -----------------------------------------------------
        val cached = ImageCache.acquirePage(key)

        if (cached != null) {
            if (!isCropPending) {
                thumbBitmap = cached
                thumbKey = key
                return
            }

            /*
             * crop 尚未完成。
             *
             * 缓存里的 thumbnail 可能是不切边版本，
             * 不能直接显示。
             */
            ImageCache.releasePage(cached)
        }

        thumbKey = key
        thumbLoading.set(true)

        val task = DecodeTask(
            type = TaskType.PAGE,
            pageIndex = index,
            key = key,
            aPage = aPage,
            zoom = 1f,
            pageSliceBounds = Rect(0f, 0f, 1f, 1f),
            width = thumbWidth,
            height = thumbHeight,
            crop = pageViewState.isCropEnabled(),
            callback = object : DecodeCallback {
                override fun onDecodeComplete(
                    bitmap: androidx.compose.ui.graphics.ImageBitmap?,
                    isThumb: Boolean,
                    error: Throwable?
                ) {
                    if (bitmap == null || pageViewState.isShutdown()) {
                        thumbLoading.set(false)
                        return
                    }

                    val newState = ImageCache.putPage(key, bitmap)
                    val acquired = newState.acquire()

                    pageViewState.mainScope.launch {
                        thumbLoading.set(false)

                        if (acquired &&
                            !pageViewState.isShutdown() &&
                            thumbKey == key &&
                            thumbBitmap == null
                        ) {
                            thumbBitmap = newState
                        } else if (acquired) {
                            ImageCache.releasePage(newState)
                        }

                        loadLinks()

                        if (!pageViewState.isShutdown() &&
                            thumbKey == key &&
                            pageViewState.isCropEnabled()
                        ) {
                            pageViewState.onCropProbeFinished(
                                this@Page,
                                success = true,
                                fromThumbnail = true
                            )
                        }
                    }
                }

                override fun shouldRender(pageNumber: Int, isFullPage: Boolean): Boolean {
                    return thumbKey == key &&
                        !pageViewState.isShutdown() &&
                        pageViewState.isPageWanted(pageNumber)
                }

                override fun onFinish(pageNumber: Int) {
                    thumbLoading.set(false)
                }
            }
        )

        service.submitTask(task)
    }

    // =========================================================
    // Release
    // =========================================================

    internal fun clearVisibleTiles() {
        releaseAllContent(releaseThumb = true)
    }

    private fun releaseAllContent(releaseThumb: Boolean) {
        releaseTileNodes()
        releaseFallbackTiles()
        if (releaseThumb) {
            releaseThumbnail()
        }

        currentLevel = Int.MIN_VALUE
        resetVisibleRange()
    }

    private fun releaseFallbackTiles() {
        for (node in fallbackTiles) {
            node.release()
        }

        fallbackTiles = emptyList()
    }

    private fun releaseTileNodes() {
        for (node in tileNodes.values) {
            node.release()
        }

        tileNodes.clear()
        visibleTiles = emptyList()
    }

    private fun releaseThumbnail() {
        thumbBitmap?.let {
            ImageCache.releasePage(it)
        }

        thumbBitmap = null
        thumbLoading.set(false)
        thumbKey = null
    }

    // =========================================================
    // Decode
    // =========================================================

    private fun requestDecode(node: PageNode) {
        if (pageViewState.isShutdown()) {
            return
        }

        val service = pageViewState.decodeService ?: return
        // -----------------------------------------------------
        // 只有 IDLE 才允许提交。
        //
        // 这一步解决：
        //
        // updateVisibleTiles()
        // 多次调用
        // ->
        // 同一个 node 重复 submit
        // -----------------------------------------------------
        if (!node.decodeStatus.compareAndSet(DecodeStatus.IDLE, DecodeStatus.QUEUED)) {
            return
        }

        // 每一次真正的请求都有独立 generation。
        //
        // 如果 node 后来被 release，
        // 老任务即使已经在 MuPDF 里执行，
        // 回来之后也不能写回这个 node。
        val generation = node.requestGeneration.incrementAndGet()

        node.retryAfter = 0L

        // -----------------------------------------------------
        // 先查 Cache
        // -----------------------------------------------------
        val cached = ImageCache.acquireNode(node.cacheKey)
        if (cached != null) {
            if (!cached.isRecycled()) {
                node.bitmap = cached
                node.decodeStatus.set(DecodeStatus.READY)
            } else {
                ImageCache.releaseNode(cached)
                node.decodeStatus.set(DecodeStatus.IDLE)
            }

            return
        }

        // -----------------------------------------------------
        // 创建 DecodeTask
        // -----------------------------------------------------
        val task = DecodeTask(
            type = TaskType.NODE,
            pageIndex = index,
            key = node.cacheKey,
            aPage = aPage,
            zoom = node.textureScale,
            pageSliceBounds = node.srcRect,
            width = node.outWidth,
            height = node.outHeight,
            crop = node.crop,
            callback = object : DecodeCallback {
                private fun isCurrentRequest(): Boolean {
                    return generation == node.requestGeneration.get() &&
                        !node.removed.get() &&
                        !pageViewState.isShutdown()
                }

                override fun onStart(pageNumber: Int) {
                    if (isCurrentRequest()) {
                        node.decodeStatus.compareAndSet(DecodeStatus.QUEUED, DecodeStatus.RUNNING)
                    }
                }

                override fun onDecodeComplete(
                    bitmap: androidx.compose.ui.graphics.ImageBitmap?,
                    isThumb: Boolean,
                    error: Throwable?
                ) {
                    if (!isCurrentRequest()) {
                        return
                    }

                    // -------------------------------------------------
                    // 解码失败
                    // -------------------------------------------------
                    if (bitmap == null || error != null) {
                        node.retryAfter = System.currentTimeMillis() + DECODE_RETRY_DELAY_MS
                        node.decodeStatus.set(DecodeStatus.FAILED)
                        return
                    }

                    /*
                     * Native decode 已经完成。
                     *
                     * 此时不要直接 READY。
                     *
                     * 因为 bitmap 还没有正式发布到 node.bitmap。
                     */
                    node.decodeStatus.set(DecodeStatus.DECODED)

                    val newState = ImageCache.putNode(node.cacheKey, bitmap)
                    val acquired = newState.acquire()

                    pageViewState.mainScope.launch {
                        // ---------------------------------------------
                        // 老任务已经失效
                        // ---------------------------------------------
                        if (generation != node.requestGeneration.get() ||
                            node.removed.get() ||
                            pageViewState.isShutdown()
                        ) {
                            if (acquired) {
                                ImageCache.releaseNode(newState)
                            }
                            return@launch
                        }

                        // ---------------------------------------------
                        // 发布 bitmap
                        // ---------------------------------------------
                        if (acquired && !newState.isRecycled()) {
                            node.bitmap?.let {
                                ImageCache.releaseNode(it)
                            }

                            node.bitmap = newState
                            node.decodeStatus.set(DecodeStatus.READY)
                        } else {
                            if (acquired) {
                                ImageCache.releaseNode(newState)
                            }

                            node.retryAfter = System.currentTimeMillis() + DECODE_RETRY_DELAY_MS
                            node.decodeStatus.set(DecodeStatus.FAILED)
                        }

                        /*
                         * 当前 LOD 全部 READY 后，
                         * fallback 可以释放。
                         *
                         * thumbnail 完全不受影响。
                         */
                        if (fallbackTiles.isNotEmpty() &&
                            visibleTiles.isNotEmpty() &&
                            visibleTiles.all {
                                val state = it.bitmap
                                state != null && !state.isRecycled()
                            }
                        ) {
                            releaseFallbackTiles()
                        }
                    }
                }

                override fun shouldRender(pageNumber: Int, isFullPage: Boolean): Boolean {
                    return isCurrentRequest() && pageViewState.isPageWanted(pageNumber)
                }

                override fun onFinish(pageNumber: Int) {
                    if (!isCurrentRequest()) {
                        return
                    }

                    /*
                     * 如果 onDecodeComplete() 已经把状态推进到
                     * DECODED / READY / FAILED，
                     * 这里绝对不能再改回 IDLE。
                     *
                     * 否则就会出现：
                     *
                     * RUNNING
                     * -> DECODED
                     * -> onFinish
                     * -> IDLE
                     *
                     * 下一次刷新又提交一次。
                     */
                    val status = node.decodeStatus.get()
                    if (status == DecodeStatus.QUEUED || status == DecodeStatus.RUNNING) {
                        node.decodeStatus.set(DecodeStatus.IDLE)
                    }
                }
            }
        )

        service.submitTask(task)
    }

    // =========================================================
    // Draw
    // =========================================================

    /**
     * 页面最终绘制顺序：
     *      1. thumbnail      永远存在
     *      2. fallback       只有 LOD 切换存在
     *      3. visibleTiles   当前 LOD
     *
     * 非常重要：
     * thumbnail 不能因为 current LOD 全部 READY 就关闭。
     *
     * 原因：
     * 页面只要发生轻微移动，某个tile可能因为viewport改变而暂时不在 visibleTiles。
     * 如果此时没有 thumbnail，页面背景会直接露出来。
     * 所以 thumbnail 是稳定底图，而不是普通 LOD。
     */
    internal fun drawTiles(drawScope: DrawScope) {
        if (baseRect.width <= 0f || baseRect.height <= 0f) {
            return
        }

        var allTilesReady = visibleTiles.isNotEmpty()

        if (allTilesReady) {
            for (node in visibleTiles) {
                val state = node.bitmap

                if (state == null || state.isRecycled()) {
                    allTilesReady = false
                    break
                }
            }
        }

        // =====================================================
        // LAYER 0 Thumbnail
        // 永远绘制。
        // =====================================================
        thumbBitmap?.let { state ->
            if (!state.isRecycled()) {
                drawBitmap(drawScope, state, baseRect)
            }
        }

        // =====================================================
        // LAYER 1 Fallback
        // 只有当前 LOD 尚未全部完成时才需要。
        // 如果当前 LOD 已经全部 READY，
        // 旧 LOD 没必要继续 overdraw。
        // =====================================================
        if (!allTilesReady && fallbackTiles.isNotEmpty()) {
            for (node in fallbackTiles) {
                val state = node.bitmap

                if (state != null && !state.isRecycled()) {
                    drawBitmap(drawScope, state, node.docRect(baseRect))
                }
            }
        }

        // =====================================================
        // LAYER 2 Current LOD
        // 当前已经解码成功的 tile 永远绘制。
        // =====================================================
        for (node in visibleTiles) {
            val state = node.bitmap

            if (state != null && !state.isRecycled()) {
                drawBitmap(drawScope, state, node.docRect(baseRect))
            }
        }
    }

    /**
     * 所有 tile 都统一使用 round。
     * 不使用：
     *      floor(left)
     *      ceil(right)
     * 这种向外扩张方式。
     * 相邻 tile 共用同一条计算后的边界。
     */
    private fun drawBitmap(drawScope: DrawScope, state: BitmapState, rect: Rect) {
        val left = round(rect.left).toInt()
        val top = round(rect.top).toInt()
        val right = round(rect.right).toInt()
        val bottom = round(rect.bottom).toInt()

        drawScope.drawImage(
            image = state.bitmap,
            dstOffset = IntOffset(left, top),
            dstSize = IntSize(
                (right - left).coerceAtLeast(1),
                (bottom - top).coerceAtLeast(1)
            )
        )
    }

    // =========================================================
    // Text
    // =========================================================

    public fun loadText() {
        if (textLoaded || pageViewState.textSelector == null) {
            return
        }

        structuredText = pageViewState.textSelector.getStructuredText(index)
        textLoaded = true
    }

    public fun clearTextSelection() {
        currentSelection = null
        isSelecting = false
        selectionStartPoint = null
    }

    // =========================================================
    // Links
    // =========================================================

    public fun loadLinks() {
        if (linksLoaded) {
            return
        }

        val loaded = pageViewState.state.getPageLinks(index)

        if (loaded.isNotEmpty()) {
            links = loaded
            linksLoaded = true
        }
    }

    internal fun ensureLinks() {
        loadLinks()
    }

    public fun findLinkAtPoint(docX: Float, docY: Float): Hyperlink? {
        if (links.isEmpty() || !baseRect.contains(Offset(docX, docY))) {
            return null
        }

        val point = geometry.docToOriginal(docX, docY, baseRect)
        return Hyperlink.findLinkAtPoint(links, point.x, point.y)
    }

    // =========================================================
    // Text selection
    // =========================================================

    public fun startTextSelection(docX: Float, docY: Float): Boolean {
        if (structuredText == null) {
            loadText()
        }

        val original = geometry.docToOriginal(docX, docY, baseRect)
        val startPoint = PagePoint(original.x, original.y)

        if (structuredText == null) {
            return false
        }

        isSelecting = true
        selectionStartPoint = Offset(docX, docY)
        currentSelection = TextSelection(
            startPoint = startPoint,
            endPoint = startPoint,
            text = "",
            quads = emptyArray()
        )
        return true
    }

    public fun updateTextSelection(docX: Float, docY: Float) {
        if (!isSelecting || selectionStartPoint == null) {
            return
        }

        val structText = structuredText ?: return
        val startPoint = currentSelection?.startPoint ?: return
        val original = geometry.docToOriginal(docX, docY, baseRect)
        val endPoint = PagePoint(original.x, original.y)

        if (startPoint.x != endPoint.x || startPoint.y != endPoint.y) {
            val quads = structText.highlight(startPoint, endPoint)
            val selectedText = structText.selectText(index, startPoint, endPoint)

            currentSelection = TextSelection(
                startPoint = startPoint,
                endPoint = endPoint,
                text = selectedText,
                quads = quads
            )
        }
    }

    public fun endTextSelection(): TextSelection? {
        isSelecting = false
        selectionStartPoint = null
        val selection = currentSelection
        return if (selection != null && selection.text.isNotBlank() && selection.quads.isNotEmpty()) {
            selection
        } else {
            null
        }
    }

    // =========================================================
    // Recycle
    // =========================================================

    internal fun recycle() {
        clearVisibleTiles()
        clearTextSelection()

        links = emptyList()
        linksLoaded = false
        structuredText = null
        textLoaded = false
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) {
            return true
        }

        if (other == null || this::class != other::class) {
            return false
        }

        return index == (other as Page).index
    }

    override fun hashCode(): Int {
        return index
    }

    override fun toString(): String {
        return "Page(" +
            "page=$index, " +
            "base=$baseRect, " +
            "geometry=$geometry" +
            ")"
    }

    private companion object {

        /**
         * 已解码的离屏 tile。
         *
         * 注意：
         * 这些只是当前 Page 内的少量保留。
         * 真正长期缓存由 ImageCache 管理。
         */
        const val MAX_RETAINED_TILES = 4

        /**
         * LOD 迟滞。
         */
        const val LEVEL_HYSTERESIS_BLUR = 1.10f

        const val LEVEL_HYSTERESIS_OVERSCALE = 1.30f

        /**
         * 明确失败后的重试间隔。
         *
         * 注意：
         * 这是 FAILED -> IDLE 的 cooldown，
         * 不是 RUNNING 超时。
         *
         * 正在 MuPDF 中执行超过这个时间也绝不会重试。
         */
        const val DECODE_RETRY_DELAY_MS = 1500L
    }
}
