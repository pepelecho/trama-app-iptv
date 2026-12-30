package com.trama.trama.data.local.cache

import android.content.Context
import com.trama.trama.core.util.TramaLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Presupuesto de almacenamiento para **datos RECUPERABLES** (S3).
 *
 * `CacheManager` NO gestiona `/data/data` completo: solo un conjunto cerrado (allowlist) de
 * categorías cuyo contenido se puede regenerar sin pérdida para el usuario. Todo lo demás
 * (BD de catálogo/EPG, `user_settings.db`, DataStore, `SharedPreferences`, favoritos, listas,
 * historial, metadatos de grabaciones, grabaciones conservadas en SAF/SMB) queda **fuera por
 * construcción**: no está en ninguna categoría y `classify()` lo ignora.
 *
 * Categorías y prioridad de conservación (menor prioridad ⇒ se borra antes):
 *  1. `REC_PLAYBACK`  — `cacheDir/recordings/recording_<id>_*` (copias de reproducción de
 *     grabaciones, re-materializables desde SAF/SMB).
 *  2. `MPV_SHADERS`   — ficheros bajo `cacheDir/mpv-shaders/`.
 *  3. `HOME_JSON`     — `cacheDir/home_carousel_daily*.json`, `cacheDir/home_tmdb_*.json`.
 *  4. `GLIDE`         — `cacheDir/image_manager_disk_cache/` — **se contabiliza pero NUNCA se
 *     borra desde aquí**: Glide tiene su propio `DiskLruCache` (90 MB, S2) y borrarle ficheros
 *     por debajo corrompe su `journal`.
 *  5. `EPG_PAYLOAD`   — `filesDir/epg_cache/<id>.payload` (+ su `<id>.meta.json` como sidecar).
 *     Protegido mientras está dentro de su ventana de retención, salvo presión extrema.
 *
 * Política:
 * - [measureRecoverable] recorre el disco de verdad (los contadores incrementales no valían:
 *   Glide y otros escriben sin avisar). Es la **fuente de verdad** del presupuesto.
 * - Si el total supera [MAX_RECOVERABLE_BYTES] (350 MB) se evacúa por `(prioridad, LRU)` hasta
 *   bajar a ~[TARGET_RECOVERABLE_BYTES] (300 MB) — histéresis para no rebotar.
 * - Ficheros con pin activo → nunca se borran (escritura en curso, reproducción actual).
 * - Ficheros con `lastModified` de hace < [RECENT_GRACE_MILLIS] → intocables (recién creados).
 * - [setEvictionGate]: si hay grabación o reproducción activa, la evicción destructiva se
 *   pospone (no se rompe nada en uso; el worker periódico reintenta).
 * - La limpieza de temporales/huérfanos NO es cosa de S3: la sigue haciendo
 *   [com.trama.trama.recording.RecordingCacheCleanup] (S1).
 */
class CacheManager internal constructor(
    private val scope: CoroutineScope,
    private val categories: List<Category>,
    private val scanRoots: List<File>,
    private val maxSizeBytes: Long = MAX_RECOVERABLE_BYTES,
    private val targetSizeBytes: Long = TARGET_RECOVERABLE_BYTES
) {

    /**
     * @param priority menor ⇒ se borra antes.
     * @param deletable `false` para categorías que solo se contabilizan (GLIDE).
     * @param matcher pertenencia de un fichero a esta categoría (allowlist).
     * @param isEvictionCandidate qué ficheros de la categoría son candidatos a borrado directo
     *        (p. ej. en EPG solo el `.payload`; su `.meta.json` se borra como sidecar).
     * @param isProtected protección de fase 1 (retención EPG). La fase 2 (presión extrema) la
     *        ignora.
     */
    class Category(
        val id: String,
        val priority: Int,
        val deletable: Boolean,
        private val matcher: (File) -> Boolean,
        val isEvictionCandidate: (File) -> Boolean = { true },
        val isProtected: (File) -> Boolean = { false }
    ) {
        fun matches(file: File): Boolean = matcher(file)
    }

    data class MaintenanceResult(
        val totalBytesBefore: Long,
        val totalBytesAfter: Long,
        val freedBytes: Long,
        val overLimit: Boolean,
        val blockedBySensitiveOp: Boolean = false
    )

    private val pinCounts = ConcurrentHashMap<String, AtomicInteger>()
    private val maintenanceMutex = Mutex()
    private val checkScheduled = AtomicBoolean(false)

    @Volatile
    private var evictionGate: (suspend () -> Boolean)? = null

    // ---------------------------------------------------------------- pins ----

    fun pin(file: File): CachePin = pin(file.absolutePath)

    fun pin(path: String): CachePin {
        pinCounts.computeIfAbsent(path) { AtomicInteger(0) }.incrementAndGet()
        return CachePin(this, path)
    }

    internal fun release(path: String) {
        pinCounts[path]?.let { count ->
            if (count.decrementAndGet() <= 0) {
                pinCounts.remove(path)
            }
        }
    }

    internal fun isPinned(path: String): Boolean = (pinCounts[path]?.get() ?: 0) > 0

    // --------------------------------------------------------------- gate ----

    /**
     * Instala el gate de seguridad. `true` ⇒ hay una operación sensible en curso (grabación o
     * reproducción activa) y NO debe ejecutarse evicción destructiva.
     */
    fun setEvictionGate(gate: suspend () -> Boolean) {
        evictionGate = gate
    }

    // ------------------------------------------------------------ triggers ----

    /** Un componente ha escrito un fichero recuperable: comprobar presión (con debounce). */
    fun onFileWritten(file: File) = schedulePressureCheck()

    /**
     * Un componente ha borrado explícitamente un fichero. No hace falta actualizar nada:
     * [measureRecoverable] vuelve a escanear el disco en la siguiente pasada.
     */
    fun onFileDeleted(file: File) { /* no-op: el escaneo real es la fuente de verdad */ }

    /** Pasada de arranque (se invoca desde `AppContainer.runStartupCacheMaintenance`, tras S1). */
    fun scheduleStartupMaintenance() = schedulePressureCheck()

    /** Comprobación puntual (p. ej. tras liberar un pin de reproducción). */
    fun checkPressure() = schedulePressureCheck()

    private fun schedulePressureCheck() {
        if (!checkScheduled.compareAndSet(false, true)) return
        scope.launch {
            try {
                runMaintenanceNow()
            } catch (t: Throwable) {
                TramaLog.w(TAG, "Fallo en mantenimiento de caché recuperable", t)
            } finally {
                checkScheduled.set(false)
            }
        }
    }

    // --------------------------------------------------------- measurement ----

    /** Tamaño real por categoría, recorriendo el disco. */
    fun measureRecoverable(): Map<String, Long> {
        val totals = LinkedHashMap<String, Long>()
        categories.forEach { totals[it.id] = 0L }
        forEachManagedFile { file ->
            val category = classify(file) ?: return@forEachManagedFile
            totals[category.id] = (totals[category.id] ?: 0L) + file.length()
        }
        return totals
    }

    fun recoverableBytes(): Long = measureRecoverable().values.sum()

    internal fun classify(file: File): Category? = categories.firstOrNull { it.matches(file) }

    private fun forEachManagedFile(consumer: (File) -> Unit) {
        val seen = HashSet<String>()
        scanRoots.forEach { root ->
            if (root.exists() && seen.add(root.absolutePath)) walk(root, consumer)
        }
    }

    private fun walk(dir: File, consumer: (File) -> Unit) {
        val children = dir.listFiles() ?: return
        for (child in children) {
            when {
                child.isDirectory -> walk(child, consumer)
                child.isFile -> consumer(child)
            }
        }
    }

    // ----------------------------------------------------------- eviction ----

    suspend fun runMaintenanceNow(): MaintenanceResult = maintenanceMutex.withLock {
        val usageBefore = measureRecoverable()
        val totalBefore = usageBefore.values.sum()
        if (totalBefore <= maxSizeBytes) {
            return MaintenanceResult(totalBefore, totalBefore, 0L, overLimit = false)
        }

        if (evictionGate?.invoke() == true) {
            TramaLog.d(TAG, "Evicción pospuesta: operación sensible activa (total=$totalBefore)")
            return MaintenanceResult(
                totalBefore, totalBefore, 0L, overLimit = true, blockedBySensitiveOp = true
            )
        }

        val now = System.currentTimeMillis()
        var current = totalBefore
        var freed = 0L

        // Fase 1: respeta la protección de retención (EPG dentro de ventana).
        freed += evictPass(now, phaseIgnoresProtection = false) { deleted ->
            current -= deleted
            current <= targetSizeBytes
        }

        // Fase 2 (presión extrema): solo si aún se supera el límite duro. Ignora la retención EPG
        // pero sigue respetando pins y la protección de ficheros recientes.
        if (current > maxSizeBytes) {
            freed += evictPass(now, phaseIgnoresProtection = true) { deleted ->
                current -= deleted
                current <= targetSizeBytes
            }
        }

        TramaLog.d(
            TAG,
            "S3 mantenimiento: ${totalBefore / 1024}KB -> ${current / 1024}KB, liberado ${freed / 1024}KB"
        )
        MaintenanceResult(totalBefore, current, freed, overLimit = current > maxSizeBytes)
    }

    /**
     * @param stopWhenTargetReached recibe los bytes recién borrados y devuelve `true` cuando ya
     *        se ha bajado al objetivo (corta el bucle).
     * @return bytes liberados en esta pasada.
     */
    private fun evictPass(
        now: Long,
        phaseIgnoresProtection: Boolean,
        stopWhenTargetReached: (deletedBytes: Long) -> Boolean
    ): Long {
        val candidates = ArrayList<Pair<Category, File>>()
        forEachManagedFile { file ->
            val category = classify(file) ?: return@forEachManagedFile
            if (!category.deletable) return@forEachManagedFile
            if (!category.isEvictionCandidate(file)) return@forEachManagedFile
            if (isPinned(file.absolutePath)) return@forEachManagedFile
            if (now - file.lastModified() < RECENT_GRACE_MILLIS) return@forEachManagedFile
            if (!phaseIgnoresProtection && category.isProtected(file)) return@forEachManagedFile
            candidates += category to file
        }
        candidates.sortWith(
            compareBy({ it.first.priority }, { it.second.lastModified() })
        )

        var freed = 0L
        for ((_, file) in candidates) {
            if (isPinned(file.absolutePath)) continue
            val size = file.length()
            if (runCatching { file.delete() }.getOrDefault(false)) {
                deleteSidecarMeta(file)
                freed += size
                TramaLog.d(TAG, "S3 evictado: ${file.name} ($size bytes)")
                if (stopWhenTargetReached(size)) break
            }
        }
        return freed
    }

    /** Al borrar un `<id>.payload` de EPG, borra también su `<id>.meta.json`. */
    private fun deleteSidecarMeta(payload: File) {
        if (!payload.name.endsWith(".payload")) return
        val meta = File(payload.parentFile, payload.nameWithoutExtension + ".meta.json")
        runCatching { if (meta.isFile) meta.delete() }
    }

    companion object {
        /** Límite duro del conjunto recuperable. */
        const val MAX_RECOVERABLE_BYTES = 350L * 1024 * 1024

        /** Objetivo tras evictar (histéresis: no se hace limpieza continua alrededor de 350 MB). */
        const val TARGET_RECOVERABLE_BYTES = 300L * 1024 * 1024

        /** Ventana de gracia: un fichero recién tocado no se evicta (se va a usar ya). */
        const val RECENT_GRACE_MILLIS = 15L * 60 * 1000

        /**
         * Retención por defecto de un payload EPG (= `EpgSourceEntity.DEFAULT_CACHE_RETENTION_HOURS`,
         * 7 días). Dentro de esta ventana el `.payload` está protegido en fase 1. Si el usuario
         * configuró una retención mayor, la fase 2 (presión extrema) podría evictarlo igualmente
         * — es recuperable (se vuelve a descargar).
         */
        const val EPG_RETENTION_MILLIS = 7L * 24 * 3_600_000L

        private const val TAG = "CacheManager"

        fun create(context: Context, scope: CoroutineScope): CacheManager {
            val cacheDir = context.cacheDir
            val epgDir = File(context.filesDir, "epg_cache")
            val recordingsDir = File(cacheDir, "recordings")
            val shadersDir = File(cacheDir, "mpv-shaders")
            val glideDir = File(cacheDir, "image_manager_disk_cache")
            val cachePath = cacheDir.absolutePath

            val categories = listOf(
                Category(
                    id = "REC_PLAYBACK",
                    priority = 1,
                    deletable = true,
                    matcher = { it.isUnder(recordingsDir) }
                ),
                Category(
                    id = "MPV_SHADERS",
                    priority = 2,
                    deletable = true,
                    matcher = { it.isUnder(shadersDir) }
                ),
                Category(
                    id = "HOME_JSON",
                    priority = 3,
                    deletable = true,
                    matcher = {
                        it.parentFile?.absolutePath == cachePath &&
                            (it.name.startsWith("home_carousel_daily") ||
                                it.name.startsWith("home_tmdb_"))
                    }
                ),
                Category(
                    id = "GLIDE",
                    priority = 4,
                    deletable = false, // se contabiliza, nunca se borra desde aquí
                    matcher = { it.isUnder(glideDir) }
                ),
                Category(
                    id = "EPG_PAYLOAD",
                    priority = 5,
                    deletable = true,
                    matcher = {
                        it.isUnder(epgDir) &&
                            (it.name.endsWith(".payload") || it.name.endsWith(".meta.json"))
                    },
                    isEvictionCandidate = { it.name.endsWith(".payload") },
                    isProtected = {
                        System.currentTimeMillis() - it.lastModified() < EPG_RETENTION_MILLIS
                    }
                )
            )

            return CacheManager(
                scope = scope,
                categories = categories,
                scanRoots = listOf(cacheDir, epgDir)
            )
        }

        private fun File.isUnder(dir: File): Boolean =
            absolutePath.startsWith(dir.absolutePath + File.separator)
    }
}

/**
 * Mantiene un archivo fuera de la cola de evicción mientras esté en uso.
 * Cerrar el pin (try-with-resources o [AutoCloseable close]) libera la referencia.
 */
class CachePin internal constructor(
    private val manager: CacheManager,
    private val path: String
) : AutoCloseable {

    private val released = AtomicBoolean(false)

    override fun close() {
        if (released.compareAndSet(false, true)) {
            manager.release(path)
        }
    }
}
