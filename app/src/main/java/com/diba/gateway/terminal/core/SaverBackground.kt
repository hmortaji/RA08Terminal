package com.diba.gateway.terminal.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.diba.gateway.terminal.data.PhotoStore
import com.diba.gateway.terminal.data.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * The optional picture behind the screensaver clock. It is downloaded once and kept on the terminal, so the
 * screensaver still shows it while the network is down. A failed download is tried again every few minutes.
 */
class SaverBackground(ctx: Context, private val settings: Settings) {
    sealed class State {
        object None : State()
        object Loading : State()
        data class Ready(val file: File, val version: Long) : State()
        data class Failed(val message: String) : State()
    }

    private val file = File(ctx.filesDir, "saver_background.jpg")
    private val _state = MutableStateFlow<State>(State.None)
    val state: StateFlow<State> = _state
    private var job: Job? = null
    private lateinit var scope: CoroutineScope

    fun start(scope: CoroutineScope) {
        this.scope = scope
        refresh()
    }

    /** Call after the URL setting changes. Empty clears the picture; a new URL is downloaded. */
    @Synchronized fun refresh() {
        if (!::scope.isInitialized) return
        job?.cancel()
        val url = settings.saverBackgroundUrl
        if (url.isEmpty()) {
            file.delete(); settings.saverBackgroundSaved = ""; _state.value = State.None; return
        }
        if (settings.saverBackgroundSaved == url && file.exists()) { _state.value = State.Ready(file, file.lastModified()); return }
        if (!validUrl(url)) { _state.value = State.Failed("Enter a full address starting with https://"); return }
        job = scope.launch(Dispatchers.IO) {
            while (true) {
                // the last good picture stays up while a new one downloads
                if (!file.exists() || settings.saverBackgroundSaved != url) _state.value = State.Loading
                val problem = download(url)
                if (problem == null) {
                    settings.saverBackgroundSaved = url
                    _state.value = State.Ready(file, file.lastModified()); return@launch
                }
                Log.w("SaverBg", "download failed: $problem")
                _state.value = State.Failed(problem)
                delay(RETRY_MS)
            }
        }
    }

    /** Downloads, checks it is a picture, scales it to the panel and stores it. Returns a problem, or null when done. */
    private fun download(url: String): String? {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000; readTimeout = 20_000; instanceFollowRedirects = true
        }
        return try {
            if (c.responseCode !in 200..299) return "The server answered ${c.responseCode}"
            val bytes = c.inputStream.use { input ->
                val out = ByteArrayOutputStream(); val buf = ByteArray(16 * 1024); var total = 0
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    total += n; if (total > MAX_BYTES) return "The image is larger than ${MAX_BYTES / 1024 / 1024} MB"
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return "That address is not a picture"
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_PX) sample *= 2
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: return "The picture could not be read"
            val scaled = PhotoStore.scaleDown(bmp, MAX_PX)
            val tmp = File(file.path + ".tmp")
            FileOutputStream(tmp).use { scaled.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            if (scaled !== bmp) scaled.recycle(); bmp.recycle()
            if (!tmp.renameTo(file)) { file.delete(); if (!tmp.renameTo(file)) return "The picture could not be saved" }
            null
        } catch (e: Exception) {
            e.message ?: e.javaClass.simpleName
        } finally { c.disconnect() }
    }

    companion object {
        private const val MAX_PX = 1280
        private const val MAX_BYTES = 15 * 1024 * 1024
        private const val RETRY_MS = 5 * 60_000L
        fun validUrl(u: String) = Regex("^https?://\\S+$", RegexOption.IGNORE_CASE).matches(u.trim())
    }
}
