package com.joeysretro.joey64.platform

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import java.io.InputStream

/** The Android actuals of the seams in :shared (docs/linux-port-design.md section 4.4). */

class AndroidBundledAssets(context: Context) : BundledAssets {
    private val assets = context.applicationContext.assets
    override fun open(name: String): InputStream = assets.open(name)
}

class AndroidClipboard(context: Context) : Clipboard {
    private val app = context.applicationContext
    override fun setText(text: String, label: String?) {
        val manager = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        manager.setPrimaryClip(ClipData.newPlainText(label, text))
    }
}

/** Needs an Activity context: no NEW_TASK flag, matching the call sites this replaced. */
class AndroidUrlOpener(private val context: Context) : UrlOpener {
    override fun open(url: String) {
        try {
            context.startActivity(
                android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)))
        } catch (e: Exception) { /* no browser */ }
    }
}

/** Needs an Activity context, as AndroidUrlOpener does. */
class AndroidShareService(private val context: Context) : ShareService {
    /** Item 7 section 8: a picked folder's document as it is; own storage through the FileProvider. */
    override fun shareDocument(ref: String, mime: String, subject: String?) {
        if (ref.startsWith("content://")) {
            runCatching {
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType(mime)
                    .putExtra(android.content.Intent.EXTRA_STREAM, android.net.Uri.parse(ref))
                    .apply { if (subject != null) putExtra(android.content.Intent.EXTRA_SUBJECT, subject) }
                    .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                context.startActivity(android.content.Intent.createChooser(send, null)
                    .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION))
            }
        } else shareFile(java.io.File(ref), mime, subject)
    }
    override fun shareFile(file: java.io.File, mime: String, subject: String?) {
        // getUriForFile throws for a file outside the provider paths; the
        // hand-rolled share this replaces caught that too.
        runCatching {
            val uri = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".launch", file)
            val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType(mime)
                .putExtra(android.content.Intent.EXTRA_STREAM, uri)
                .apply { if (subject != null) putExtra(android.content.Intent.EXTRA_SUBJECT, subject) }
                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(android.content.Intent.createChooser(send, null)
                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }
    }
}
