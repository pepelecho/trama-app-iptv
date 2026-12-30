package com.trama.trama.ui.launch

/** Tiempos del ciclo de vida ([AppLifecycle]), juntos para poder ajustarlos en un solo sitio. */
object LifecycleTimings {

    // Ya no hay margen de gracia para la suspensión: toda suspensión (o salvapantallas) es una
    // entrada limpia al volver (decisión del usuario, 2026-10-09; antes eran 10 minutos).

    /**
     * Trama en segundo plano (HOME) durante al menos esto: caduca la autorización temporal del PIN
     * parental. Una suspensión real la caduca siempre, al instante.
     */
    const val HOME_PIN_TIMEOUT_MS = 15 * 60_000L

    /**
     * VOD en pausa en segundo plano durante al menos esto: se suelta el motor (y con él la conexión
     * al proveedor, que suele admitir una sola) y al volver se reconstruye en la posición guardada.
     * Por debajo, volver es inmediato. No había ningún mecanismo previo que reutilizar; valor de
     * partida: holgado para un "HOME y vuelvo", corto frente a una grabación programada o un aviso
     * de recordatorio que necesiten esa conexión.
     */
    const val VOD_BACKGROUND_RELEASE_MS = 2 * 60_000L
}
