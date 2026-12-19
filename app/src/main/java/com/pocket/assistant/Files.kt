package com.pocket.assistant

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/** Turns a photo, PDF or text file into an [Attachment] Gemini can read. */
object Files {
    private const val MAX_PDF = 15 * 1024 * 1024

    fun load(ctx: Context, uri: Uri): Attachment {
        val cr = ctx.contentResolver
        val name = displayName(ctx, uri) ?: uri.lastPathSegment ?: "file"
        val mime = cr.getType(uri) ?: guessMime(name)
        val bytes = cr.openInputStream(uri)?.use { it.readBytes() } ?: throw IOException("Couldn't open $name.")
        return when {
            mime.startsWith("image/") ->
                Attachment("image/jpeg", Base64.encodeToString(shrink(bytes), Base64.NO_WRAP), "🖼 ${short(name)}")
            mime == "application/pdf" -> {
                if (bytes.size > MAX_PDF) throw IOException("$name is over 15 MB. Try a smaller PDF.")
                Attachment("application/pdf", Base64.encodeToString(bytes, Base64.NO_WRAP), "📄 ${short(name)}")
            }
            mime.startsWith("text/") ->
                Attachment("text/plain", Base64.encodeToString(bytes.copyOf(minOf(bytes.size, 200_000)), Base64.NO_WRAP), "📝 ${short(name)}")
            else -> throw IOException("I can read photos, screenshots, PDFs and text files, but not $name.")
        }
    }

    private fun short(n: String) = if (n.length > 24) n.take(21) + "…" else n

    private fun guessMime(name: String) = when (name.substringAfterLast('.', "").lowercase()) {
        "pdf" -> "application/pdf"
        "txt" -> "text/plain"
        "png" -> "image/png"
        else -> "image/jpeg"
    }

    /** Makes photos small enough to send quickly on mobile data (max 1600 px). */
    private fun shrink(bytes: ByteArray): ByteArray {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 3200) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw IOException("Couldn't open that image.")
        val scale = minOf(1f, 1600f / maxOf(bmp.width, bmp.height))
        val out = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
        val buf = ByteArrayOutputStream()
        out.compress(Bitmap.CompressFormat.JPEG, 85, buf)
        return buf.toByteArray()
    }

    private fun displayName(ctx: Context, uri: Uri): String? = try {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    } catch (e: Exception) { null }
}

/** Gives the camera app a private place to save the photo you take, without extra libraries. */
class CaptureProvider : ContentProvider() {
    companion object { const val AUTHORITY = "com.pocket.assistant.capture" }

    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val file = File(context!!.cacheDir, "capture.jpg")
        val m = ParcelFileDescriptor.parseMode(mode)
        val flags = if (mode.contains('w')) m or ParcelFileDescriptor.MODE_CREATE else m
        return ParcelFileDescriptor.open(file, flags)
    }

    override fun getType(uri: Uri): String = "image/jpeg"
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
