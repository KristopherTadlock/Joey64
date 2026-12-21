package com.joeysretro.joey64.launcher.library

import android.content.ContentResolver
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.InputStream

/**
 * Android's 7z openers (design 02 section 8): the shared [NativeSevenZ.decode] loop, fed by a
 * ParcelFileDescriptor the caller keeps open for the decode. Extension functions in this package,
 * so LibraryScanner's call sites are unchanged.
 */
/** Offers each file in the 7z at [uri] to [take] until it returns non-null. */
fun <T : Any> NativeSevenZ.read(resolver: ContentResolver, uri: Uri, take: (String, InputStream) -> T?): NativeSevenZ.Outcome<T> =
    decode({
        val pfd = resolver.openFileDescriptor(uri, "r") ?: throw java.io.IOException("no descriptor")
        NativeSevenZ.Opened(open(pfd.fd)) { pfd.close() }
    }, take)

/** Launch already holds a bounded, seekable copy in the private game cache. */
internal fun <T : Any> NativeSevenZ.read(file: File, take: (String, InputStream) -> T?): NativeSevenZ.Outcome<T> =
    decode({
        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        NativeSevenZ.Opened(open(pfd.fd)) { pfd.close() }
    }, take)
