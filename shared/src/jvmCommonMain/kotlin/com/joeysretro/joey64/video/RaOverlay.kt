package com.joeysretro.joey64.video

import com.joeysretro.joey64.JLog
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * RetroArch overlay packs (approved mockup 2026-11-08, scratchpad build_ovpack_mock.py / ovpack_mock.png, "Approve as
 * drawn"): Sides of the picture › RetroArch overlay. A pack's overlay is a .cfg ("overlays = 1", "overlay0_overlay =
 * bezel.png", "overlay0_full_screen = true", "overlay0_descs = 0") naming a screen-sized image with a see-through hole
 * for the game. Joey64 shows only the image: .cfg files with touch buttons (descs, RetroArch's on-screen gamepads) are
 * listed greyed. The host draws the image over the game (look.glsl sides mode 4), the game in the hole Joey64 finds in
 * the image ([hole]) or where Place the game puts it.
 *
 * Stored: Sides = "retroarch", [VideoKey.SidesRa] = "raov:<folder name>/<path>.cfg", or "match:<folder name>" (Match each
 * game: each game the overlay named after it, No-Intro style), [VideoKey.SidesRaOther] what games without one get
 * (none, blur, frame). This object is the pure part (tested by RaOverlayTest).
 */
object RaOverlay {
    const val PREFIX = "raov:"
    const val MATCH = "match:"

    fun isOverlay(value: String) = value.startsWith(PREFIX)
    fun isMatch(value: String) = value.startsWith(MATCH)

    /** "Retro TV" for "raov:overlays/borders/Retro TV.cfg". */
    fun name(value: String): String = value.removePrefix(PREFIX).substringAfterLast('/').substringBeforeLast('.')

    /** One overlay of a .cfg: its image (a path inside the picked folder) and name. */
    data class Image(val path: String, val name: String)

    /** A parsed .cfg: its images in order, and whether any overlay has touch buttons. */
    data class Cfg(val images: List<Image>, val touch: Boolean)

    /** RetroArch's config lines: key = value, "quoted" or not; # starts a comment. Lines without '=' are skipped. */
    fun keys(text: String): Map<String, String> {
        val out = HashMap<String, String>()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val eq = line.indexOf('=').takeIf { it > 0 } ?: continue
            val k = line.substring(0, eq).trim()
            var v = line.substring(eq + 1).trim()
            v = if (v.startsWith("\"")) v.substring(1).substringBefore('"') else v.substringBefore('#').trim()
            if (k.isNotEmpty()) out[k] = v
        }
        return out
    }

    /** The overlays in [text], a .cfg at [cfgRel] in the picked folder (its images are relative to the .cfg's folder). */
    fun parse(text: String, cfgRel: String): Cfg {
        val k = keys(text)
        val n = k["overlays"]?.toIntOrNull()?.coerceIn(0, 64) ?: 0
        val dir = Slang.folder(cfgRel)
        val images = ArrayList<Image>()
        var touch = false
        for (i in 0 until n) {
            if ((k["overlay${i}_descs"]?.toIntOrNull() ?: 0) > 0) touch = true
            val img = k["overlay${i}_overlay"]?.takeIf { it.isNotEmpty() } ?: continue
            val path = Slang.resolve(dir, img) ?: continue
            images.add(Image(path, k["overlay${i}_name"] ?: ""))
        }
        return Cfg(images, touch)
    }

    /** The image for the screen: one named for portrait on a portrait screen (as RetroArch tells them), else the first other one. */
    fun pick(cfg: Cfg, portrait: Boolean): Image? {
        val (p, l) = cfg.images.partition { "portrait" in it.name.lowercase(Locale.ROOT) }
        return (if (portrait) p.firstOrNull() ?: l.firstOrNull() else l.firstOrNull() ?: p.firstOrNull())
    }

    /** A hole in the image, in ten-thousandths of its width and height: left, top, right, bottom. */
    data class Hole(val l: Int, val t: Int, val r: Int, val b: Int) {
        override fun toString() = "$l,$t,$r,$b"
        companion object {
            fun of(s: String): Hole? = s.split(',').mapNotNull { it.trim().toIntOrNull() }.takeIf { it.size == 4 }?.let { Hole(it[0], it[1], it[2], it[3]) }
        }
    }

    /**
     * The see-through hole the game goes in: the pixels clear (alpha under 64) connected to the image's centre, as a
     * box. Null when the centre isn't clear, or the clear part is under 5% of the image or reaches all four edges
     * (no frame around it). [alpha] is w x h, one value 0..255 per pixel.
     */
    fun hole(alpha: IntArray, w: Int, h: Int): Hole? {
        if (w < 4 || h < 4) return null
        fun clear(x: Int, y: Int) = alpha[y * w + x] < 64
        val cx = w / 2; val cy = h / 2
        if (!clear(cx, cy)) return null
        val seen = BooleanArray(w * h)
        val stack = IntArray(w * h)
        var sp = 0
        stack[sp++] = cy * w + cx; seen[cy * w + cx] = true
        var l = cx; var r = cx; var t = cy; var b = cy; var count = 0
        while (sp > 0) {
            val p = stack[--sp]
            val x = p % w; val y = p / w
            count++
            if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > b) b = y
            for (q in intArrayOf(if (x > 0) p - 1 else -1, if (x < w - 1) p + 1 else -1, if (y > 0) p - w else -1, if (y < h - 1) p + w else -1)) {
                if (q >= 0 && !seen[q] && alpha[q] < 64) { seen[q] = true; stack[sp++] = q }
            }
        }
        if (count * 20L < w.toLong() * h) return null
        if (l == 0 && t == 0 && r == w - 1 && b == h - 1) return null
        return Hole((l * 10000L / w).toInt(), (t * 10000L / h).toInt(), ((r + 1) * 10000L / w).toInt(), ((b + 1) * 10000L / h).toInt())
    }

    /**
     * Where the game goes on a [sw] x [sh] screen for [hole] in an [iw] x [ih] image the host shows covering the
     * screen (shape kept, centred, cut at the edges): the game at [aw]:[ah] as big as fits in the hole, centred in it.
     * As Place the game stores it: left, top, width in tenths of a percent of the screen.
     */
    fun placeIn(hole: Hole, iw: Int, ih: Int, sw: Int, sh: Int, aw: Int = 4, ah: Int = 3): Triple<Int, Int, Int> {
        val s = maxOf(sw.toDouble() / iw, sh.toDouble() / ih)
        val ox = (sw - iw * s) / 2; val oy = (sh - ih * s) / 2
        val hl = ox + hole.l / 10000.0 * iw * s; val ht = oy + hole.t / 10000.0 * ih * s
        val hw = (hole.r - hole.l) / 10000.0 * iw * s; val hh = (hole.b - hole.t) / 10000.0 * ih * s
        var gw = hw; var gh = gw * ah / aw
        if (gh > hh) { gh = hh; gw = gh * aw / ah }
        val gx = hl + (hw - gw) / 2; val gy = ht + (hh - gh) / 2
        return Triple((gx * 1000 / sw).toInt(), (gy * 1000 / sh).toInt(), (gw * 1000 / sw).toInt().coerceAtLeast(1))
    }

    /** The name a game and an overlay are matched by: lower case, no extension. */
    fun key(name: String): String = name.substringAfterLast('/').let { n ->
        if ('.' in n && n.substringAfterLast('.').length in 2..4 && !n.substringAfterLast('.').contains(' ')) n.substringBeforeLast('.') else n
    }.trim().lowercase(Locale.ROOT)

    /** The title without its tags: "super mario 64" for "Super Mario 64 (USA) [!]". */
    fun bare(name: String): String = key(name).substringBefore(" (").substringBefore(" [").trim()

    /**
     * The overlay (a path among [cfgs]) named after a game called any of [names] (its file name, its title): the
     * same name first, then the same name without tags ("(USA)", "[!]"), so a Europe copy gets the USA one's.
     */
    fun match(names: List<String>, cfgs: List<String>): String? {
        val keys = names.map { key(it) }.filter { it.isNotEmpty() }
        cfgs.firstOrNull { key(it) in keys }?.let { return it }
        val bares = keys.map { bare(it) }.filter { it.isNotEmpty() }
        return cfgs.firstOrNull { bare(it) in bares }
    }
}
