package com.example.zvideopro.gif

/**
 * A minimal GIF89a parser used only by tests, so the encoder's output can be checked at the
 * palette-index level rather than merely structurally.
 */
object GifBytes {

    class Frame(
        val delayCs: Int,
        val disposal: Int,
        val transparentFlag: Boolean,
        val transparentIndex: Int,
        val palette: ByteArray,
        val indices: IntArray
    ) {
        fun rgbAt(x: Int, y: Int, width: Int): Int {
            val i = indices[y * width + x]
            return ((palette[i * 3].toInt() and 0xff) shl 16) or
                    ((palette[i * 3 + 1].toInt() and 0xff) shl 8) or
                    (palette[i * 3 + 2].toInt() and 0xff)
        }

        fun isTransparent(x: Int, y: Int, width: Int): Boolean =
            transparentFlag && indices[y * width + x] == transparentIndex
    }

    class Gif(
        val width: Int,
        val height: Int,
        val backgroundIndex: Int,
        val loopCount: Int?,
        val globalPalette: ByteArray?,
        val frames: List<Frame>
    )

    fun parse(bytes: ByteArray): Gif {
        var p = 0
        fun u8() = bytes[p++].toInt() and 0xff
        fun u16(): Int {
            val v = (bytes[p].toInt() and 0xff) or ((bytes[p + 1].toInt() and 0xff) shl 8)
            p += 2
            return v
        }

        require(String(bytes, 0, 6, Charsets.ISO_8859_1) == "GIF89a") { "bad signature" }
        p = 6

        val width = u16()
        val height = u16()
        val packed = u8()
        val backgroundIndex = u8()
        u8() // aspect ratio

        var globalPalette: ByteArray? = null
        if (packed and 0x80 != 0) {
            val n = 1 shl ((packed and 0x07) + 1)
            globalPalette = bytes.copyOfRange(p, p + n * 3)
            p += n * 3
        }

        fun readSubBlocks(): ByteArray {
            val out = ArrayList<Byte>()
            while (true) {
                val len = u8()
                if (len == 0) break
                for (i in 0 until len) out.add(bytes[p + i])
                p += len
            }
            return out.toByteArray()
        }

        var loopCount: Int? = null
        var pendingDelay = 0
        var pendingDisposal = 0
        var pendingTransFlag = false
        var pendingTransIndex = 0
        val frames = ArrayList<Frame>()

        loop@ while (p < bytes.size) {
            when (u8()) {
                0x3B -> break@loop // trailer

                0x21 -> when (u8()) { // extension
                    0xF9 -> {
                        val size = u8()
                        require(size == 4) { "bad GCE size $size" }
                        val flags = u8()
                        pendingDisposal = (flags shr 2) and 0x07
                        pendingTransFlag = (flags and 0x01) != 0
                        pendingDelay = u16()
                        pendingTransIndex = u8()
                        require(u8() == 0) { "GCE not terminated" }
                    }
                    0xFF -> {
                        val size = u8()
                        val id = String(bytes, p, size, Charsets.ISO_8859_1)
                        p += size
                        val data = readSubBlocks()
                        if (id == "NETSCAPE2.0" && data.size >= 3 && data[0].toInt() == 1) {
                            loopCount = (data[1].toInt() and 0xff) or
                                    ((data[2].toInt() and 0xff) shl 8)
                        }
                    }
                    else -> readSubBlocks()
                }

                0x2C -> { // image descriptor
                    u16(); u16() // left, top
                    val w = u16()
                    val h = u16()
                    val imgPacked = u8()
                    var palette = globalPalette
                    if (imgPacked and 0x80 != 0) {
                        val n = 1 shl ((imgPacked and 0x07) + 1)
                        palette = bytes.copyOfRange(p, p + n * 3)
                        p += n * 3
                    }
                    val minCodeSize = u8()
                    val data = readSubBlocks()
                    frames.add(
                        Frame(
                            delayCs = pendingDelay,
                            disposal = pendingDisposal,
                            transparentFlag = pendingTransFlag,
                            transparentIndex = pendingTransIndex,
                            palette = requireNotNull(palette) { "frame has no palette" },
                            indices = lzwDecode(minCodeSize, data, w * h)
                        )
                    )
                }

                else -> throw IllegalStateException("unexpected block at ${p - 1}")
            }
        }

        return Gif(width, height, backgroundIndex, loopCount, globalPalette, frames)
    }

    /** Standard GIF variable-width LZW decoder, LSB-first. */
    private fun lzwDecode(minCodeSize: Int, data: ByteArray, pixelCount: Int): IntArray {
        val clear = 1 shl minCodeSize
        val eoi = clear + 1

        val prefix = IntArray(4096)
        val suffix = IntArray(4096)
        val firstByte = IntArray(4096)
        for (i in 0 until clear) {
            prefix[i] = -1
            suffix[i] = i
            firstByte[i] = i
        }

        var codeSize = minCodeSize + 1
        var next = eoi + 1
        var prev = -1
        var bitPos = 0
        val stack = IntArray(4096)
        val out = IntArray(pixelCount)
        var outPos = 0

        fun readCode(): Int {
            var code = 0
            for (i in 0 until codeSize) {
                val bitIndex = bitPos + i
                val byteIndex = bitIndex ushr 3
                if (byteIndex >= data.size) return eoi
                val bit = (data[byteIndex].toInt() shr (bitIndex and 7)) and 1
                code = code or (bit shl i)
            }
            bitPos += codeSize
            return code
        }

        while (outPos < pixelCount) {
            val code = readCode()
            if (code == eoi) break
            if (code == clear) {
                codeSize = minCodeSize + 1
                next = eoi + 1
                prev = -1
                continue
            }
            if (prev == -1) {
                out[outPos++] = suffix[code]
                prev = code
                continue
            }

            var sp = 0
            var cur = code
            if (cur >= next) {
                stack[sp++] = firstByte[prev]
                cur = prev
            }
            while (cur >= clear) {
                stack[sp++] = suffix[cur]
                cur = prefix[cur]
            }
            stack[sp++] = suffix[cur]
            val head = suffix[cur]

            while (sp > 0 && outPos < pixelCount) out[outPos++] = stack[--sp]

            if (next < 4096) {
                prefix[next] = prev
                suffix[next] = head
                firstByte[next] = firstByte[prev]
                next++
                if (next == (1 shl codeSize) && codeSize < 12) codeSize++
            }
            prev = code
        }
        return out
    }
}
