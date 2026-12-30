package com.trama.trama.ui.androidtv.epg

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guía EPG canvas: protege la frontera del paquete `ui/androidtv/epg`. Nada de la guía anterior,
 * ni Egeniq, ni Leanback; y `geometry`/`model` (el núcleo puro) no conocen Android.
 */
class EpgArchitectureTest {

    private val forbiddenEverywhere = listOf(
        "com.egeniq.",
        "androidx.leanback.",
        "com.trama.trama.ui.androidtv.guide.",
        "com.trama.trama.ui.androidtv.epgguide.",
        "com.trama.trama.ui.fragments.TvViewModel",
        "com.trama.trama.data.repository.EpgResolutionCache"
    )
    private val forbiddenInPure = listOf("android.", "androidx.")
    private val pureSubpackages = listOf("geometry", "model", "navigation")

    private fun epgRoot(): File =
        listOf(
            File("src/main/java/com/trama/trama/ui/androidtv/epg"),
            File("mobile/src/main/java/com/trama/trama/ui/androidtv/epg")
        ).firstOrNull { it.isDirectory } ?: error("no se encuentra ui/androidtv/epg desde ${File(".").absolutePath}")

    private fun imports(file: File): List<String> =
        file.readLines().filter { it.startsWith("import ") }.map { it.removePrefix("import ").trim() }

    @Test
    fun `la guía nueva no importa la guía anterior, Egeniq ni Leanback`() {
        val sources = epgRoot().walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue(sources.isNotEmpty())
        val violations = sources.flatMap { f -> imports(f).filter { i -> forbiddenEverywhere.any { i.startsWith(it) } }.map { "${f.name}: $it" } }
        assertTrue("imports prohibidos: $violations", violations.isEmpty())
    }

    /** Fase 1: el renderer es UN View sin hijos: nada de RecyclerView, ViewGroup ni widgets. */
    private val forbiddenInRender = listOf("androidx.recyclerview.", "android.view.ViewGroup", "android.widget.")

    @Test
    fun `el renderer no usa RecyclerView, ViewGroup ni widgets`() {
        val render = File(epgRoot(), "render")
        val sources = render.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue(sources.isNotEmpty())
        val violations = sources.flatMap { f -> imports(f).filter { i -> forbiddenInRender.any { i.startsWith(it) } }.map { "${f.name}: $it" } }
        assertTrue("el renderer usa jerarquía de vistas: $violations", violations.isEmpty())
    }

    @Test
    fun `geometría y modelos son Kotlin puro sin Android`() {
        val root = epgRoot()
        val sources = pureSubpackages.flatMap { File(root, it).walkTopDown().filter { f -> f.isFile && f.extension == "kt" }.toList() } +
            listOf(File(root, "EpgGuideConfig.kt")).filter { it.isFile }
        assertTrue(sources.isNotEmpty())
        val violations = sources.flatMap { f -> imports(f).filter { i -> forbiddenInPure.any { i.startsWith(it) } }.map { "${f.name}: $it" } }
        assertTrue("el núcleo importa Android: $violations", violations.isEmpty())
    }
}
