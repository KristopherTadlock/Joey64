package com.joeysretro.joey64.platform

import java.io.File
import java.io.InputStream

/**
 * The platform seams shared code calls through (docs/linux-port-design.md
 * section 4.4): each interface names what shared code needs, and the Android
 * actual in :app wraps today's code unchanged. BundledAssets already has
 * shared-code callers; Clipboard/ShareService/UrlOpener are wired at their
 * :app call sites and gain shared callers as screens move. The design's
 * other seams (picked folder, pad identity, app dirs, build info,
 * credential store) arrive with the Linux shell in PR 2, where a second
 * implementation can show whether the shape fits.
 */

/** Seam 13: data tables bundled with the app, read synchronously as today. */
interface BundledAssets {
    fun open(name: String): InputStream
    fun readText(name: String): String = open(name).bufferedReader().use { it.readText() }
}

/** Seam 11 (the part that is a seam): putting text on the clipboard. */
interface Clipboard {
    fun setText(text: String, label: String? = null)
}

/**
 * Seam 8: sharing a file through the platform's share sheet. [subject]
 * is the share's subject line (Android EXTRA_SUBJECT), not a chooser
 * title: Android's chooser takes no title here.
 */
interface ShareService {
    fun shareFile(file: File, mime: String, subject: String?)
    /**
     * Item 7 section 8: share a document by stored reference (a screenshot
     * in a picked data folder). Android sends the same ACTION_SEND chooser;
     * Linux saves a copy through the browser. The default treats [ref] as a path.
     */
    fun shareDocument(ref: String, mime: String, subject: String?) = shareFile(File(ref), mime, subject)
}

/** Seam 8: opening a web page in the platform's browser. */
interface UrlOpener {
    fun open(url: String)
}

