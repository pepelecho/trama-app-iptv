package com.trama.trama.data.local

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.trama.trama.ui.player.model.ActiveChannelState
import com.trama.trama.ui.player.model.PlayerChannelItem
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * E-01 (errores-pendientes): al volver tras la suspensión con "Reproducir el último canal", la guía
 * debe abrir en el último canal Y en el grupo donde se veía. El canal ya se persiste
 * ([LastPlayedChannelStore]); el grupo vivía solo en memoria ([ActiveChannelState.guideCategoryId]) y
 * se perdía al morir el proceso. "Reinicio de proceso" = vaciar [ActiveChannelState] y crear un
 * almacén nuevo sobre las mismas preferencias.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class LastPlayedChannelStoreGuideCategoryTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private val channel = PlayerChannelItem(
        channelId = "1:100",
        title = "Canal 100",
        streamUrl = "http://host/live/u/p/100.ts"
    )

    @Before
    fun clean() {
        context.getSharedPreferences("last_played_channel", Context.MODE_PRIVATE).edit().clear().commit()
        resetProcessMemory()
    }

    @After
    fun tearDown() = resetProcessMemory()

    private fun resetProcessMemory() {
        ActiveChannelState.set(null)
        ActiveChannelState.setGuideCategory(null)
    }

    @Test
    fun guideCategory_survivesProcessRestart() {
        val store = LastPlayedChannelStore(context)
        store.save(channel)
        store.saveGuideCategory("cat-deportes")

        resetProcessMemory() // el sistema mató el proceso durante la suspensión
        LastPlayedChannelStore(context) // arranque nuevo: siembra el estado activo

        assertEquals("1:100", ActiveChannelState.channel.value?.channelId)
        assertEquals("cat-deportes", ActiveChannelState.guideCategoryId)
    }

    @Test
    fun guideCategory_isNullWhenNoneWasEverSet() {
        LastPlayedChannelStore(context).save(channel)

        resetProcessMemory()
        LastPlayedChannelStore(context)

        assertNull(ActiveChannelState.guideCategoryId)
    }

    @Test
    fun guideCategory_followsTheLatestChannel_notAStaleOne() {
        val store = LastPlayedChannelStore(context)
        store.save(channel)
        store.saveGuideCategory("cat-deportes")
        // Otro canal reproducido sin grupo concreto ("Todos"): el grupo anterior ya no vale.
        store.save(channel.copy(channelId = "1:200", title = "Canal 200", streamUrl = "http://host/live/u/p/200.ts"))
        store.saveGuideCategory(null)

        resetProcessMemory()
        LastPlayedChannelStore(context)

        assertEquals("1:200", ActiveChannelState.channel.value?.channelId)
        assertNull(ActiveChannelState.guideCategoryId)
    }
}
