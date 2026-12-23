package com.example.core.qr

/**
 * Pure Kotlin ISO/IEC 18004 QR Code matrix generator (Byte mode, ECC Level L, Versions 1..6).
 * Generates genuinely scannable QR codes with zero external binary dependencies.
 */
object QrCodeEncoder {

    data class QrMatrix(val size: Int, val modules: BooleanArray) {
        operator fun get(x: Int, y: Int): Boolean = modules[y * size + x]
    }

    private data class VersionSpec(
        val version: Int,
        val size: Int,
        val dataCodewords: Int,
        val ecCodewordsPerBlock: Int,
        val numBlocks: Int,
        val alignmentCenters: IntArray
    )

    // Standard QR Level L capacities (byte mode fits dataCodewords - 2 bytes)
    private val specs = arrayOf(
        VersionSpec(1, 21, 19, 7, 1, intArrayOf()),
        VersionSpec(2, 25, 34, 10, 1, intArrayOf(6, 18)),
        VersionSpec(3, 29, 55, 15, 1, intArrayOf(6, 22)),
        VersionSpec(4, 33, 80, 20, 1, intArrayOf(6, 26)),
        VersionSpec(5, 37, 108, 26, 1, intArrayOf(6, 30)),
        VersionSpec(6, 41, 136, 18, 2, intArrayOf(6, 34))
    )

    private val gfExp = IntArray(512)
    private val gfLog = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            gfExp[i] = x
            gfLog[x] = i
            x = x shl 1
            if (x and 0x100 != 0) x = x xor 0x11D
        }
        for (i in 255 until 512) gfExp[i] = gfExp[i - 255]
    }

    private fun gfMul(a: Int, b: Int): Int {
        if (a == 0 || b == 0) return 0
        return gfExp[gfLog[a] + gfLog[b]]
    }

    private fun rsGeneratorPoly(degree: Int): IntArray {
        var poly = intArrayOf(1)
        for (i in 0 until degree) {
            val next = IntArray(poly.size + 1)
            val root = gfExp[i]
            for (j in poly.indices) {
                next[j] = next[j] xor poly[j]
                next[j + 1] = next[j + 1] xor gfMul(poly[j], root)
            }
            poly = next
        }
        return poly
    }

    private fun rsEncode(data: IntArray, ecCount: Int): IntArray {
        val gen = rsGeneratorPoly(ecCount)
        val rem = IntArray(ecCount)
        for (b in data) {
            val factor = b xor rem[0]
            System.arraycopy(rem, 1, rem, 0, ecCount - 1)
            rem[ecCount - 1] = 0
            for (i in 0 until ecCount) {
                rem[i] = rem[i] xor gfMul(gen[i + 1], factor)
            }
        }
        return rem
    }

    fun encode(text: String): QrMatrix {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val spec = specs.firstOrNull { bytes.size + 2 <= it.dataCodewords }
            ?: throw IllegalArgumentException(
                "Payload too large for Version 1-6 QR (${bytes.size} bytes; max 134 bytes)"
            )

        val bits = ArrayList<Int>(spec.dataCodewords * 8)
        fun appendBits(value: Int, count: Int) {
            for (i in count - 1 downTo 0) bits.add((value ushr i) and 1)
        }

        // Byte mode indicator (0100) + 8-bit character count (versions 1..9)
        appendBits(0b0100, 4)
        appendBits(bytes.size, 8)
        for (b in bytes) appendBits(b.toInt() and 0xFF, 8)

        val totalBits = spec.dataCodewords * 8
        val terminator = minOf(4, totalBits - bits.size)
        repeat(terminator) { bits.add(0) }
        while (bits.size % 8 != 0) bits.add(0)

        val data = IntArray(spec.dataCodewords)
        var idx = 0
        while (idx * 8 < bits.size) {
            var v = 0
            for (j in 0 until 8) v = (v shl 1) or bits[idx * 8 + j]
            data[idx++] = v
        }
        var padIdx = 0
        while (idx < data.size) {
            data[idx++] = if (padIdx % 2 == 0) 0xEC else 0x11
            padIdx++
        }

        // Split blocks & compute RS ECC
        val blockSize = spec.dataCodewords / spec.numBlocks
        val dataBlocks = Array(spec.numBlocks) { b ->
            data.copyOfRange(b * blockSize, (b + 1) * blockSize)
        }
        val ecBlocks = Array(spec.numBlocks) { b ->
            rsEncode(dataBlocks[b], spec.ecCodewordsPerBlock)
        }

        val stream = ArrayList<Int>()
        for (i in 0 until blockSize) {
            for (b in 0 until spec.numBlocks) stream.add(dataBlocks[b][i])
        }
        for (i in 0 until spec.ecCodewordsPerBlock) {
            for (b in 0 until spec.numBlocks) stream.add(ecBlocks[b][i])
        }

        val size = spec.size
        val modules = BooleanArray(size * size)
        val isFunction = BooleanArray(size * size)

        fun setFunc(x: Int, y: Int, dark: Boolean) {
            if (x in 0 until size && y in 0 until size) {
                modules[y * size + x] = dark
                isFunction[y * size + x] = true
            }
        }

        fun drawFinder(cx: Int, cy: Int) {
            for (dy in -4..4) {
                for (dx in -4..4) {
                    val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                    val dark = dist != 2 && dist != 4
                    setFunc(cx + dx, cy + dy, dark)
                }
            }
        }

        drawFinder(3, 3)
        drawFinder(size - 4, 3)
        drawFinder(3, size - 4)

        // Timing patterns
        for (i in 8 until size - 8) {
            val dark = i % 2 == 0
            setFunc(i, 6, dark)
            setFunc(6, i, dark)
        }

        // Alignment patterns
        val centers = spec.alignmentCenters
        for (cy in centers) {
            for (cx in centers) {
                if ((cx == 6 && cy == 6) ||
                    (cx == 6 && cy == size - 7) ||
                    (cx == size - 7 && cy == 6)
                ) continue
                for (dy in -2..2) {
                    for (dx in -2..2) {
                        val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                        setFunc(cx + dx, cy + dy, dist != 1)
                    }
                }
            }
        }

        // Reserve format info & dark module
        for (i in 0..8) {
            if (i != 6) {
                setFunc(i, 8, false)
                setFunc(8, i, false)
            }
        }
        for (i in 0..7) {
            setFunc(size - 1 - i, 8, false)
            setFunc(8, size - 1 - i, false)
        }
        setFunc(8, size - 8, true)

        // Place data bits (upward/downward zigzag, skip column 6)
        var bitIndex = 0
        val totalStreamBits = stream.size * 8
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right--
            for (vert in 0 until size) {
                for (j in 0..1) {
                    val x = right - j
                    val upward = ((right + 1) and 2) == 0
                    val y = if (upward) size - 1 - vert else vert
                    if (!isFunction[y * size + x]) {
                        val dark = if (bitIndex < totalStreamBits) {
                            ((stream[bitIndex ushr 3] ushr (7 - (bitIndex and 7))) and 1) != 0
                        } else false
                        modules[y * size + x] = dark
                        bitIndex++
                    }
                }
            }
            right -= 2
        }

        // Apply mask pattern 0: (x + y) % 2 == 0 and write ECC-L format bits (01, mask 000)
        // Format info for ECC-L (01) + mask (000) = 0x77C4 (after BCH + XOR 0x5412)
        val formatBits = 0x77C4
        for (y in 0 until size) {
            for (x in 0 until size) {
                if (!isFunction[y * size + x] && (x + y) % 2 == 0) {
                    modules[y * size + x] = !modules[y * size + x]
                }
            }
        }

        fun getFmt(i: Int): Boolean = ((formatBits ushr i) and 1) != 0
        for (i in 0..5) modules[i * size + 8] = getFmt(i)
        modules[7 * size + 8] = getFmt(6)
        modules[8 * size + 8] = getFmt(7)
        modules[8 * size + 7] = getFmt(8)
        for (i in 9..14) modules[8 * size + (14 - i)] = getFmt(i)

        for (i in 0..7) modules[8 * size + (size - 1 - i)] = getFmt(i)
        for (i in 8..14) modules[(size - 15 + i) * size + 8] = getFmt(i)
        modules[(size - 8) * size + 8] = true

        return QrMatrix(size, modules)
    }
}
