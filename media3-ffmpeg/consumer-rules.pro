# Reglas de la extensión FFmpeg de Media3 (vendorizadas del tag 1.11.0,
# libraries/decoder_ffmpeg/proguard-rules.txt). Se aplican a :mobile al minificar.

# Evita ofuscar los nombres de los métodos nativos.
-keepclasseswithmembernames class * {
    native <methods>;
}

# Método llamado desde código nativo.
-keep, includedescriptorclasses class androidx.media3.decoder.ffmpeg.FfmpegAudioDecoder {
  private java.nio.ByteBuffer growOutputBuffer(androidx.media3.decoder.SimpleDecoderOutputBuffer, int);
}

# ffmpeg_video_jni.cc (propio, no vendorizado) busca estas clases y sus campos por JNI
# FindClass()/GetFieldID() con nombres fijos ("androidx/media3/decoder/DecoderOutputBuffer",
# "androidx/media3/decoder/VideoDecoderOutputBuffer") — sin este keep, R8 las renombra/elimina y
# ffmpegVideoInitialize falla con ClassNotFoundException al reproducir en release (comprobado en
# dispositivo real). Mismo patrón que el keep de libVLC en mobile/proguard-rules.pro.
-keep class androidx.media3.decoder.DecoderOutputBuffer { *; }
-keep class androidx.media3.decoder.VideoDecoderOutputBuffer { *; }
