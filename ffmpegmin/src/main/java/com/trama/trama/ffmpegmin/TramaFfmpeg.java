package com.trama.trama.ffmpegmin;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.IOException;

/**
 * FFmpeg mínimo propio para la GRABACIÓN de Trama: remux HLS/TS → MPEG-TS y sondeo de
 * duración/formato. Sustituyó a la antigua dependencia ffmpeg-kit — ver {@code ffmpegmin/BUILD.md}
 * y {@code .github/workflows/build-ffmpeg-min.yml}. Solo operaciones de contenedor ({@code -c
 * copy}), sin códecs ni red.
 *
 * <p>Si {@code libtramaffmpeg.so} no está para la ABI del dispositivo, {@link #isAvailable()} es
 * {@code false} y las llamadas fallan de forma controlada (mismo patrón que {@code :libmpv}).
 */
public final class TramaFfmpeg {

    private static final boolean AVAILABLE;

    static {
        boolean ok;
        try {
            System.loadLibrary("tramaffmpeg");
            ok = true;
        } catch (Throwable t) {
            ok = false;
        }
        AVAILABLE = ok;
    }

    private TramaFfmpeg() {}

    public static boolean isAvailable() {
        return AVAILABLE;
    }

    /** Formato de contenedor y duración (segundos) detectados. Campos {@code null} si desconocidos. */
    public static final class ProbeResult {
        @Nullable public final String format;
        @Nullable public final Double durationSeconds;

        ProbeResult(@Nullable String format, @Nullable Double durationSeconds) {
            this.format = format;
            this.durationSeconds = durationSeconds;
        }
    }

    /**
     * {@code ffmpeg -i input -map 0 -c copy -f mpegts output}.
     *
     * @throws IOException si falla el remux o si la librería nativa no está disponible.
     */
    public static void remuxToMpegTs(File input, File output) throws IOException {
        if (!AVAILABLE) {
            throw new IOException("libtramaffmpeg no disponible para esta arquitectura");
        }
        if (!input.exists() || input.length() <= 0L) {
            throw new IOException("No hay datos de entrada para remuxear");
        }
        File parent = output.getParentFile();
        if (parent != null) {
            parent.mkdirs();
        }
        if (output.exists() && !output.delete()) {
            throw new IOException("No se pudo limpiar la salida previa");
        }

        int rc = nativeRemux(input.getAbsolutePath(), output.getAbsolutePath());
        if (rc != 0) {
            throw new IOException("remux FFmpeg falló (rc=" + rc + ")");
        }
        if (!output.exists() || output.length() <= 0L) {
            throw new IOException("remux no produjo salida válida");
        }
    }

    /** Abre el fichero local y devuelve formato + duración. {@code null} si no se pudo abrir. */
    @Nullable
    public static ProbeResult probe(File file) {
        if (!AVAILABLE || !file.exists() || file.length() <= 0L) {
            return null;
        }
        String raw = nativeProbe(file.getAbsolutePath());
        if (raw == null) {
            return null;
        }
        String format = null;
        Double duration = null;
        for (String line : raw.split("\n")) {
            int idx = line.indexOf('=');
            if (idx <= 0) {
                continue;
            }
            String key = line.substring(0, idx);
            String value = line.substring(idx + 1).trim();
            if ("format".equals(key)) {
                format = value.isEmpty() ? null : value;
            } else if ("duration".equals(key)) {
                try {
                    double d = Double.parseDouble(value);
                    if (d > 0.0) {
                        duration = d;
                    }
                } catch (NumberFormatException ignored) {
                    // duración desconocida
                }
            }
        }
        return new ProbeResult(format, duration);
    }

    private static native int nativeRemux(String inPath, String outPath);

    @Nullable
    private static native String nativeProbe(String path);
}
