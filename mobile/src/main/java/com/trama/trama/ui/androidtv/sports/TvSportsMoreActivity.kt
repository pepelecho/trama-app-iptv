package com.trama.trama.ui.androidtv.sports

import com.trama.trama.data.sports.SportsNames
import android.content.Context
import android.graphics.Rect
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.annotation.DimenRes
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import com.trama.trama.R
import com.trama.trama.TramaApplication
import com.trama.trama.data.model.sports.SportsListFilter
import com.trama.trama.ui.common.TramaAppCompatActivity
import com.trama.trama.ui.content.model.SportsCardItem
import com.trama.trama.ui.widgets.LoadingDotsView
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.launch

/**
 * "Ver más" de una fila de eventos deportivos en Android TV -- misma carga que
 * [com.trama.trama.ui.fragments.SportsEventsListFragment] (móvil,
 * `sportsRepository.loadFilteredEvents`), con rejilla adaptada al mando en vez de lista vertical.
 */
class TvSportsMoreActivity : TramaAppCompatActivity() {

    private lateinit var recyclerView: RecyclerView
    private lateinit var gridAdapter: TvSportsMoreGridAdapter
    private lateinit var loadingIndicator: LoadingDotsView
    private lateinit var emptyMessage: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_tv_sports_more)

        val filter = SportsListFilter.valueOf(
            intent.getStringExtra(TvSportsMoreIntent.EXTRA_FILTER) ?: SportsListFilter.TODAY.name
        )
        val filterValue = intent.getStringExtra(TvSportsMoreIntent.EXTRA_FILTER_VALUE)
        val title = intent.getStringExtra(TvSportsMoreIntent.EXTRA_TITLE).orEmpty()

        findViewById<TextView>(R.id.sportsMoreTitle).text = title
        findViewById<View>(R.id.backButton).setOnClickListener { finish() }

        val container = TramaApplication.from(this).container
        loadingIndicator = findViewById(R.id.loadingIndicator)
        emptyMessage = findViewById(R.id.sportsMoreEmpty)
        recyclerView = findViewById(R.id.gridRecyclerView)
        recyclerView.setHasFixedSize(true)
        // Filas ya vistas se conservan enlazadas: al volver atrás no se re-enlazan (logos, iconos).
        recyclerView.setItemViewCacheSize(GRID_VIEW_CACHE_SIZE)
        recyclerView.itemAnimator = null

        // «Más» de Torneos / Deportes: rejilla de TARJETAS en vez de eventos.
        val cardTexts = intent.getStringArrayListExtra(TvSportsMoreIntent.EXTRA_CARD_TEXTS)
        if (cardTexts != null) {
            showCards(cardTexts, intent.getStringExtra(TvSportsMoreIntent.EXTRA_CARD_TYPE).orEmpty())
            return
        }

        gridAdapter = TvSportsMoreGridAdapter(container.reminderManager, lifecycleScope)
        recyclerView.layoutManager = FocusedRowOnTopGridLayoutManager(
            this,
            fitGridToCards(R.dimen.tv_sports_event_card_width)
        )
        recyclerView.adapter = gridAdapter
        loadEvents(filter, filterValue)
    }

    /** Todas las tarjetas de la fila de Torneos o Deportes (vienen ya cargadas en el intent). OK
     * sobre una abre sus eventos -- lo mismo que pulsarla en la pantalla de Deportes. */
    private fun showCards(texts: List<String>, type: String) {
        val cards = texts.map {
            val text = if (type == "torneo") SportsNames.league(it) else SportsNames.sport(it)
            SportsCardItem(text = text, type = type, iconResId = 0, value = it)
        }
        val filter = if (type == "torneo") SportsListFilter.TOURNAMENT else SportsListFilter.SPORT
        recyclerView.layoutManager = FocusedRowOnTopGridLayoutManager(
            this,
            fitGridToCards(R.dimen.tv_sports_pill_card_width)
        )
        recyclerView.adapter = TvSportsCardGridAdapter(cards) { card ->
            startActivity(
                TvSportsMoreIntent.create(
                    context = this,
                    filter = filter,
                    title = card.text,
                    filterValue = card.value
                )
            )
        }
        loadingIndicator.visibility = View.GONE
        emptyMessage.visibility = if (cards.isEmpty()) View.VISIBLE else View.GONE
        recyclerView.visibility = if (cards.isEmpty()) View.INVISIBLE else View.VISIBLE
        recyclerView.post {
            recyclerView.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
        }
    }

    /**
     * La rejilla usa la tarjeta de evento EXACTAMENTE igual que las filas de la pantalla de
     * Deportes (mismo tamaño fijo, mismo margen, mismo estilo): en vez de encoger la tarjeta para
     * que quepan N columnas, se calcula cuántas tarjetas de tamaño real caben y el hueco sobrante
     * se reparte a ambos lados para que la rejilla quede centrada. El título se alinea con el
     * borde izquierdo de la primera tarjeta. Devuelve el número de columnas. [cardWidthRes]: ancho
     * de la tarjeta de la rejilla (evento o torneo/deporte; ambas usan el mismo margen).
     */
    private fun fitGridToCards(@DimenRes cardWidthRes: Int): Int {
        val marginPx = resources.getDimensionPixelSize(R.dimen.tv_sports_event_card_margin)
        val cellPx = resources.getDimensionPixelSize(cardWidthRes) + 2 * marginPx
        val screenPx = resources.displayMetrics.widthPixels
        val minSidePx = (MIN_SIDE_PADDING_DP * resources.displayMetrics.density).toInt()
        val spanCount = ((screenPx - 2 * minSidePx) / cellPx).coerceAtLeast(1)
        val sidePx = ((screenPx - spanCount * cellPx) / 2).coerceAtLeast(0)
        recyclerView.setPadding(sidePx, recyclerView.paddingTop, sidePx, recyclerView.paddingBottom)
        findViewById<View>(R.id.titleContainer).let { header ->
            val headerSidePx = sidePx + marginPx
            header.setPadding(headerSidePx, header.paddingTop, headerSidePx, header.paddingBottom)
        }
        return spanCount
    }

    /**
     * Por defecto RecyclerView desplaza solo lo justo para que la tarjeta enfocada quepa: al bajar
     * la dejaba pegada al borde INFERIOR y empujaba todo hacia arriba, con la fila anterior cortada
     * a medias bajo el título. Aquí la fila enfocada se alinea siempre ARRIBA, justo bajo el
     * título: se ve entera, con la siguiente asomando debajo, y ninguna fila queda cortada por
     * arriba. Al final de la lista el propio RecyclerView limita el desplazamiento.
     */
    private class FocusedRowOnTopGridLayoutManager(context: Context, spanCount: Int) :
        GridLayoutManager(context, spanCount) {
        override fun requestChildRectangleOnScreen(
            parent: RecyclerView,
            child: View,
            rect: Rect,
            immediate: Boolean,
            focusedChildVisible: Boolean
        ): Boolean {
            val topMargin = (child.layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin ?: 0
            val dy = getDecoratedTop(child) - topMargin - paddingTop
            if (dy == 0) return false
            if (immediate) parent.scrollBy(0, dy) else parent.smoothScrollBy(0, dy)
            return true
        }
    }

    private fun loadEvents(filter: SportsListFilter, filterValue: String?) {
        val container = TramaApplication.from(this).container
        loadingIndicator.visibility = View.VISIBLE
        recyclerView.visibility = View.INVISIBLE
        emptyMessage.visibility = View.GONE
        lifecycleScope.launch {
            val events = runCatching {
                container.sportsRepository.loadFilteredEvents(filter, filterValue)
            }.getOrDefault(emptyList())
            loadingIndicator.visibility = View.GONE
            if (events.isEmpty()) {
                emptyMessage.visibility = View.VISIBLE
                return@launch
            }
            gridAdapter.submitEvents(events)
            recyclerView.visibility = View.VISIBLE
            recyclerView.post {
                recyclerView.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
            }
        }
    }

    companion object {
        private const val MIN_SIDE_PADDING_DP = 40
        private const val GRID_VIEW_CACHE_SIZE = 6
    }
}
