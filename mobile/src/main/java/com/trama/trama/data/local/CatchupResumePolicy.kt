package com.trama.trama.data.local

/**
 * Qué hacer con la posición recordada de un programa de catch-up al salir de él (función pura de
 * [CatchupResumeStore.save]):
 *  - SAVE: a mitad del programa, se guarda (sobrescribe la anterior).
 *  - CLEAR: visto entero, o vuelto al principio a propósito -- la posición vieja ya no vale y,
 *    sin borrarla, el programa se reabría en un punto que el usuario ya había descartado.
 *  - IGNORE: instante anterior al inicio (dato basura de una transición): no se toca nada.
 *
 * Aterrizar con las flechas anterior/siguiente en un programa con historial lo abre en ese
 * historial, no en el principio, así que "en el principio" nunca es un simple paso por el programa.
 */
object CatchupResumePolicy {

    enum class Decision { SAVE, CLEAR, IGNORE }

    fun decide(programStartMs: Long, programEndMs: Long, wallClockMs: Long): Decision {
        val end = programEndMs.takeIf { it > programStartMs } ?: Long.MAX_VALUE
        return when {
            wallClockMs < programStartMs -> Decision.IGNORE
            wallClockMs >= end - CatchupResumeStore.END_TOLERANCE_MS -> Decision.CLEAR
            wallClockMs <= programStartMs + CatchupResumeStore.MIN_OFFSET_MS -> Decision.CLEAR
            else -> Decision.SAVE
        }
    }
}
