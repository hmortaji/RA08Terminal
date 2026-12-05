package com.diba.gateway.terminal.ui

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.diba.gateway.terminal.data.PhotoStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Decoded pictures for the screens, keyed by file and size so a list scroll does not decode the same file again. */
private val cache = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.byteCount
}

/**
 * Shows a stored picture, decoded off the main thread. [fallback] is shown while it loads and when there is no file.
 * [file] is looked up again whenever [key] changes, so a photo that arrives later appears without leaving the screen.
 */
@Composable
fun StoredPicture(store: PhotoStore, file: () -> File?, key: Any, maxPx: Int, modifier: Modifier, fallback: @Composable () -> Unit) {
    val bmp by produceState<Bitmap?>(null, key) {
        value = withContext(Dispatchers.IO) {
            val f = file() ?: return@withContext null
            val k = "${f.path}:${f.lastModified()}:$maxPx"
            cache.get(k) ?: store.load(f, maxPx)?.also { cache.put(k, it) }
        }
    }
    val b = bmp
    if (b == null) Box(modifier, contentAlignment = Alignment.Center) { fallback() }
    else Image(b.asImageBitmap(), contentDescription = null, modifier = modifier, contentScale = ContentScale.Crop)
}
