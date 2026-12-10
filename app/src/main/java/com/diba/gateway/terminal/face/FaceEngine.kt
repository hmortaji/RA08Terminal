package com.diba.gateway.terminal.face

import android.content.Context
import android.graphics.Bitmap
import android.os.Environment
import android.util.Log
import com.diba.gateway.terminal.data.Settings
import mcv.facepass.FacePassHandler
import mcv.facepass.types.FacePassAddFaceResult
import mcv.facepass.types.FacePassConfig
import mcv.facepass.types.FacePassModel
import mcv.facepass.types.FacePassPose
import org.json.JSONObject

sealed class Enrol {
    data class Ok(val token: String) : Enrol()
    data class Rejected(val reason: String, val details: JSONObject) : Enrol()
    data class Failed(val message: String) : Enrol()
}

data class EngineStart(val licensed: Boolean, val started: Boolean, val message: String)

/** Wraps the FacePass SDK: licence check, engine start, enrolling photos and removing faces. */
class FaceEngine(private val ctx: Context, private val settings: Settings) {
    companion object { const val GROUP = "terminal"; private const val TAG = "FaceEngine" }

    @Volatile var handler: FacePassHandler? = null; private set
    @Volatile var licensed = false; private set
    @Volatile var version = ""; private set
    @Volatile var featureVersion = ""; private set
    private val lock = Any()

    /** Blocking. Call from a background thread. */
    fun start(): EngineStart = synchronized(lock) {
        try {
            version = FacePassHandler.getVersion() ?: ""
            FacePassHandler.initSDK(ctx.applicationContext, "")
            licensed = FacePassHandler.isAuthorized() || FacePassHandler.authCheck_algomall()
            if (!licensed) return EngineStart(false, false, "Face engine is not licensed for this app")
            var waited = 0
            while (!FacePassHandler.isAvailable() && waited < 20000) { Thread.sleep(250); waited += 250 }
            if (!FacePassHandler.isAvailable()) return EngineStart(true, false, "Face engine did not become ready")

            val a = ctx.assets
            val c = FacePassConfig()
            c.poseBlurModel = FacePassModel.initModel(a, "attr.pose_blur.arm.190630.bin")
            c.livenessModel = FacePassModel.initModel(a, "liveness.CPU.rgb.G.bin")
            c.searchModel = FacePassModel.initModel(a, "feat2.arm.K.v1.0_1core.bin")
            c.detectModel = FacePassModel.initModel(a, "detector.arm.G.bin")
            c.detectRectModel = FacePassModel.initModel(a, "detector_rect.arm.G.bin")
            c.landmarkModel = FacePassModel.initModel(a, "pf.lmk.arm.E.bin")
            c.rcAttributeModel = FacePassModel.initModel(a, "attr.RC.arm.G.bin")
            c.occlusionFilterModel = FacePassModel.initModel(a, "attr.occlusion.arm.20201209.bin")
            c.rcAttributeAndOcclusionMode = 0
            c.searchThreshold = settings.matchThreshold.toFloat()
            c.livenessThreshold = settings.livenessThreshold.toFloat()
            c.livenessGaThreshold = 85f
            c.livenessEnabled = settings.liveness
            c.rgbIrLivenessEnabled = false
            c.poseThreshold = FacePassPose(35f, 35f, 35f)
            c.blurThreshold = 0.8f
            c.lowBrightnessThreshold = 70f
            c.highBrightnessThreshold = 210f
            c.brightnessSTDThreshold = 80f
            c.faceMinThreshold = settings.minFace
            c.detectMode = 2
            c.retryCount = settings.recognitionAttempts
            c.smileEnabled = false
            c.maxFaceEnabled = true
            c.fileRootPath = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)!!.absolutePath

            val h = FacePassHandler()
            val ret = h.initHandle(c)
            if (ret != 0) return EngineStart(true, false, "Engine start failed ($ret)")
            h.setIRConfig(1.0, 0.0, 1.0, 0.0, 0.3)
            applyAddFaceConfig(h)
            if (h.localGroups?.contains(GROUP) != true) h.createLocalGroup(GROUP)
            h.initLocalGroup(GROUP)
            featureVersion = runCatching { h.featureVersion }.getOrNull() ?: ""
            handler = h
            EngineStart(true, true, "Ready")
        } catch (t: Throwable) {
            Log.e(TAG, "start failed", t)
            EngineStart(licensed, false, t.message ?: "Engine error")
        }
    }

    /** Photo quality limits for enrolment. Called at start and when the toggles change. */
    fun applyAddFaceConfig(h: FacePassHandler? = handler) {
        val handle = h ?: return
        runCatching {
            val a = handle.addFaceConfig
            val pose = if (settings.rejectPose) 35f else 90f
            a.poseThreshold.pitch = pose; a.poseThreshold.roll = pose; a.poseThreshold.yaw = pose
            a.blurThreshold = if (settings.rejectBlur) 0.8f else 1.0f
            a.lowBrightnessThreshold = 70f; a.highBrightnessThreshold = 210f
            a.brightnessSTDThresholdLow = 10f; a.brightnessSTDThreshold = 80f
            a.faceMinThreshold = 40
            a.rcAttributeAndOcclusionMode = 0
            handle.setAddFaceConfig(a)
        }.onFailure { Log.w(TAG, "add-face config: $it") }
    }

    fun enroll(bitmap: Bitmap): Enrol = synchronized(lock) {
        val h = handler ?: return Enrol.Failed("Face engine is not running")
        try {
            val r = h.addFace(bitmap) ?: return Enrol.Failed("No result from face engine")
            if (r.result == 0) {
                if (!h.bindGroup(GROUP, r.faceToken)) return Enrol.Failed("Could not add the face to the group")
                return Enrol.Ok(hex(r.faceToken))
            }
            Enrol.Rejected(reasonOf(r), detailsOf(r))
        } catch (t: Throwable) {
            Log.e(TAG, "enroll", t); Enrol.Failed(t.message ?: "Enrolment error")
        }
    }

    fun remove(tokenHex: String) {
        synchronized(lock) {
            val h = handler ?: return
            runCatching { val t = unhex(tokenHex); h.unBindGroup(GROUP, t); h.deleteFace(t) }.onFailure { Log.w(TAG, "remove: $it") }
        }
    }

    fun clearAll() {
        synchronized(lock) {
            val h = handler ?: return
            runCatching { h.clearAllGroupsAndFaces(); h.createLocalGroup(GROUP); h.initLocalGroup(GROUP) }.onFailure { Log.w(TAG, "clear: $it") }
        }
    }

    fun faceCount(): Int = runCatching { handler?.getLocalGroupFaceNum(GROUP) ?: 0 }.getOrDefault(0)

    private fun reasonOf(r: FacePassAddFaceResult): String {
        if (r.result == 1) return "no_face"
        val pose = r.pose
        val maxPose = if (pose == null) 0f else maxOf(Math.abs(pose.pitch), Math.abs(pose.roll), Math.abs(pose.yaw))
        val width = r.facePassRect?.let { it.right - it.left } ?: 0
        return when {
            settings.rejectBlur && r.blur > 0.8f -> "blur"
            r.brightness < 70f || r.brightness > 210f -> "brightness"
            settings.rejectPose && maxPose > 35f -> "pose"
            width in 1..39 -> "small_face"
            else -> "quality"
        }
    }

    private fun detailsOf(r: FacePassAddFaceResult) = JSONObject().apply {
        put("blur", r.blur.toDouble()); put("brightness", r.brightness.toDouble())
        r.pose?.let { put("pitch", it.pitch.toDouble()); put("roll", it.roll.toDouble()); put("yaw", it.yaw.toDouble()) }
        r.facePassRect?.let { put("faceWidth", it.right - it.left) }
    }

    fun release() { synchronized(lock) { runCatching { handler?.release() }; handler = null } }
}

fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }
fun unhex(s: String): ByteArray = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
