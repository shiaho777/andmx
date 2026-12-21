package com.andmx.computeruse

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Point
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Base64
import android.util.Log
import android.view.Display
import android.view.WindowManager
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class ScreenCaptor(private val context: Context) {
    companion object {
        private const val TAG = "ScreenCaptor"
        const val MAX_EDGE = 1024
        private const val VD_NAME = "AndMXCapture"

        @Volatile private var shared: ScreenCaptor? = null

        fun get(context: Context): ScreenCaptor {
            shared?.let { return it }
            return synchronized(this) {
                shared ?: ScreenCaptor(context.applicationContext).also { shared = it }
            }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val displays = context.getSystemService(DisplayManager::class.java)
    private val display get() = displays.getDisplay(Display.DEFAULT_DISPLAY)
    private val metricsContext by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            context.createDisplayContext(display).createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION, null)
        } else context
    }

    private var projection: MediaProjection? = null
    private var activeGrant: ProjectionGrant? = null
    private var imageReader: ImageReader? = null
    @Volatile private var virtualDisplay: VirtualDisplay? = null
    private var geometry: CaptureGeometry? = null
    private var latest: Image? = null
    private var packedPixels: ByteBuffer? = null
    private val firstFrame = MutableStateFlow<CaptureGeometry?>(null)
    private var publishAfter = 0L
    private var publishDeadline = 0L
    private val publishResizedFrame = Runnable {
        synchronized(this) {
            if (latest != null) firstFrame.value = geometry
            publishDeadline = 0L
        }
    }
    val isActive: Boolean get() = virtualDisplay != null

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) = Unit
        override fun onDisplayRemoved(id: Int) = Unit

        override fun onDisplayChanged(id: Int) {
            if (id != Display.DEFAULT_DISPLAY) return
            synchronized(this@ScreenCaptor) {
                val current = geometry ?: return
                if (Build.VERSION.SDK_INT < 34) {
                    refreshLegacySize()
                } else if (current.rotation != display.rotation) {
                    resize(current.width, current.height)
                }
            }
        }
    }

    private fun displaySize(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= 34) {
            val bounds = metricsContext.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
            return bounds.width() to bounds.height()
        }
        val size = Point()
        @Suppress("DEPRECATION")
        display.getRealSize(size)
        return size.x to size.y
    }

    @Synchronized
    fun ensureStarted(): Boolean {
        if (isActive) return true
        val grant = MediaProjectionManagerHolder.grant ?: return false
        val manager = context.getSystemService(MediaProjectionManager::class.java)
        activeGrant = grant
        return try {
            val owner = checkNotNull(manager.getMediaProjection(grant.resultCode, grant.data))
            projection = owner
            owner.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    synchronized(this@ScreenCaptor) {
                        if (projection === owner) ScreenCaptureService.stop(context)
                    }
                }

                override fun onCapturedContentResize(width: Int, height: Int) {
                    synchronized(this@ScreenCaptor) {
                        if (projection === owner) resize(width, height)
                    }
                }
            }, main)
            val (width, height) = displaySize()
            val size = CaptureGeometry(width, height, display.rotation)
            val reader = newReader(size)
            imageReader = reader
            geometry = size
            virtualDisplay = checkNotNull(owner.createVirtualDisplay(
                VD_NAME, size.imageWidth, size.imageHeight, metricsContext.resources.configuration.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.surface, null, null,
            ))
            displays.registerDisplayListener(displayListener, main)
            true
        } catch (failure: RuntimeException) {
            Log.w(TAG, "Unable to start screen capture", failure)
            release()
            false
        }
    }

    @Synchronized
    private fun refreshLegacySize() {
        if (!isActive) return
        val (width, height) = displaySize()
        resize(width, height)
    }

    private fun resize(width: Int, height: Int) {
        val output = virtualDisplay ?: return
        val old = geometry ?: return
        val rotation = display.rotation
        if (width <= 0 || height <= 0 || (old.width == width && old.height == height && old.rotation == rotation)) return
        val next = CaptureGeometry(width, height, rotation)
        var replacement: ImageReader? = null
        try {
            replacement = newReader(next)
            output.surface = null
            output.resize(next.imageWidth, next.imageHeight, metricsContext.resources.configuration.densityDpi)
            output.surface = replacement.surface
            closeReader()
            geometry = next
            imageReader = replacement
            val now = SystemClock.uptimeMillis()
            val scale = Settings.Global.getFloat(context.contentResolver, Settings.Global.TRANSITION_ANIMATION_SCALE, 1f)
            val animationMs = context.resources.getInteger(android.R.integer.config_mediumAnimTime)
            publishAfter = now + (animationMs * scale).toLong().coerceIn(0L, 800L)
            publishDeadline = now + 1_000L
        } catch (failure: RuntimeException) {
            replacement?.close()
            Log.w(TAG, "Unable to resize screen capture", failure)
            ScreenCaptureService.stop(context)
        }
    }

    private fun newReader(size: CaptureGeometry): ImageReader {
        return ImageReader.newInstance(size.imageWidth, size.imageHeight, PixelFormat.RGBA_8888, 3).also { reader ->
            reader.setOnImageAvailableListener({
                synchronized(this) {
                    if (imageReader === reader) refreshFrame(reader)
                }
            }, main)
        }
    }

    private fun refreshFrame(reader: ImageReader) {
        val frame = reader.acquireLatestImage() ?: return
        latest?.close()
        latest = frame
        if (publishDeadline == 0L) {
            firstFrame.value = geometry
        } else {
            main.removeCallbacks(publishResizedFrame)
            val now = SystemClock.uptimeMillis()
            if (now >= publishDeadline) publishResizedFrame.run()
            else main.postAtTime(publishResizedFrame, (now + 150L).coerceIn(publishAfter, publishDeadline))
        }
    }

    @Synchronized
    internal fun coordinateSpace(seen: CaptureGeometry?): CaptureGeometry? {
        if (seen == null || seen !== firstFrame.value || seen.rotation != display.rotation) return null
        val (width, height) = displaySize()
        return seen.takeIf { it.width == width && it.height == height }
    }

    internal suspend fun captureWhenReady(): CapturedScreen? = withContext(Dispatchers.Default) {
        val epoch = ScreenControl.current.epoch
        if (!ScreenControl.valid(epoch) || !context.screenUnlocked()) return@withContext null
        val service = AndmxAccessibilityService.instance
        val stamp = service?.windowStamp()
        if (service != null && stamp == null) return@withContext null
        val grant = MediaProjectionManagerHolder.grant ?: return@withContext null
        if (Build.VERSION.SDK_INT < 34) withContext(Dispatchers.Main.immediate) { refreshLegacySize() }
        withTimeoutOrNull(2_000L) {
            var captured: CapturedScreen? = null
            while (captured == null) {
                val (size, current) = combine(firstFrame, MediaProjectionManagerHolder.grants, ::Pair)
                    .first { (frame, owner) -> frame != null || owner !== grant }
                if (current !== grant || size == null) return@withTimeoutOrNull null
                val bitmap = try {
                    synchronized(this@ScreenCaptor) {
                        if (geometry !== size) null else latest?.let(::imageToBitmap)
                    }
                } catch (failure: RuntimeException) {
                    Log.w(TAG, "Unable to read screen pixels", failure)
                    return@withTimeoutOrNull null
                } ?: continue
                val url = try {
                    val out = ByteArrayOutputStream()
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) return@withTimeoutOrNull null
                    "data:image/png;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                } finally {
                    bitmap.recycle()
                }
                if (MediaProjectionManagerHolder.grant !== grant) return@withTimeoutOrNull null
                if (!ScreenControl.valid(epoch) || !context.screenUnlocked() || service !== AndmxAccessibilityService.instance ||
                    service?.windowStamp() != stamp) return@withTimeoutOrNull null
                if (firstFrame.value === size) captured = CapturedScreen(url, size, stamp)
            }
            captured
        }
    }

    private fun imageToBitmap(image: Image): Bitmap {
        val plane = image.planes[0]
        val buffer = plane.buffer.apply { rewind() }
        val rowBytes = image.width * 4
        val pixels = if (plane.rowStride == rowBytes) buffer else {
            val packed = packedPixels ?: ByteBuffer.allocateDirect(rowBytes * image.height).also { packedPixels = it }
            packed.clear()
            for (row in 0 until image.height) {
                val offset = row * plane.rowStride
                buffer.limit(offset + rowBytes)
                buffer.position(offset)
                packed.put(buffer)
            }
            packed.flip()
            packed
        }
        return Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888).also {
            it.copyPixelsFromBuffer(pixels)
        }
    }

    private fun closeReader() {
        main.removeCallbacks(publishResizedFrame)
        publishDeadline = 0L
        firstFrame.value = null
        latest?.close()
        latest = null
        imageReader?.setOnImageAvailableListener(null, null)
        imageReader?.close()
        imageReader = null
        packedPixels = null
        geometry = null
    }

    @Synchronized
    fun release() {
        displays.unregisterDisplayListener(displayListener)
        virtualDisplay?.release()
        virtualDisplay = null
        closeReader()
        val owner = projection
        projection = null
        owner?.stop()
        if (activeGrant != null && MediaProjectionManagerHolder.grant === activeGrant) {
            MediaProjectionManagerHolder.reset()
        }
        activeGrant = null
    }
}
