package com.trama.trama.core.glide

import android.content.Context
import com.bumptech.glide.GlideBuilder
import com.bumptech.glide.annotation.GlideModule
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.load.engine.cache.InternalCacheDiskCacheFactory
import com.bumptech.glide.module.AppGlideModule
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target
import com.trama.trama.core.net.NetTrace

/**
 * Configuración de Glide para Trama (S2 del trabajo de almacenamiento).
 *
 * **Único cambio respecto a los valores por defecto:** la **caché de disco** baja de 250 MB
 * (default de Glide) a **90 MB**. Sigue en `cacheDir/image_manager_disk_cache` (el mismo
 * directorio, para que no cambie nada más que lo referencia). Es la cuota que Glide se
 * autoimpone: su `DiskLruCache` evicta por LRU en **cada escritura**, así que en régimen
 * permanente esta carpeta nunca supera los 90 MB (a diferencia del comportamiento anterior, en
 * el que podía crecer hasta 250 MB).
 *
 * **NO se toca:**
 *  - la caché de MEMORIA ni el bitmap pool → los dimensiona `MemorySizeCalculator` según la RAM
 *    del dispositivo. Eso es lo que mantiene fluida la navegación sin ir a disco para lo que ya
 *    está en pantalla o recién scrolleado.
 *  - el formato de decodificación (`ARGB_8888` por defecto) → cambiarlo a `RGB_565` degradaría
 *    los pósters/backdrops (banding en degradados).
 *  - los call sites: los tamaños de decodificación ya están acotados vía
 *    [com.trama.trama.core.util.ImageLoadLimits] (`.override(...)`, tope 960×540).
 *
 * **Por qué 90 MB:** con la decodificación ya acotada, un póster codificado (JPEG/WebP) ocupa
 * ~30–70 KB en disco; un backdrop a 960×540 ~80–150 KB. 90 MB ≈ 1000–1800 imágenes cacheadas —
 * cubre de sobra una sesión de navegación intensa (Home + varias categorías + fichas recientes)
 * sin re-descargas apreciables. Solo se re-descargan imágenes que llevan mucho tiempo sin verse
 * (evictadas), y una re-descarga de un póster es de ~100–300 ms y vuelve a caché al instante.
 * Es además el presupuesto que Glide aporta al límite global de "datos recuperables" (S3).
 */
@GlideModule
class TramaGlideModule : AppGlideModule() {

    override fun applyOptions(context: Context, builder: GlideBuilder) {
        builder.setDiskCache(
            InternalCacheDiskCacheFactory(context, DISK_CACHE_SIZE_BYTES)
        )
        // DEPURACIÓN (`Trama:Net`): anota las imágenes descargadas de red (no las de caché).
        // Solo observa: devuelve `false` para que Glide siga su flujo normal.
        if (NetTrace.ENABLED) builder.addGlobalRequestListener(netTraceListener)
    }

    private val netTraceListener = object : RequestListener<Any> {
        override fun onLoadFailed(
            e: GlideException?,
            model: Any?,
            target: Target<Any>,
            isFirstResource: Boolean
        ): Boolean {
            val url = model?.toString()
            if (url != null && url.startsWith("http")) {
                NetTrace.note("imagen", url, "FALLÓ: ${e?.message?.lineSequence()?.firstOrNull()}")
            }
            return false
        }

        override fun onResourceReady(
            resource: Any,
            model: Any,
            target: Target<Any>?,
            dataSource: DataSource,
            isFirstResource: Boolean
        ): Boolean {
            val url = model.toString()
            if (dataSource == DataSource.REMOTE && url.startsWith("http")) {
                NetTrace.note("imagen", url, "descargada")
            }
            return false
        }
    }

    /** Todo se configura por anotaciones + KSP; no hay `GlideModule` legado en el manifest. */
    override fun isManifestParsingEnabled(): Boolean = false

    private companion object {
        private const val DISK_CACHE_SIZE_BYTES = 90L * 1024 * 1024 // 90 MB
    }
}
