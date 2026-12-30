# Solo se aplica en RELEASE con `tramaLogs=false` (ver mobile/build.gradle.kts): producción sin
# ningún log en Logcat. Complementa la regla C1 de proguard-rules.pro (que ya quita Log.d / Log.i
# en todo release): aquí caen también avisos y errores, tanto de la app como de las librerías que
# escriben con android.util.Log.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static int e(...);
    public static int wtf(...);
    public static int println(...);
}

# Wrapper propio: al declararlo sin efectos, R8 elimina la llamada Y la construcción del mensaje
# (plantillas de String, anonymizeUrl(...), etc.) en cada call site.
-assumenosideeffects class com.trama.trama.core.util.TramaLog {
    public void w(...);
    public void d(...);
    public void e(...);
}
