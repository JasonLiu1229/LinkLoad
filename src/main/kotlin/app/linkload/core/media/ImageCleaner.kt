package app.linkload.core.media

import java.io.ByteArrayOutputStream

/**
 * Removes metadata from images without touching the picture: only the file's blocks are filtered, nothing is
 * re-encoded. Each format uses a keep-list, so unknown blocks are dropped. Pure.
 */
object ImageCleaner {

    /** The cleaned file, or null when the format isn't supported or the file is damaged. */
    fun clean(data: ByteArray): ByteArray? = runCatching {
        when {
            data.at(0, 0xFF, 0xD8, 0xFF) -> jpeg(data)
            data.at(0, 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) -> png(data)
            data.ascii(0, 4) == "RIFF" && data.ascii(8, 4) == "WEBP" -> webp(data)
            data.ascii(0, 4) == "GIF8" -> gif(data)
            else -> null
        }
    }.getOrNull()

    // ---- JPEG: EXIF, XMP, IPTC (Instagram's "FBMD" ID lives there), comments, content credentials

    private fun jpeg(d: ByteArray): ByteArray? {
        val out = ByteArrayOutputStream(d.size)
        out.write(d, 0, 2)
        var orientation = 1
        var orientationWritten = false
        var i = 2
        while (i < d.size) {
            if (d.u8(i) != 0xFF) return null
            while (d.u8(i + 1) == 0xFF) i++ // padding
            val marker = d.u8(i + 1)
            if (marker == 0xD9) { // end of image; anything after it (motion photos, previews) is dropped
                out.write(d, i, 2)
                return out.toByteArray()
            }
            val end = i + 2 + d.be16(i + 2)
            if (end > d.size) return null
            val isIcc = marker == 0xE2 && d.ascii(i + 4, 11) == "ICC_PROFILE"
            val isMetadata = marker in 0xE1..0xEF && marker != 0xEE && !isIcc || marker == 0xFE
            if (marker == 0xE1 && d.ascii(i + 4, 4) == "Exif") orientation = exifOrientation(d, i + 10, end)
            if (!isMetadata) {
                // Phones store photos sideways plus a "rotate me" flag. Keep only that flag, or the photo would tip over.
                if (marker != 0xE0 && orientation in 2..8 && !orientationWritten) {
                    out.write(orientationSegment(orientation))
                    orientationWritten = true
                }
                out.write(d, i, end - i)
            }
            i = end
            if (marker == 0xDA) { // compressed picture data runs until the next real marker
                val start = i
                while (!(d.u8(i) == 0xFF && d.u8(i + 1) != 0x00 && d.u8(i + 1) !in 0xD0..0xD7)) i++
                out.write(d, start, i - start)
            }
        }
        return null
    }

    private fun exifOrientation(d: ByteArray, tiff: Int, end: Int): Int {
        val little = d.ascii(tiff, 2) == "II"
        fun u16(p: Int) = if (little) d.u8(p) or (d.u8(p + 1) shl 8) else d.be16(p)
        fun u32(p: Int) = if (little) u16(p) or (u16(p + 2) shl 16) else (u16(p) shl 16) or u16(p + 2)
        val ifd = tiff + u32(tiff + 4)
        if (ifd < tiff || ifd + 2 > end) return 1
        for (n in 0 until u16(ifd)) {
            val entry = ifd + 2 + n * 12
            if (entry + 12 > end) break
            if (u16(entry) == 0x0112) return u16(entry + 8)
        }
        return 1
    }

    private fun orientationSegment(orientation: Int): ByteArray = intArrayOf(
        0xFF, 0xE1, 0x00, 0x22, 0x45, 0x78, 0x69, 0x66, 0, 0, // APP1, length 34, "Exif"
        0x4D, 0x4D, 0x00, 0x2A, 0, 0, 0, 8, // big-endian TIFF, first IFD at 8
        0x00, 0x01, 0x01, 0x12, 0x00, 0x03, 0, 0, 0, 1, 0x00, orientation, 0, 0, // one entry: orientation
        0, 0, 0, 0,
    ).map { it.toByte() }.toByteArray()

    // ---- PNG

    private val PNG_KEEP = setOf(
        "IHDR", "PLTE", "IDAT", "IEND", "tRNS", "cHRM", "gAMA", "iCCP", "sBIT", "sRGB", "cICP", "mDCV", "cLLI", "bKGD", "pHYs",
        "acTL", "fcTL", "fdAT",
    )

    private fun png(d: ByteArray): ByteArray? {
        val out = ByteArrayOutputStream(d.size)
        out.write(d, 0, 8)
        var i = 8
        while (i + 12 <= d.size) {
            val size = d.be32(i)
            val type = d.ascii(i + 4, 4)
            val next = i + 12 + size
            if (size < 0 || next > d.size) return null
            if (type in PNG_KEEP) out.write(d, i, next - i)
            if (type == "IEND") return out.toByteArray()
            i = next
        }
        return null
    }

    // ---- WebP

    private val WEBP_KEEP = setOf("VP8X", "VP8 ", "VP8L", "ALPH", "ANIM", "ANMF", "ICCP")

    private fun webp(d: ByteArray): ByteArray? {
        val body = ByteArrayOutputStream(d.size)
        val riffEnd = minOf(d.size.toLong(), 8L + d.le32(4)).toInt()
        var i = 12
        while (i + 8 <= riffEnd) {
            val size = d.le32(i + 4)
            val next = i + 8 + size + (size and 1)
            if (size < 0 || i + 8 + size > d.size) return null
            val type = d.ascii(i, 4)
            if (type in WEBP_KEEP) {
                val chunk = d.copyOfRange(i, minOf(next, d.size))
                // VP8X announces which extras exist: clear its EXIF (0x08) and XMP (0x04) bits
                if (type == "VP8X") chunk[8] = (chunk.u8(8) and 0x0C.inv()).toByte()
                body.write(chunk)
                if (next > d.size) body.write(0)
            }
            i = next
        }
        if (body.size() == 0) return null
        val total = body.size() + 4
        val out = ByteArrayOutputStream(total + 8)
        out.write("RIFF".toByteArray())
        repeat(4) { out.write(total shr (8 * it)) }
        out.write("WEBP".toByteArray())
        body.writeTo(out)
        return out.toByteArray()
    }

    // ---- GIF: comments and XMP; the loop setting stays

    private fun gif(d: ByteArray): ByteArray? {
        fun tableSize(flags: Int) = if (flags and 0x80 != 0) 3 shl ((flags and 7) + 1) else 0
        fun skipBlocks(from: Int): Int { var p = from; while (d.u8(p) != 0) p += d.u8(p) + 1; return p + 1 }

        val out = ByteArrayOutputStream(d.size)
        var i = 13 + tableSize(d.u8(10))
        out.write(d, 0, i)
        while (i < d.size) {
            when (d.u8(i)) {
                0x3B -> { out.write(0x3B); return out.toByteArray() }
                0x2C -> {
                    val end = skipBlocks(i + 10 + tableSize(d.u8(i + 9)) + 1)
                    out.write(d, i, end - i)
                    i = end
                }
                0x21 -> {
                    val label = d.u8(i + 1)
                    val end = skipBlocks(i + 2)
                    val loop = label == 0xFF && d.ascii(i + 3, 11) in setOf("NETSCAPE2.0", "ANIMEXTS1.0")
                    if (label == 0xF9 || label == 0x01 || loop) out.write(d, i, end - i)
                    i = end
                }
                else -> return null
            }
        }
        return null
    }

    // ---- bytes

    private fun ByteArray.u8(i: Int) = this[i].toInt() and 0xFF
    private fun ByteArray.be16(i: Int) = (u8(i) shl 8) or u8(i + 1)
    private fun ByteArray.be32(i: Int) = (be16(i) shl 16) or be16(i + 2)
    private fun ByteArray.le32(i: Int) = u8(i) or (u8(i + 1) shl 8) or (u8(i + 2) shl 16) or (u8(i + 3) shl 24)
    private fun ByteArray.ascii(i: Int, n: Int) = if (i + n > size) "" else String(this, i, n, Charsets.ISO_8859_1)
    private fun ByteArray.at(i: Int, vararg v: Int) = i + v.size <= size && v.indices.all { u8(i + it) == v[it] }
}
