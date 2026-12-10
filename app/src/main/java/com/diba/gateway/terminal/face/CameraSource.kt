package com.diba.gateway.terminal.face

import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.Camera
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.TextureView

/**
 * Camera for the RA08. The sensor is landscape and the panel is portrait, so the preview is turned 90 degrees and
 * mirrored like a mirror. The face engine is told the same 90 degrees. Frames are delivered as NV21 copies.
 */
class CameraSource(
    private val rotationProvider: () -> Int,
    private val onFrame: (data: ByteArray, width: Int, height: Int) -> Unit
) : TextureView.SurfaceTextureListener {
    companion object { private const val TAG = "CameraSource" }

    /** Degrees to turn the sensor image so it is upright. 90 on the RA08 in portrait, adjusted when the display is turned. */
    @Volatile var rotation = 90; private set

    /** True when the opened camera reports itself as front facing. Android then mirrors the preview before turning it. */
    @Volatile var frontFacing = false; private set

    /**
     * Degrees (clockwise) that turn a raw camera frame into the picture shown on screen, for snapshots.
     * A back camera's preview is the frame turned by [rotation] (and mirrored by the view). A front camera's preview is
     * mirrored by Android, turned by [rotation] and mirrored again by the view, which together turn it the other way.
     */
    val uprightRotation: Int get() = if (frontFacing) (360 - rotation) % 360 else rotation

    @Volatile var previewWidth = 1280; private set
    @Volatile var previewHeight = 720; private set
    @Volatile var opened = false; private set
    @Volatile var error: String? = null; private set

    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var camera: Camera? = null
    private var texture: SurfaceTexture? = null
    private var view: TextureView? = null
    private var wanted = false
    private var onSize: ((Int, Int) -> Unit)? = null

    /** Width divided by height of the picture as it appears on screen once turned. */
    val displayAspect: Float get() = if (rotation % 180 == 0) previewWidth.toFloat() / previewHeight else previewHeight.toFloat() / previewWidth

    fun attach(v: TextureView, sizeChanged: (Int, Int) -> Unit) {
        view = v; onSize = sizeChanged
        v.surfaceTextureListener = this
        v.scaleX = -1f
        if (v.isAvailable) { texture = v.surfaceTexture; if (wanted) openAsync() }
    }

    fun start() { wanted = true; if (texture != null) openAsync() }
    fun stop() { wanted = false; closeAsync() }

    /** Opens the camera again, for example after the display was turned. */
    fun restart() { ensureThread().post { closeNow(); if (wanted) openNow() } }

    private fun ensureThread(): Handler {
        if (thread == null) { thread = HandlerThread("camera").also { it.start() }; handler = Handler(thread!!.looper) }
        return handler!!
    }

    private fun openAsync() { ensureThread().post { openNow() } }
    private fun closeAsync() { ensureThread().post { closeNow() } }

    @Suppress("DEPRECATION")
    private fun openNow() {
        if (camera != null || !wanted) return
        val tex = texture ?: return
        try {
            val n = Camera.getNumberOfCameras()
            if (n == 0) { error = "No camera found"; return }
            // Camera.open takes a camera id, not a facing: this opens camera 0 whichever way it faces
            val c = try { Camera.open(Camera.CameraInfo.CAMERA_FACING_BACK) } catch (e: Exception) { Camera.open(0) }
            val info = Camera.CameraInfo().also { runCatching { Camera.getCameraInfo(0, it) } }
            frontFacing = info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT
            rotation = (90 - rotationProvider() + 360) % 360
            c.setDisplayOrientation(rotation)
            Log.i(TAG, "camera 0 facing=${if (frontFacing) "front" else "back"} sensor=${info.orientation} display=$rotation snapshot=$uprightRotation")
            val p = c.parameters
            val size = pickSize(p.supportedPreviewSizes)
            p.setPreviewSize(size.width, size.height)
            p.previewFormat = ImageFormat.NV21
            c.parameters = p
            previewWidth = size.width; previewHeight = size.height
            val buf = ByteArray(size.width * size.height * 3 / 2)
            c.addCallbackBuffer(buf)
            c.setPreviewCallbackWithBuffer { data, cam ->
                try { onFrame(data, previewWidth, previewHeight) } catch (t: Throwable) { Log.w(TAG, "frame: $t") }
                cam.addCallbackBuffer(data)
            }
            c.setPreviewTexture(tex)
            c.startPreview()
            camera = c; opened = true; error = null
            view?.post { onSize?.invoke(previewWidth, previewHeight) }
        } catch (t: Throwable) {
            Log.e(TAG, "open failed", t); error = t.message ?: "Camera error"; closeNow()
        }
    }

    @Suppress("DEPRECATION")
    private fun closeNow() {
        runCatching { camera?.setPreviewCallbackWithBuffer(null); camera?.stopPreview(); camera?.release() }
        camera = null; opened = false
    }

    /** 1280x720 when the board offers it. Bigger images cost more time per frame and do not help at door distance. */
    @Suppress("DEPRECATION")
    private fun pickSize(sizes: List<Camera.Size>): Camera.Size =
        sizes.firstOrNull { it.width == 1280 && it.height == 720 }
            ?: sizes.firstOrNull { it.width == 640 && it.height == 480 }
            ?: sizes.filter { it.width * it.height <= 1280 * 960 }.maxByOrNull { it.width * it.height }
            ?: sizes.first()

    override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) { texture = s; if (wanted) openAsync() }
    override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) {}
    override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean { closeAsync(); texture = null; return true }
    override fun onSurfaceTextureUpdated(s: SurfaceTexture) {}
}
