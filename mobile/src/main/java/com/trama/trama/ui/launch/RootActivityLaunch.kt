package com.trama.trama.ui.launch

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Build
import com.trama.trama.MainActivity
import com.trama.trama.core.util.AppLocale
import com.trama.trama.ui.androidtv.activity.TvMainActivity

/**
 * Abrir la Activity raíz de Trama ([TvMainActivity] en TV, [MainActivity] en móvil) desde fuera de
 * su tarea: arranque automático, recordatorios, notificaciones, reinicio por idioma.
 *
 * Android guarda el intent con el que nació cada tarea. Cuando el launcher pide la Activity raíz
 * de una tarea que ya existe y su intent NO equivale al de la tarea (`Intent.filterEquals`: acción,
 * categorías, componente...; los extras no cuentan), si lo que hay arriba es otra pantalla
 * (reproductor, ficha) Android no trae la tarea tal cual: apila una Activity raíz NUEVA encima. Un
 * `Intent(context, TvMainActivity::class.java)` pelado, sin acción, basta para dejar la tarea en
 * ese estado (y cada lanzamiento con `CLEAR_TOP` que llega a la raíz sustituye el intent de la
 * tarea por el suyo). Resultado visto: "al volver a Trama siempre sale Inicio" y, al salir, otra
 * Trama debajo.
 *
 * De ahí las dos piezas: [intent] construye el mismo intent que el launcher, e
 * [isRedundantLauncherInstance] deshace la instancia duplicada si aun así llega a crearse (tarea
 * que ya venía mal de una versión anterior, launchers que añaden algo más al intent).
 */
object RootActivityLaunch {

    /**
     * Intent explícito por clase (sin resolución por PackageManager) e idéntico al del launcher.
     * El paquete también cuenta en `filterEquals`, y cada launcher hace lo suyo (visto en logcat):
     * el de Google TV lanza `act=MAIN cat=[LEANBACK_LAUNCHER] pkg=com.trama.trama cmp=...`; el de
     * móvil (Launcher3/Pixel) lanza sin `pkg`.
     */
    fun intent(context: Context): Intent {
        val television = AppLocale.isTelevision(context)
        return Intent(Intent.ACTION_MAIN).apply {
            addCategory(
                if (television) Intent.CATEGORY_LEANBACK_LAUNCHER else Intent.CATEGORY_LAUNCHER
            )
            if (television) setPackage(context.packageName)
            setClass(
                context.applicationContext,
                if (television) TvMainActivity::class.java else MainActivity::class.java
            )
        }
    }

    /**
     * `true` si esta Activity raíz se ha creado ENCIMA de una tarea de Trama que ya existía, a
     * raíz de un lanzamiento de launcher: no debe montarse; al terminarla queda a la vista la
     * tarea tal y como estaba. Solo mira intents de launcher: el final del asistente de listas
     * abre la raíz dentro de la propia tarea con un intent sin acción, y ese sí es legítimo.
     */
    fun isRedundantLauncherInstance(activity: Activity): Boolean {
        if (activity.isTaskRoot) return false
        val intent = activity.intent ?: return false
        if (intent.action != Intent.ACTION_MAIN) return false
        val fromLauncher = intent.hasCategory(Intent.CATEGORY_LAUNCHER) ||
            intent.hasCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        return fromLauncher && hasSameRootBelow(activity)
    }

    /**
     * La tarea en la que ha caído la Activity es de Trama (`appTasks` solo lista las tareas cuya
     * base es este paquete) Y su Activity base es esta misma clase: hay otra raíz de Trama debajo
     * a la que volver. No se cumple (y entonces la Activity se monta con normalidad) si otra app
     * abre Trama DENTRO de su propia tarea, o si la tarea nació de otra pantalla (p. ej. un
     * recordatorio que abrió directamente el reproductor): terminar ahí dejaría al usuario sin
     * forma de llegar a Inicio.
     */
    private fun hasSameRootBelow(activity: Activity): Boolean = runCatching {
        val manager = activity.getSystemService(ActivityManager::class.java) ?: return@runCatching false
        manager.appTasks.any { task ->
            val info = task.taskInfo
            val id = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                info.taskId
            } else {
                @Suppress("DEPRECATION")
                info.id
            }
            id == activity.taskId && info.baseActivity?.className == activity.javaClass.name
        }
    }.getOrDefault(false)
}
