package com.archko.reader.pdf.component

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import com.archko.reader.pdf.cache.BitmapState
import com.archko.reader.pdf.cache.ImageCache
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * 单块 tile 在屏幕上的最大边长。
 * 网格按当前显示尺寸切分，保证每块不超过这个像素预算。
 */
internal const val TILE_MAX_PX: Float = 1536f

/**
 * 缩放档位按半个 octave 量化，每 0.5 个 octave 才切换一次网格/缓存档。
 */
internal const val ZOOM_BUCKET_STEPS_PER_OCTAVE: Int = 2

private const val TILE_COL_BITS = 20
private const val TILE_ROW_BITS = 20
private const val TILE_COL_MASK = (1L shl TILE_COL_BITS) - 1
private const val TILE_ROW_MASK = (1L shl TILE_ROW_BITS) - 1

/**
 * 页内 tile 的唯一 key：level/row/col 打包成 Long。
 * level 已包含 zoomBucket/cols/rows，24 位；row/col 各 20 位。
 * 查找时不再创建对象，也没有装箱/哈希分配。
 */
internal fun tileKey(level: Int, row: Int, col: Int): Long {
    return ((level + 128).toLong() shl (TILE_ROW_BITS + TILE_COL_BITS)) or
            ((row.toLong() and TILE_ROW_MASK) shl TILE_COL_BITS) or
            (col.toLong() and TILE_COL_MASK)
}

public enum class DecodeStatus {
    IDLE,       // 未请求
    QUEUED,     // 已进入队列
    RUNNING,    // 正在解码
    DECODED,    // 解码完成，等待发布 bitmap
    READY,      // bitmap 已经可以绘制
    FAILED      // 解码失败
}

/**
 * 一个 LOD tile。
 * fraction 是页内归一化矩形；srcRect 是解码器需要的 level 纹理像素区域。
 */
public class PageNode internal constructor(
    internal val key: Long,
    internal val cacheKey: String,
    internal val level: Int,
    internal val row: Int,
    internal val col: Int,
    internal val fraction: Rect,
    internal val srcRect: Rect,
    internal val outWidth: Int,
    internal val outHeight: Int,
    internal val textureScale: Float,
    internal val crop: Boolean
) {
    internal var bitmap: BitmapState? by mutableStateOf(null)
    internal val removed: AtomicBoolean = AtomicBoolean(false)

    internal val decodeStatus = AtomicReference(DecodeStatus.IDLE)

    internal val requestGeneration = AtomicLong(0L)

    internal var retryAfter: Long = 0L

    // baseRect 在两次 relayout 之间是同一个实例（Rect 不可变），
    // fraction 也是常量，命中缓存即可跳过每帧 4 次乘加。
    private var cachedBase: Rect? = null
    private var cachedDocRect: Rect? = null

    internal fun docRect(base: Rect): Rect {
        val baseRef = cachedBase
        val cached = cachedDocRect
        if (cached != null && baseRef != null && (baseRef === base || baseRef == base)) {
            return cached
        }
        val rect = Rect(
            base.left + fraction.left * base.width,
            base.top + fraction.top * base.height,
            base.left + fraction.right * base.width,
            base.top + fraction.bottom * base.height
        )
        cachedBase = base
        cachedDocRect = rect
        return rect
    }

    internal fun release() {
        removed.set(true)

        // 让已经在执行中的旧任务失效
        requestGeneration.incrementAndGet()

        bitmap?.let {
            ImageCache.releaseNode(it)
        }

        bitmap = null
        decodeStatus.set(DecodeStatus.IDLE)
    }
}
