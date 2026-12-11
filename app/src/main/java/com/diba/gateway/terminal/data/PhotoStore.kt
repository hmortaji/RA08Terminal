package com.diba.gateway.terminal.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.FileOutputStream

/**
 * Pictures kept on the device as JPEG files: a small copy of each person's photo for the screens, and the camera
 * snapshot taken for each access event. Snapshots are named after the event id and deleted with their log row.
 */
class PhotoStore(ctx: Context) {
    private val people = File(ctx.filesDir, "people").apply { mkdirs() }
    private val snapshots = File(ctx.filesDir, "snapshots").apply { mkdirs() }

    private fun safe(id: String) = id.replace(Regex("[^A-Za-z0-9._-]"), "_")

    fun personFile(personId: String): File? = File(people, safe(personId) + ".jpg").takeIf { it.exists() }
    fun hasPerson(personId: String) = personFile(personId) != null

    /** Keeps a copy of the person's photo, at most 320 px on the long side. */
    fun savePerson(personId: String, bmp: Bitmap) {
        val scaled = scaleDown(bmp, 320)
        try { write(File(people, safe(personId) + ".jpg"), scaled, 85) } finally { if (scaled !== bmp) scaled.recycle() }
    }

    fun deletePerson(personId: String) { File(people, safe(personId) + ".jpg").delete() }

    fun snapshotFile(name: String): File? = File(snapshots, safe(name) + ".jpg").takeIf { it.exists() }

    fun saveSnapshot(name: String, jpeg: ByteArray): String {
        val n = safe(name)
        File(snapshots, "$n.jpg").writeBytes(jpeg)
        return n
    }

    fun deleteSnapshot(name: String) { File(snapshots, safe(name) + ".jpg").delete() }

    /** Removes snapshot files no log row points at any more. */
    fun sweepSnapshots(keep: Set<String>) {
        snapshots.listFiles()?.forEach { f -> if (f.name.removeSuffix(".jpg") !in keep) f.delete() }
    }

    fun clearPeople() { people.listFiles()?.forEach { it.delete() } }
    fun clearSnapshots() { snapshots.listFiles()?.forEach { it.delete() } }

    /** Bytes used by the stored person photos and by the log snapshots. */
    fun sizes(): Pair<Long, Long> = Pair(people.listFiles()?.sumOf { it.length() } ?: 0L, snapshots.listFiles()?.sumOf { it.length() } ?: 0L)

    /** Decodes a stored picture at about [maxPx] on the long side, for display. */
    fun load(file: File, maxPx: Int): Bitmap? = runCatching {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, o)
        var sample = 1
        while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= maxPx) sample *= 2
        BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()

    private fun write(f: File, bmp: Bitmap, quality: Int) {
        val tmp = File(f.path + ".tmp")
        FileOutputStream(tmp).use { bmp.compress(Bitmap.CompressFormat.JPEG, quality, it) }
        tmp.renameTo(f)
    }

    companion object {
        fun scaleDown(bmp: Bitmap, maxPx: Int): Bitmap {
            val long = maxOf(bmp.width, bmp.height)
            if (long <= maxPx) return bmp
            val k = maxPx.toFloat() / long
            return Bitmap.createScaledBitmap(bmp, (bmp.width * k).toInt().coerceAtLeast(1), (bmp.height * k).toInt().coerceAtLeast(1), true)
        }
    }
}
