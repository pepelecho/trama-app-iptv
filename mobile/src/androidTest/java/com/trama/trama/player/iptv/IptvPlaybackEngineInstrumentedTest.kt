package com.trama.trama.player.iptv

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.player.core.MediaRequest
import com.trama.trama.player.core.PlaybackState
import com.trama.trama.player.core.PlayerEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * FASE 3 — smoke tests del pipeline Media3, **sin red externa** (todo contra `127.0.0.1`).
 * La prueba real de reproducción de HLS / MPEG-TS limpios es MANUAL con
 * `IptvPlaybackDebugActivity` y URLs del usuario (ver esa clase).
 */
@RunWith(AndroidJUnit4::class)
class IptvPlaybackEngineInstrumentedTest {

    private val instr = InstrumentationRegistry.getInstrumentation()
    private val ctx get() = instr.targetContext

    /** El motor se construye, acepta `setMedia` + `play` y arranca sin crashear. */
    @Test
    fun engineStartsPlaybackPipelineWithoutCrashing() {
        val url = "http://127.0.0.1:1/stream.ts"
        lateinit var engine: IptvPlaybackEngine
        instr.runOnMainSync {
            engine = IptvPlaybackEngine(ctx, configProvider = { AppConfig() })
            engine.setMedia(MediaRequest(url = url, title = "smoke"), url)
            engine.play()
        }
        Thread.sleep(500)
        instr.runOnMainSync {
            assertTrue(
                "estado inesperado: ${engine.getState()}",
                engine.getState() in setOf(
                    PlaybackState.OPENING,
                    PlaybackState.BUFFERING,
                    PlaybackState.ERROR
                )
            )
            engine.release()
        }
    }

    /** Una URL que no responde debe terminar en [PlaybackState.ERROR] vía `PlayerEvent`. */
    @Test
    fun unreachableUrlEndsInErrorState() {
        val url = "http://127.0.0.1:1/nope.ts"
        val latch = CountDownLatch(1)
        val terminal = AtomicReference<PlaybackState>()
        lateinit var engine: IptvPlaybackEngine
        instr.runOnMainSync {
            engine = IptvPlaybackEngine(ctx, configProvider = { AppConfig() })
            engine.addListener { event ->
                if (event is PlayerEvent.StateChanged &&
                    event.state in setOf(PlaybackState.PLAYING, PlaybackState.ERROR)
                ) {
                    terminal.compareAndSet(null, event.state)
                    latch.countDown()
                }
            }
            engine.setMedia(MediaRequest(url = url, title = "err"), url)
            engine.play()
        }
        assertTrue("timeout esperando estado terminal", latch.await(15, TimeUnit.SECONDS))
        instr.runOnMainSync { engine.release() }
        assertEquals(PlaybackState.ERROR, terminal.get())
    }
}
