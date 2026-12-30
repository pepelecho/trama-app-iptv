package com.trama.trama.baselineprofile

import android.content.Intent
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Genera el Baseline Profile de Trama TV: arranque de la app + apertura del primer canal.
 *
 * Investigación de arranque en frío (ver memoria del proyecto): en un proceso nuevo (reinstalar,
 * o reiniciar el dispositivo) ART ejecuta todo interpretado hasta que el JIT compila en caliente
 * los métodos más usados -- eso, no la red, es lo que domina el retraso de la primera reproducción
 * (`dumpsys package` mostraba `[status=run-from-apk]`: cero compilación AOT). Este perfil cubre
 * exactamente esa ruta caliente medida en dispositivo real: inflado de `PlayerActivity`
 * (`setContentView`), `PlayerManager.create`, `IptvPlaybackEngine` y la selección de decoder.
 *
 * `./gradlew :mobile:generateReleaseBaselineProfile` genera el perfil sin canal real (solo la
 * CUJ de arranque). Para incluir también la ruta de reproducción hace falta un canal de prueba
 * real, pasado por argumentos de instrumentación -- **nunca hardcodeado aquí** (credenciales de
 * panel IPTV en la URL, ver memoria):
 *
 * ```
 * ./gradlew :mobile:generateReleaseBaselineProfile \
 *     -Pandroid.testInstrumentationRunnerArguments.tramaChannelUrl=https://... \
 *     -Pandroid.testInstrumentationRunnerArguments.tramaChannelTitle="Antena 3" \
 *     -Pandroid.testInstrumentationRunnerArguments.tramaChannelId=1:3
 * ```
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val baselineProfileRule = BaselineProfileRule()

    @Test
    fun startup() = baselineProfileRule.collect(
        packageName = PACKAGE_NAME,
        includeInStartupProfile = true,
    ) {
        // TvMainActivity solo declara LEANBACK_LAUNCHER (no LAUNCHER estándar) -- el intent
        // implícito por defecto de startActivityAndWait() no lo resolvería. Component EXPLÍCITO
        // (no solo acción+categoría): justo tras `pm install`, la app queda en estado "stopped"
        // hasta su primer arranque real, y PackageManager excluye los paquetes "stopped" de la
        // resolución de intents IMPLÍCITOS (`am start` sin `-n` fallaba con "unable to resolve
        // Intent" en la primera iteración) -- un intent explícito no pasa por esa resolución.
        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
            setClassName(PACKAGE_NAME, "$PACKAGE_NAME.ui.androidtv.activity.TvMainActivity")
        }
        startActivityAndWait(intent)
    }

    @Test
    fun playFirstChannel() {
        val args = InstrumentationRegistry.getArguments()
        val channelUrl = args.getString("tramaChannelUrl")
        // Se salta sin fallar si no se pasó un canal real: el perfil de arranque (startup())
        // sigue siendo válido por sí solo, y así el módulo no depende de credenciales de un
        // panel IPTV para poder compilar/ejecutarse en cualquier máquina.
        assumeFalse("Sin tramaChannelUrl -- solo se genera el perfil de arranque", channelUrl.isNullOrBlank())
        val channelTitle = args.getString("tramaChannelTitle") ?: "Baseline profile"
        val channelId = args.getString("tramaChannelId")

        baselineProfileRule.collect(packageName = PACKAGE_NAME) {
            // Construido a mano en vez de con PlayerIntent.create(...): este módulo no compila
            // contra :mobile (ver KDoc de dependencies en build.gradle.kts) -- claves y valor de
            // ZapChannelScope duplicados literalmente de PlayerIntent.kt, mantener sincronizados
            // si esas claves cambian.
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setClassName(PACKAGE_NAME, "$PACKAGE_NAME.ui.player.PlayerActivity")
                putExtra("VIDEO_URL", channelUrl)
                putExtra("TITLE", channelTitle)
                putExtra("IS_LIVE", true)
                putExtra("ZAP_SCOPE", "ALL_CHANNELS")
                channelId?.let { putExtra("CHANNEL_ID", it) }
            }
            startActivityAndWait(intent)
            // Deja tiempo a que el motor conecte, configure el decoder y llegue a READY -- en el
            // arranque en frío medido esto tardaba hasta ~11s desde que arranca el motor.
            device.waitForIdle(15_000)
        }
    }

    private companion object {
        const val PACKAGE_NAME = "com.trama.trama"
    }
}
