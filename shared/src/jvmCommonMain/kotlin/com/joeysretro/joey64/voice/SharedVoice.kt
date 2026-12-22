package com.joeysretro.joey64.voice

import com.joeysretro.joey64.launcher.ports.Voice
import java.io.File

/**
 * Item 13 section 2: the Voice port over the shared [SpeechModels], the
 * same actual on Android and Linux (files/system/vru/, so a model
 * downloaded on one platform is used by the other).
 */
class SharedVoice(
    private val filesDir: File,
    private val debug: Boolean,
) : Voice {
    private fun m(m: Voice.Model) =
        SpeechModels.Model(m.lang, m.name, m.file, m.md5, m.bytes, m.label, m.withArticle)
    private fun m(m: SpeechModels.Model) =
        Voice.Model(m.lang, m.name, m.file, m.md5, m.bytes, m.label, m.withArticle)

    override fun supported(gameCode: String?): Boolean = SpeechModels.forCode(gameCode) != null
    override fun ready(gameCode: String?): Boolean =
        SpeechModels.forCode(gameCode)?.let { it.md5 == null || SpeechModels.ready(filesDir, it) } ?: true
    override fun forCode(code: String?): Voice.Model? = SpeechModels.forCode(code)?.let { m(it) }
    override fun models(): List<Voice.Model> = listOf(m(SpeechModels.ENGLISH), m(SpeechModels.JAPANESE))
    override fun ready(m: Voice.Model): Boolean = SpeechModels.ready(filesDir, m(m))
    override fun partBytes(m: Voice.Model): Long = SpeechModels.partBytes(filesDir, m(m))
    override fun downloadedAt(m: Voice.Model): Long = SpeechModels.downloadedAt(filesDir, m(m))
    override fun sizeOnDevice(m: Voice.Model): Long = SpeechModels.sizeOnDevice(filesDir, m(m))
    override fun download(m: Voice.Model, progress: (Long, Long) -> Unit, alive: () -> Boolean) =
        try {
            SpeechModels.download(filesDir, debug, m(m), progress, alive)
        } catch (e: SpeechModels.Failed) {
            throw Voice.Failed(e.why, e.res, e.arg, e.cause)
        }
    override fun downloadFresh(m: Voice.Model, progress: (Long, Long) -> Unit, alive: () -> Boolean) =
        try {
            SpeechModels.downloadFresh(filesDir, debug, m(m), progress, alive)
        } catch (e: SpeechModels.Failed) {
            throw Voice.Failed(e.why, e.res, e.arg, e.cause)
        }
    override fun remove(m: Voice.Model) {
        SpeechModels.remove(filesDir, m(m))
    }
}
