package com.joeysretro.joey64.linux.menus

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.scene.ComposeScene
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull

/**
 * What a scene shows, read as a screen reader would: the page and the popups over it. A scene has no public way to its
 * semantics (compose.uiTest makes a scene of its own, and these tests are about the shell's), so the owners come from
 * its fields.
 */
@OptIn(InternalComposeUiApi::class)
internal class SceneReader(private val scene: ComposeScene) {
    private fun field(of: Any, name: String): Any? =
        generateSequence<Class<*>>(of.javaClass) { it.superclass }.flatMap { it.declaredFields.asSequence() }
            .first { it.name == name }.also { it.isAccessible = true }.get(of)
    private fun semantics(owner: Any): SemanticsOwner = owner.javaClass.getMethod("getSemanticsOwner").invoke(owner) as SemanticsOwner

    private val layers: List<Any> get() = (field(scene, "layers") as List<*>).filterNotNull()

    /** Popups over the page. */
    val popups: Int get() = layers.size

    /** The page first, the top popup last. */
    private fun owners(): List<SemanticsOwner> =
        (listOf(field(scene, "mainOwner")!!) + layers.map { field(it, "owner")!! }).map(::semantics)

    private fun nodes(owner: SemanticsOwner): List<SemanticsNode> {
        val out = ArrayList<SemanticsNode>()
        fun add(n: SemanticsNode) { out += n; n.children.forEach(::add) }
        add(owner.rootSemanticsNode)
        return out
    }

    /** What has focus in the top popup, else on the page. */
    val focused: SemanticsNode?
        get() = nodes(owners().last()).lastOrNull { it.config.getOrNull(SemanticsProperties.Focused) == true }

    /** Everything written on the page and its popups, and what its pictures are called. */
    val texts: List<String> get() = owners().flatMap(::nodes).flatMap { it.texts() + it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }

    private fun tabs() = nodes(owners().last()).filter { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab }
    val tabNames: List<String> get() = tabs().map { it.name() }
    /** The tab whose page is up. */
    val openTab: String? get() = tabs().firstOrNull { it.config.getOrNull(SemanticsProperties.Selected) == true }?.name()
    fun middleOfTab(name: String): Offset? = tabs().firstOrNull { it.name() == name }?.boundsInRoot?.center
}

internal fun SemanticsNode.texts(): List<String> = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

/** A row's label, a tab's or a button's word. */
internal fun SemanticsNode.name(): String = texts().firstOrNull()
    ?: config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull() ?: "(no text)"
