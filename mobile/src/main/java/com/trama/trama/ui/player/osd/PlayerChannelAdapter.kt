package com.trama.trama.ui.player.osd

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.request.RequestOptions
import com.trama.trama.R
import com.trama.trama.parental.ParentalControlEvaluator
import com.trama.trama.ui.player.LiveProgramProgress
import com.trama.trama.ui.player.PlayerChannelProgramSchedule
import com.trama.trama.ui.player.model.PlayerChannelItem

class PlayerChannelAdapter(
    private val onChannelClick: (PlayerChannelItem, Int) -> Unit
) : RecyclerView.Adapter<PlayerChannelAdapter.ViewHolder>() {

    private val items = mutableListOf<PlayerChannelItem>()
    private var selectedIndex = 0
    /** Claves de canal bloqueadas por control parental que aplican ahora (ver [setParentalBlockedChannelKeys]). */
    private var parentalBlockedKeys: Set<String> = emptySet()

    /**
     * Canales bloqueados por control parental, resueltos una vez fuera
     * ([ParentalControlEvaluator.activeBlockedChannelKeys]): cada fila consulta este conjunto en su
     * bind para pintar el candado. Si cambia (el usuario tocó Parental y volvió), se repintan las
     * filas con payload para no mover foco ni scroll (ver [updateItem]).
     */
    fun setParentalBlockedChannelKeys(keys: Set<String>) {
        if (keys == parentalBlockedKeys) return
        parentalBlockedKeys = keys
        if (items.isNotEmpty()) notifyItemRangeChanged(0, items.size, CONTENT_PAYLOAD)
    }

    @SuppressLint("NotifyDataSetChanged")
    fun submit(channels: List<PlayerChannelItem>, selected: Int) {
        items.clear()
        items.addAll(channels)
        // -1 es válido a propósito (sin fila resaltada): lo usa la guía filtrada por categoría
        // cuando el canal que se está reproduciendo no pertenece a la categoría mostrada.
        selectedIndex = if (selected < 0) -1 else selected.coerceIn(0, (items.size - 1).coerceAtLeast(0))
        notifyDataSetChanged()
    }

    /**
     * `true` si [channels] son exactamente los MISMOS canales y en el MISMO orden que ya hay en la
     * lista (solo pueden diferir sus datos: programa, logo...). Ver [submitSameOrder].
     */
    fun hasSameOrder(channels: List<PlayerChannelItem>): Boolean {
        if (channels.size != items.size) return false
        for (i in channels.indices) {
            val a = channels[i]
            val b = items[i]
            if (a.channelId != b.channelId || a.streamUrl != b.streamUrl) return false
        }
        return true
    }

    /**
     * Sustituye el contenido por [channels] cuando [hasSameOrder]: cada fila sigue siendo el mismo
     * canal, así que basta re-vincular con payload las que están en pantalla (mismos ViewHolders,
     * el foco del mando y el scroll no se mueven) en vez del `notifyDataSetChanged()` de [submit],
     * que reconstruye toda la lista y obliga a recolocar foco y scroll. Caso real: el catálogo
     * guardado en disco ya está pintado y llega el catálogo real, idéntico, con la guía abierta.
     */
    fun submitSameOrder(channels: List<PlayerChannelItem>, selected: Int) {
        items.clear()
        items.addAll(channels)
        selectedIndex = if (selected < 0) -1 else selected.coerceIn(0, (items.size - 1).coerceAtLeast(0))
        // El bind con CONTENT_PAYLOAD ya repinta también el resaltado de "canal actual".
        if (items.isNotEmpty()) notifyItemRangeChanged(0, items.size, CONTENT_PAYLOAD)
    }

    /**
     * Recalcula programa actual/progreso de cada fila a partir de los datos YA cacheados en cada
     * item ([PlayerChannelItem.epgPrograms], la ventana EPG resuelta la última vez que se enriqueció
     * esa fila) -- sin volver a tocar Room ni el pipeline de resolución EPG. Esto es lo que permite
     * que la guía, mientras permanece abierta, detecte sola cuándo un programa termina y el
     * siguiente (ya presente en esa misma lista) pasa a ser el "actual", y recalcule el ancho de la
     * barra de progreso -- usando SIEMPRE la hora real en el momento del tick, no la hora en la que
     * se enriqueció la fila por última vez.
     *
     * RENDIMIENTO (2026-09-17, "la lista de canales va lenta"): antes recorría TODOS los items en
     * cada tick (1 s) -- [PlayerChannelProgramSchedule.applyAtWallClock] ordena la lista de
     * programas y formatea fechas por canal -- y cerraba con un
     * `notifyItemRangeChanged(0, size)`, es decir, re-bind de todas las filas visibles + pasada
     * de layout completa de la lista, cada segundo, en el hilo principal y en plena navegación;
     * y cuanto más se navegaba (más canales con EPG ya cargada), más caro era cada tick. Ahora:
     *  - solo se tocan las filas que están EN PANTALLA, directamente sobre su ViewHolder (sin
     *    notify, así que sin pasada de layout);
     *  - mientras el programa vigente de una fila siga siéndolo, no se recalcula nada: solo se
     *    actualiza la barra de progreso (ver [freshItemAt]);
     *  - las filas fuera de pantalla se ponen al día en su próximo bind ([onBindViewHolder]), que
     *    es el único momento en el que su contenido se ve.
     */
    fun refreshProgress() {
        val list = attachedList ?: return
        if (items.isEmpty()) return
        val now = System.currentTimeMillis()
        for (i in 0 until list.childCount) {
            val holder = list.getChildViewHolder(list.getChildAt(i)) as? ViewHolder ?: continue
            val position = holder.bindingAdapterPosition
            if (position == RecyclerView.NO_POSITION || position !in items.indices) continue
            holder.bindProgress(freshItemAt(position, now))
        }
    }

    /**
     * El item de [position] con su programa vigente calculado para [now]. Mientras [now] siga
     * dentro del programa ya resuelto no hay nada que recalcular (lo único que cambia con el
     * tiempo es el porcentaje, que [ViewHolder.bindProgram] ya deriva de inicio/fin); solo cuando
     * ese programa ha terminado se paga [PlayerChannelProgramSchedule.applyAtWallClock].
     */
    private fun freshItemAt(position: Int, now: Long): PlayerChannelItem {
        val item = items[position]
        if (item.epgPrograms.isEmpty()) return item
        val stillCurrent = item.currentProgramEndEpochMs > item.currentProgramStartEpochMs &&
            now >= item.currentProgramStartEpochMs && now < item.currentProgramEndEpochMs
        if (stillCurrent) return item
        return PlayerChannelProgramSchedule.applyAtWallClock(item, item.epgPrograms, now)
            .also { items[position] = it }
    }

    private var attachedList: RecyclerView? = null

    override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
        super.onAttachedToRecyclerView(recyclerView)
        attachedList = recyclerView
    }

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        if (attachedList === recyclerView) attachedList = null
        super.onDetachedFromRecyclerView(recyclerView)
    }

    /**
     * Cambia cuál fila está marcada como "canal actual" (zapeo) sin tocar el contenido de la
     * lista -- solo repinta la fila que deja de estarlo y la que pasa a estarlo, en vez de
     * reconstruir todo el adapter como hacía antes [submit] en cada zap (con el mismo problema de
     * foco en TV que [updateItem]). Payload [SELECTION_PAYLOAD]: ver la nota de [updateItem] sobre
     * por qué hace falta pasar SIEMPRE un payload no vacío aquí.
     */
    fun setSelected(index: Int) {
        val newIndex = index.coerceIn(0, (items.size - 1).coerceAtLeast(0))
        if (newIndex == selectedIndex) return
        val oldIndex = selectedIndex
        selectedIndex = newIndex
        if (oldIndex in items.indices) notifyItemChanged(oldIndex, SELECTION_PAYLOAD)
        notifyItemChanged(newIndex, SELECTION_PAYLOAD)
    }

    /**
     * Actualiza un único canal (p. ej. al llegar su EPG enriquecido) sin tocar el resto de la
     * lista. A diferencia de [submit] (`notifyDataSetChanged`, pensado para cuando la lista
     * entera cambia), esto reutiliza el mismo ViewHolder en vez de invalidar la identidad de
     * todos los items -- en TV, un [submit] disparado mientras el usuario navega la guía con
     * D-pad podía tirar el foco que tuviera puesto en una fila (el resaltado "desaparecía" solo,
     * sin que el usuario hubiera tocado nada).
     *
     * El payload [CONTENT_PAYLOAD] no es cosmético: `notifyItemChanged()` SIN payload hace que el
     * `ItemAnimator` por defecto de RecyclerView trate la fila como "cambiada" y la sustituya por
     * un ViewHolder nuevo con una animación cruzada (fade-out del viejo, fade-in del nuevo) --
     * `ItemAnimator.canReuseUpdatedViewHolder()` solo devuelve `true` (reutilizar la MISMA vista,
     * sin sustitución) cuando la lista de payloads no está vacía. Si la fila sustituida era la que
     * tenía el foco de D-pad, ese foco se pierde en cuanto la vista vieja se desmonta -- si eso
     * pasa a mitad de un desplazamiento rápido, el D-pad se queda sin ningún sitio del que partir
     * y dejaba de responder hasta cerrar y reabrir la guía.
     */
    fun updateItem(index: Int, channel: PlayerChannelItem) {
        if (index !in items.indices) return
        items[index] = channel
        notifyItemChanged(index, CONTENT_PAYLOAD)
    }

    /**
     * Añade [newItems] al final sin tocar ninguna fila existente -- a diferencia de [submit]
     * (`notifyDataSetChanged`, que invalida TODOS los ViewHolders y con ellos el foco de D-pad que
     * el usuario tuviera puesto), `notifyItemRangeInserted()` solo crea las filas nuevas; las que
     * ya estaban en pantalla, con su foco si lo tenían, no se tocan. Ver PlayerOverlay.appendChannels.
     */
    fun appendItems(newItems: List<PlayerChannelItem>) {
        if (newItems.isEmpty()) return
        val start = items.size
        items.addAll(newItems)
        notifyItemRangeInserted(start, newItems.size)
    }

    /**
     * Igual que [updateItem] pero para un rango contiguo de una sola vez -- un
     * `notifyItemRangeChanged()` en vez de N `notifyItemChanged()` espaciados con `yield()` entre
     * cada uno (ver PlayerActivity.enrichChannelsEpgRange). Ese patrón evitaba el "Skipped N
     * frames" de aplicar 15-16 filas de golpe sin ceder nunca el hilo, pero a cambio esparcía la
     * aparición de las filas a lo largo de hasta 1-2s -- cada canal apareciendo en su propio
     * frame, uno detrás de otro, en vez de todo el lote de una vez. El slider de Inicio
     * ([com.trama.trama.ui.androidtv.adapter.TvChannelRowAdapter.updateRange]) ya resuelve el
     * mismo tamaño de lote así, sin jank -- RecyclerView re-bindea un rango entero en una sola
     * pasada de layout de forma eficiente; los `ImageView` sin cambios ni siquiera vuelven a pedir
     * la imagen a Glide (ya la tiene cacheada). Mismo payload que [updateItem] y por el mismo
     * motivo: sin él, un solo lote podía tocar varias filas con animación de sustitución de golpe.
     */
    fun updateRange(startIndex: Int, updatedItems: List<PlayerChannelItem>) {
        if (updatedItems.isEmpty() || startIndex !in items.indices) return
        val count = minOf(updatedItems.size, items.size - startIndex)
        for (i in 0 until count) {
            items[startIndex + i] = updatedItems[i]
        }
        notifyItemRangeChanged(startIndex, count, CONTENT_PAYLOAD)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_player_channel, parent, false)
        return ViewHolder(view, onChannelClick)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        // freshItemAt: una fila que entra en pantalla se pinta ya con el programa vigente AHORA
        // (el tick de refreshProgress solo mantiene al día las filas visibles).
        holder.bind(freshItemAt(position, System.currentTimeMillis()), position, position == selectedIndex, isLocked(position))
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int, payloads: MutableList<Any>) {
        when {
            payloads.isEmpty() -> super.onBindViewHolder(holder, position, payloads)
            payloads.contains(SELECTION_PAYLOAD) -> holder.bindSelection(position == selectedIndex)
            else -> holder.bind(freshItemAt(position, System.currentTimeMillis()), position, position == selectedIndex, isLocked(position))
        }
    }

    override fun getItemCount(): Int = items.size

    private fun isLocked(position: Int): Boolean =
        ParentalControlEvaluator.isChannelBlocked(parentalBlockedKeys, items[position])

    /**
     * Cancela la petición Glide pendiente al reciclar la vista
     * — la lista de zapeo puede llegar a incluir todos los canales de la playlist
     * (hasta 20.000 en el escenario de referencia); sin esto, un scroll rápido dejaba peticiones
     * de red/decodificación en curso para logos que ya no se ven.
     */
    override fun onViewRecycled(holder: ViewHolder) {
        holder.clearLogo()
        super.onViewRecycled(holder)
    }

    class ViewHolder(
        itemView: View,
        private val onChannelClick: (PlayerChannelItem, Int) -> Unit
    ) : RecyclerView.ViewHolder(itemView) {
        private val logo: ImageView = itemView.findViewById(R.id.channelLogo)
        private val name: TextView = itemView.findViewById(R.id.channelName)
        private val badgeIcon: ImageView = itemView.findViewById(R.id.channelBadge)
        private var boundBadgeRes = 0
        private val program: TextView = itemView.findViewById(R.id.channelProgram)
        private val programProgress: ProgressBar = itemView.findViewById(R.id.channelProgramProgress)
        private var boundLogoUrl: String? = null

        // Un RequestManager por fila, resuelto una sola vez: `Glide.with(view)` recorre la
        // jerarquía de vistas (y los fragments de la Activity) en CADA llamada para decidir a qué
        // ciclo de vida atarse -- aquí se llamaba en cada bind y en cada reciclado, es decir, varias
        // veces por cada paso de scroll. El ciclo de vida resultante es el mismo (la Activity).
        private val glide by lazy(LazyThreadSafetyMode.NONE) { Glide.with(itemView.context) }

        fun bind(channel: PlayerChannelItem, index: Int, selected: Boolean, locked: Boolean) {
            name.text = channel.title
            // Distintivo a la derecha del nombre, una sola ranura como en la guía TV (EpgCanvasView):
            // candado si el canal está bloqueado por control parental (la información más
            // importante, manda sobre el catch-up); si no, el icono de catch-up con el mismo
            // criterio que TvGuideAdapter (`hasCatchup` del canal, sin depender del EPG).
            bindBadge(
                when {
                    locked -> R.drawable.ic_lock_outline
                    channel.hasCatchup -> R.drawable.ic_history
                    else -> 0
                }
            )
            bindProgram(channel)
            itemView.isSelected = selected

            // Evita repetir la petición a Glide cuando el logo no ha cambiado -- con lotes
            // grandes llegando de golpe, la mayoría de las filas se re-bindean por su EPG sin que
            // su logo haya cambiado nunca.
            if (channel.logoUrl != boundLogoUrl) {
                boundLogoUrl = channel.logoUrl
                if (channel.logoUrl.isNotBlank()) {
                    glide
                        .load(channel.logoUrl)
                        .apply(RequestOptions().error(R.drawable.image_not_found))
                        .into(logo)
                } else {
                    // Cancela la carga del canal anterior de esta vista reciclada (ver TvGuideAdapter).
                    glide.clear(logo)
                    logo.setImageResource(R.drawable.image_not_found)
                }
            }

            itemView.setOnClickListener {
                val position = bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) {
                    onChannelClick(channel, position)
                }
            }
        }

        fun bindProgress(channel: PlayerChannelItem) {
            bindProgram(channel)
        }

        /** [drawableRes] 0 = sin distintivo. Solo toca el ImageView cuando cambia el icono. */
        private fun bindBadge(drawableRes: Int) {
            if (drawableRes == boundBadgeRes) return
            boundBadgeRes = drawableRes
            if (drawableRes == 0) {
                badgeIcon.visibility = View.GONE
                return
            }
            badgeIcon.setImageResource(drawableRes)
            badgeIcon.contentDescription = itemView.context.getString(
                if (drawableRes == R.drawable.ic_lock_outline) R.string.parental_lock_title else R.string.tv_catchup_available
            )
            badgeIcon.visibility = View.VISIBLE
        }

        /** Solo el resaltado de "canal actual" -- ver [SELECTION_PAYLOAD]: nunca toca logo/click. */
        fun bindSelection(selected: Boolean) {
            itemView.isSelected = selected
        }

        fun clearLogo() {
            glide.clear(logo)
            // Sin esto, un ViewHolder reciclado y reasignado a un canal con la MISMA logoUrl (dos
            // canales que comparten logo, o la misma posición reutilizada) se saltaría el
            // Glide.load de bind() por creer que ya estaba puesto -- pero clear() acaba de vaciar
            // el ImageView.
            boundLogoUrl = null
        }

        private fun bindProgram(channel: PlayerChannelItem) {
            val startMs = channel.currentProgramStartEpochMs
            val endMs = channel.currentProgramEndEpochMs
            val hasLiveProgram = channel.programTitle.isNotBlank() &&
                startMs > 0L &&
                endMs > startMs

            if (hasLiveProgram) {
                setProgramText(channel.programTitle)
                programProgress.visibility = View.VISIBLE
                programProgress.progress = LiveProgramProgress.percent(startMs, endMs)
            } else {
                setProgramText(
                    channel.programTitle.ifBlank {
                        itemView.context.getString(R.string.player_no_program_info)
                    }
                )
                // INVISIBLE y no GONE: la barra reserva su hueco y TODAS las filas miden lo mismo,
                // tengan ya programa o no. Con GONE, cada fila crecía 9dp al llegarle la EPG (por
                // lotes, mientras se navega): la lista se recolocaba entera y el contenido "bailaba"
                // bajo el foco en pleno desplazamiento.
                programProgress.visibility = View.INVISIBLE
                programProgress.progress = 0
            }
        }

        /** `TextView.setText` con el MISMO texto sigue re-creando su layout de texto y puede pedir
         *  un relayout -- en el tick de progreso (cada segundo, por fila visible) casi nunca cambia. */
        private fun setProgramText(text: String) {
            if (!android.text.TextUtils.equals(program.text, text)) program.text = text
        }
    }

    private companion object {
        private const val SELECTION_PAYLOAD = "selection"
        private const val CONTENT_PAYLOAD = "content"
    }
}
