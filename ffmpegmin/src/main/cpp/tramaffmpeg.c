/*
 * tramaffmpeg — FFmpeg mínimo para la GRABACIÓN de Trama (sustituye a ffmpeg-kit).
 *
 * Solo dos operaciones, ambas de CONTENEDOR (cero decodificación / codificación):
 *   1. trama_remux_to_mpegts(): copia todas las pistas de un fichero local a MPEG-TS
 *      (equivale a `ffmpeg -i in -map 0 -c copy -f mpegts out`).
 *   2. trama_probe(): abre un fichero local y devuelve formato + duración
 *      (equivale a `ffprobe -show_entries format=...`).
 *
 * SIN red: los ficheros ya están descargados por OkHttp (HlsStreamRecorder / snapshots).
 * FFmpeg se compila con --disable-everything --disable-network (ver build-ffmpeg-min.yml),
 * así que este .so pesa ~3 MB en vez de los ~33 MB de ffmpeg-kit.
 *
 * FFmpeg n9.0.1 — LGPLv3 (--enable-version3, sin --enable-gpl). Ver ffmpegmin/NOTICE.
 */

#include <string.h>
#include <libavformat/avformat.h>
#include <libavcodec/avcodec.h>
#include <libavutil/avutil.h>
#include <libavutil/error.h>
#include <libavutil/mathematics.h>

/* ------------------------------------------------------------------ remux */

int trama_remux_to_mpegts(const char *in_path, const char *out_path) {
    AVFormatContext *ifmt = NULL;
    AVFormatContext *ofmt = NULL;
    AVPacket *pkt = NULL;
    int *stream_map = NULL;
    int nb_out = 0;
    int ret;

    ret = avformat_open_input(&ifmt, in_path, NULL, NULL);
    if (ret < 0) goto end;

    ret = avformat_find_stream_info(ifmt, NULL);
    if (ret < 0) goto end;

    ret = avformat_alloc_output_context2(&ofmt, NULL, "mpegts", out_path);
    if (ret < 0 || !ofmt) { if (ret >= 0) ret = AVERROR_UNKNOWN; goto end; }

    stream_map = av_malloc_array(ifmt->nb_streams, sizeof(*stream_map));
    if (!stream_map) { ret = AVERROR(ENOMEM); goto end; }

    for (unsigned i = 0; i < ifmt->nb_streams; i++) {
        AVStream *in_st = ifmt->streams[i];
        enum AVMediaType t = in_st->codecpar->codec_type;

        /* Equivalente a `-map 0`: se intenta copiar TODO stream de vídeo/audio/subtítulo/datos
         * (streams de datos = timed-ID3, KLV, SCTE-35, etc.). Como el origen y el destino son
         * ambos MPEG-TS, cualquier stream que produzca el demuxer mpegts lo sabe escribir el
         * muxer mpegts.
         *   - ATTACHMENT / tipos desconocidos: el contenedor MPEG-TS no puede transportarlos —
         *     ffmpeg CLI abortaría el remux entero; aquí se omite ese stream y se sigue.
         *   - Un stream de DATOS con un codec_id que el muxer mpegts no sabe etiquetar
         *     (avformat_query_codec == 0) también se omite, para no abortar toda la grabación
         *     por un stream auxiliar. Nunca se omite vídeo/audio/subtítulo. */
        int is_media = (t == AVMEDIA_TYPE_VIDEO || t == AVMEDIA_TYPE_AUDIO || t == AVMEDIA_TYPE_SUBTITLE);
        int is_data  = (t == AVMEDIA_TYPE_DATA);
        if (!is_media && !is_data) {
            stream_map[i] = -1;
            continue;
        }
        if (is_data &&
            avformat_query_codec(ofmt->oformat, in_st->codecpar->codec_id, FF_COMPLIANCE_NORMAL) == 0) {
            stream_map[i] = -1;
            continue;
        }
        AVStream *out_st = avformat_new_stream(ofmt, NULL);
        if (!out_st) { ret = AVERROR(ENOMEM); goto end; }
        ret = avcodec_parameters_copy(out_st->codecpar, in_st->codecpar);
        if (ret < 0) goto end;
        out_st->codecpar->codec_tag = 0;
        out_st->time_base = in_st->time_base;
        stream_map[i] = nb_out++;
    }
    if (nb_out == 0) { ret = AVERROR_STREAM_NOT_FOUND; goto end; }

    if (!(ofmt->oformat->flags & AVFMT_NOFILE)) {
        ret = avio_open(&ofmt->pb, out_path, AVIO_FLAG_WRITE);
        if (ret < 0) goto end;
    }

    ret = avformat_write_header(ofmt, NULL);
    if (ret < 0) goto end;

    pkt = av_packet_alloc();
    if (!pkt) { ret = AVERROR(ENOMEM); goto end; }

    while (av_read_frame(ifmt, pkt) >= 0) {
        int si = pkt->stream_index;
        if (si < 0 || si >= (int) ifmt->nb_streams || stream_map[si] < 0) {
            av_packet_unref(pkt);
            continue;
        }
        AVStream *in_st = ifmt->streams[si];
        AVStream *out_st = ofmt->streams[stream_map[si]];
        av_packet_rescale_ts(pkt, in_st->time_base, out_st->time_base);
        pkt->stream_index = stream_map[si];
        pkt->pos = -1;
        /* av_interleaved_write_frame aplica solo los bitstream filters que pida el muxer
         * (h264_mp4toannexb / hevc_mp4toannexb / aac_adtstoasc) — compilados en el build. */
        ret = av_interleaved_write_frame(ofmt, pkt);
        av_packet_unref(pkt);
        if (ret < 0) goto end;
    }

    ret = av_write_trailer(ofmt);

end:
    if (pkt) av_packet_free(&pkt);
    av_freep(&stream_map);
    if (ifmt) avformat_close_input(&ifmt);
    if (ofmt) {
        if (ofmt->pb && !(ofmt->oformat->flags & AVFMT_NOFILE)) avio_closep(&ofmt->pb);
        avformat_free_context(ofmt);
    }
    return ret < 0 ? ret : 0;
}

/* ------------------------------------------------------------------ probe */

/* Escribe "format=<nombre>\nduration=<segundos|>" en out (out_cap bytes, siempre NUL-terminado).
 * Devuelve 0 si se pudo abrir el fichero, negativo (AVERROR) si no. */
int trama_probe(const char *path, char *out, int out_cap) {
    if (out_cap > 0) out[0] = '\0';

    AVFormatContext *ctx = NULL;
    int ret = avformat_open_input(&ctx, path, NULL, NULL);
    if (ret < 0) return ret;

    /* find_stream_info da la duración estimada aunque el contenedor no la lleve explícita. */
    avformat_find_stream_info(ctx, NULL);

    const char *fmt = (ctx->iformat && ctx->iformat->name) ? ctx->iformat->name : "";

    char dur[32];
    if (ctx->duration != AV_NOPTS_VALUE && ctx->duration > 0) {
        double secs = (double) ctx->duration / (double) AV_TIME_BASE;
        snprintf(dur, sizeof(dur), "%.3f", secs);
    } else {
        dur[0] = '\0';
    }

    snprintf(out, out_cap, "format=%s\nduration=%s", fmt, dur);

    avformat_close_input(&ctx);
    return 0;
}
