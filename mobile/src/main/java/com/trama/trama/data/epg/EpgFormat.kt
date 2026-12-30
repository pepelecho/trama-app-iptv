package com.trama.trama.data.epg

enum class EpgFormat {
    XML,
    GZIP_XML;

    companion object {
        private val GZIP_MAGIC = byteArrayOf(0x1f.toByte(), 0x8b.toByte())

        /**
         * Indica si la URL parece gzip por extensión. Solo se usa como pista débil;
         * la detección real se basa en el contenido ([detect]).
         */
        fun hintFromUrl(url: String): EpgFormat? {
            val path = url.substringBefore('?').trim().lowercase()
            return when {
                path.endsWith(".xml.gz") -> GZIP_XML
                path.endsWith(".gz") -> GZIP_XML
                path.endsWith(".xml") -> XML
                else -> null
            }
        }

        /**
         * Detecta el formato a partir del contenido descargado/leído, sin depender de la extensión.
         * Gzip solo si los magic bytes lo confirman; en caso contrario se intenta XML plano.
         */
        fun detect(
            contentType: String?,
            peekedBytes: ByteArray,
            readCount: Int
        ): EpgFormat {
            if (isGzipMagic(peekedBytes, readCount)) return GZIP_XML
            if (isLikelyPlainXml(peekedBytes, readCount)) return XML
            if (isGzipContentType(contentType) && !isLikelyPlainXml(peekedBytes, readCount)) {
                return GZIP_XML
            }
            return XML
        }

        fun isGzipMagic(bytes: ByteArray, readCount: Int): Boolean {
            if (readCount < GZIP_MAGIC.size) return false
            return bytes[0] == GZIP_MAGIC[0] && bytes[1] == GZIP_MAGIC[1]
        }

        private fun isGzipContentType(contentType: String?): Boolean {
            val subtype = contentType?.let { subtypeFromContentType(it) } ?: return false
            return subtype == "gzip" || subtype == "x-gzip"
        }

        private fun isLikelyPlainXml(bytes: ByteArray, readCount: Int): Boolean {
            if (readCount <= 0) return false
            var index = 0
            while (index < readCount && isXmlWhitespace(bytes[index])) {
                index++
            }
            if (index >= readCount) return false
            return bytes[index] == '<'.code.toByte()
        }

        private fun isXmlWhitespace(byte: Byte): Boolean {
            return byte == ' '.code.toByte() ||
                byte == '\t'.code.toByte() ||
                byte == '\n'.code.toByte() ||
                byte == '\r'.code.toByte()
        }

        private fun subtypeFromContentType(contentType: String): String {
            val mimeType = contentType.substringBefore(';').trim().lowercase()
            return mimeType.substringAfter('/', missingDelimiterValue = mimeType)
        }
    }
}
