package com.kimjisub.launchpad

import android.content.ContentProvider
import android.content.ContentValues
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A real document provider that can pause either the name lookup or the file open. */
class FontScaleImportProvider : ContentProvider() {
    @Volatile private var gate = CountDownLatch(0)
    @Volatile private var waiting = false
    @Volatile private var holdName = false
    private val archive get() = File(requireNotNull(context).cacheDir, "font-scale-import.zip")
    override fun onCreate() = true
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle = when (method) {
        "prepare" -> {
            gate.countDown()
            archive.writeBytes(requireNotNull(extras?.getByteArray("archive")))
            holdName = arg == "name"
            waiting = false
            gate = CountDownLatch(1)
            Bundle.EMPTY
        }
        "release" -> { gate.countDown(); Bundle.EMPTY }
        "status" -> Bundle().apply { putBoolean("waiting", waiting) }
        else -> error("Unknown command: $method")
    }
    private fun pause() {
        waiting = true
        check(gate.await(30, TimeUnit.SECONDS)) { "Import fixture was not released" }
    }
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?): MatrixCursor {
        if (holdName) pause()
        val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(columns).apply {
            addRow(columns.map { if (it == OpenableColumns.DISPLAY_NAME) "font-scale-import.zip" else archive.length() })
        }
    }
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (!holdName) pause()
        return ParcelFileDescriptor.open(archive, ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun getType(uri: Uri) = "application/zip"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = error("Read only")
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}
