# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# --- Ofuscación (dificultar la ingeniería inversa del release).
# Todas las clases ofuscadas se mueven a un único paquete raíz: desaparece la estructura
# `com.trama.trama.player.iptv...`, que es lo que más orienta a quien descompila. Las clases con
# `-keep` (componentes del manifest, Room, WorkManager, JNI) conservan su nombre y no se mueven.
-repackageclasses ''
# Permite a R8 abrir visibilidades para fusionar e inlinear más clases/métodos entre paquetes:
# menos estructura original reconocible y binario algo más pequeño.
-allowaccessmodification

# Trazas de error legibles SOLO para nosotros: se conservan los números de línea, pero el nombre
# real del fichero fuente se sustituye por "SourceFile". Para traducir una traza de un release hace
# falta el `mapping.txt` de ESE build (mobile/build/outputs/mapping/release/): guardarlo en privado
# junto a cada versión publicada — sin él, las trazas de esa versión son indescifrables.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# --- smbj: referencia opcionalmente autenticación Kerberos (org.ietf.jgss) y resolución de
# expresiones EL (javax.el) para integraciones de escritorio/JEE que esta app no usa (solo
# autenticación NTLM en la red local) — esas clases no existen en el runtime de Android. Sin
# estas reglas R8 no compila. Son las que el propio R8 genera en missing_rules.txt; nada más.
-dontwarn javax.el.BeanELResolver
-dontwarn javax.el.ELContext
-dontwarn javax.el.ELResolver
-dontwarn javax.el.ExpressionFactory
-dontwarn javax.el.FunctionMapper
-dontwarn javax.el.ValueExpression
-dontwarn javax.el.VariableMapper
-dontwarn org.ietf.jgss.GSSContext
-dontwarn org.ietf.jgss.GSSCredential
-dontwarn org.ietf.jgss.GSSException
-dontwarn org.ietf.jgss.GSSManager
-dontwarn org.ietf.jgss.GSSName
-dontwarn org.ietf.jgss.Oid

# --- dcerpc (rapid7, usada por smbj para listar los recursos compartidos de un servidor): referencia
# java.rmi.UnmarshalException, que no existe en Android. Se conserva entera (librería pequeña) para
# no depender de qué clases toque por reflexión en release.
-dontwarn java.rmi.**
-keep class com.rapid7.client.dcerpc.** { *; }

# --- smbj: su bus de eventos interno (mbassador) invoca por REFLEXIÓN los métodos anotados con
# @Handler (p. ej. Connection.sessionLogoff, SMBClient.connectionClosed). Nadie los llama
# directamente, así que R8 los eliminaba: al cerrar, la conexión no se enteraba de que la sesión
# ya había hecho logoff, intentaba cerrarla otra vez y esperaba al timeout del servidor. Cada
# operación SMB (probar conexión, cada carpeta del selector) pagaba esa espera — SMB lentísimo
# SOLO en release. Se conservan smbj (y su asn-one) y mbassador enteros: son librerías pequeñas.
-keep class com.hierynomus.** { *; }
-keep class net.engio.mbassy.** { *; }
-keepclassmembers class * {
    @net.engio.mbassy.listener.Handler <methods>;
}
-keepattributes RuntimeVisibleAnnotations

# --- libVLC: libvlcjni.so busca clases Java por JNI FindClass() (p. ej.
# org.videolan.libvlc.interfaces.IMedia$Slave). Sin este keep, R8 las renombra/elimina y VLC
# entra en bucle de crash al arrancar (JNI_ERR en JNI_OnLoad) — comprobado en dispositivo real
# durante la auditoría. Es la regla que recomienda el propio proyecto VLC-Android.
-keep class org.videolan.libvlc.** { *; }
-dontwarn org.videolan.libvlc.**

# --- C1: coste CERO de los logs de depuración en RELEASE.
# `android.util.Log.d()` / `.i()` no tienen efectos secundarios observables: con
# `-assumenosideeffects`, R8 elimina las llamadas cuyo valor de retorno no se usa (siempre lo es)
# y, en cascada, la construcción de sus argumentos como código muerto — concatenaciones de
# String / cadenas `StringBuilder` de las plantillas Kotlin, `String.format`, arrays de varargs,
# autoboxing. Se CONSERVAN `Log.w()` / `Log.e()` / `Log.wtf()` (diagnóstico en producción).
# Alcanza también a los wrappers propios que terminan aquí: `TramaLog.d()` (queda vacío tras
# quitar su `Log.d` interno → R8 lo inline y borra la construcción del string en el call site),
# `ChannelLoadTiming` (usa `android.util.Log.i` directo) y `VlcDiagnostics` (vía `TramaLog.d`).
# Solo se aplica en RELEASE: este fichero solo entra con `isMinifyEnabled`.
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int i(...);
}

# `String.format` es puro: R8 solo puede borrar invocaciones cuyo resultado NO se usa. Tras
# quitar los `Log.d`/`.i` de arriba, los `"%.1f".format(...)` / `String.format(...)` que solo
# alimentaban esos logs quedan como resultado muerto y se eliminan. Los `String.format` cuyo
# resultado SÍ se usa (tiempos del OSD, %-encoding de URLs Xtream, ranking de pósters) NO se
# tocan — `-assumenosideeffects` nunca elimina una llamada con resultado en uso.
-assumenosideeffects class java.lang.String {
    public static java.lang.String format(...);
}
# --- Serialización Java (objetos que viajan por Intent como `Serializable`, p. ej. CatalogItem).
# `ObjectOutputStream` invoca por REFLEXIÓN `writeReplace()` / `readResolve()` / `writeObject()` /
# `readObject()`; nadie los llama directamente y R8 los eliminaba. Caso real en release: las
# colecciones de Kotlin `buildMap {}` / `buildList {}` (MapBuilder / ListBuilder) solo son
# serializables a través de su `writeReplace()`; sin él se serializan campo a campo y MapBuilder
# arrastra vistas internas no serializables → `BadParcelableException ... NotSerializableException:
# MapBuilderEntries` al abrir la ficha de una serie con progreso restaurado de la BD. El fichero
# por defecto de AGP (proguard-android-optimize.txt) YA NO incluye esta regla clásica.
-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    private static final java.io.ObjectStreamField[] serialPersistentFields;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}

# Complemento de la regla anterior: los sustitutos que devuelve `writeReplace()` en las
# colecciones de Kotlin (`SerializedCollection` para buildList/buildSet, `SerializedMap` para
# buildMap) son `Externalizable`, y `ObjectInputStream` los reconstruye por REFLEXIÓN con su
# constructor público sin argumentos antes de llamar a `readExternal()`. R8 lo eliminaba por no
# tener llamadores: `InvalidClassException: ... no valid constructor` al abrir VodPlayerActivity
# con un CatalogItem cuyos `episodes` venían de `buildList {}`.
-keepclassmembers class * implements java.io.Externalizable {
    public <init>();
}
