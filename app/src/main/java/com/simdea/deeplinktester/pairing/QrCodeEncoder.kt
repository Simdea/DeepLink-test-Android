package com.simdea.deeplinktester.pairing

/**
 * Pure-Kotlin QR Code (ISO/IEC 18004, Model 2, Byte mode, Error Correction Level M,
 * Versions 1–6) matrix encoder used to render scannable LAN pairing QR codes without
 * pulling an extra dependency.
 */
data class QrCodeMatrix(
    val size: Int,
    private val modules: BooleanArray
) {
    fun isDark(row: Int, col: Int): Boolean = modules[row * size + col]

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is QrCodeMatrix) return false
        return size == other.size && modules.contentEquals(other.modules)
    }

    override fun hashCode(): Int = 31 * size + modules.contentHashCode()
}

object QrCodeEncoder {

    private data class VersionSpec(
        val version: Int,
        val size: Int,
        val totalDataCodewords: Int,
        val ecCodewordsPerBlock: Int,
        val blockCount: Int,
        val alignmentCenters: IntArray
    )

    // ISO/IEC 18004 Table 9 — Error Correction Level M (Versions 1..6)
    private val versionsM = listOf(
        VersionSpec(1, 21, 16, 10, 1, intArrayOf()),
        VersionSpec(2, 25, 28, 16, 1, intArrayOf(6, 18)),
        VersionSpec(3, 29, 44, 26, 1, intArrayOf(6, 22)),
        VersionSpec(4, 33, 64, 18, 2, intArrayOf(6, 26)),
        VersionSpec(5, 37, 86, 24, 2, intArrayOf(6, 30)),
        VersionSpec(6, 41, 108, 16, 4, intArrayOf(6, 34))
    )

    private val gfExp = IntArray(512)
    private val gfLog = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            gfExp[i] = x
            gfLog[x] = i
            x = x shl 1
            if ((x and 0x100) != 0) {
                x = x xor 0x11D
            }
        }
        for (i in 255 until 512) {
            gfExp[i] = gfExp[i - 255]
        }
    }

    fun encode(text: String): QrCodeMatrix {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val spec = versionsM.firstOrNull { spec ->
            // 4 bits mode + 8 bits byte count + 8*N payload bits <= totalDataCodewords * 8
            12 + bytes.size * 8 <= spec.totalDataCodewords * 8
        } ?: throw IllegalArgumentException("Payload too long for QR versions 1..6 (${bytes.size} bytes)")

        val dataCodewords = encodeDataCodewords(bytes, spec.totalDataCodewords)
        val interleaved = buildInterleavedCodewords(dataCodewords, spec)

        var bestMatrix: BooleanArray? = null
        var bestPenalty = Int.MAX_VALUE

        for (mask in 0 until 8) {
            val size = spec.size
            val modules = BooleanArray(size * size)
            val isFunction = BooleanArray(size * size)

            placeFunctionPatterns(spec, modules, isFunction)
            placeCodewords(interleaved, size, modules, isFunction)
            applyMask(mask, size, modules, isFunction)
            placeFormatInfo(mask, size, modules)

            val penalty = computePenalty(size, modules)
            if (penalty < bestPenalty) {
                bestPenalty = penalty
                bestMatrix = modules
            }
        }

        return QrCodeMatrix(spec.size, bestMatrix!!)
    }

    private fun encodeDataCodewords(bytes: ByteArray, totalDataCodewords: Int): IntArray {
        val bits = ArrayList<Int>(totalDataCodewords * 8)
        fun appendBits(value: Int, count: Int) {
            for (i in count - 1 downTo 0) {
                bits.add((value ushr i) and 1)
            }
        }

        // Byte mode = 0100
        appendBits(0b0100, 4)
        // Character count indicator (8 bits for versions 1..9 in byte mode)
        appendBits(bytes.size, 8)
        for (b in bytes) {
            appendBits(b.toInt() and 0xFF, 8)
        }

        val capacityBits = totalDataCodewords * 8
        val terminatorBits = minOf(4, capacityBits - bits.size)
        appendBits(0, terminatorBits)
        while (bits.size % 8 != 0) {
            bits.add(0)
        }

        val codewords = IntArray(totalDataCodewords)
        val byteCount = bits.size / 8
        for (i in 0 until byteCount) {
            var value = 0
            for (bit in 0 until 8) {
                value = (value shl 1) or bits[i * 8 + bit]
            }
            codewords[i] = value
        }

        var padIndex = byteCount
        var useEcPad = true
        while (padIndex < totalDataCodewords) {
            codewords[padIndex++] = if (useEcPad) 0xEC else 0x11
            useEcPad = !useEcPad
        }
        return codewords
    }

    private fun buildInterleavedCodewords(dataCodewords: IntArray, spec: VersionSpec): IntArray {
        val blockCount = spec.blockCount
        val dataPerBlock = spec.totalDataCodewords / blockCount
        val ecLen = spec.ecCodewordsPerBlock
        val generator = reedSolomonGenerator(ecLen)

        val dataBlocks = Array(blockCount) { b ->
            dataCodewords.copyOfRange(b * dataPerBlock, (b + 1) * dataPerBlock)
        }
        val ecBlocks = Array(blockCount) { b ->
            reedSolomonRemainder(dataBlocks[b], generator, ecLen)
        }

        val result = IntArray(spec.totalDataCodewords + blockCount * ecLen)
        var outIdx = 0
        for (i in 0 until dataPerBlock) {
            for (b in 0 until blockCount) {
                result[outIdx++] = dataBlocks[b][i]
            }
        }
        for (i in 0 until ecLen) {
            for (b in 0 until blockCount) {
                result[outIdx++] = ecBlocks[b][i]
            }
        }
        return result
    }

    private fun reedSolomonGenerator(degree: Int): IntArray {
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

    private fun reedSolomonRemainder(data: IntArray, generator: IntArray, ecLen: Int): IntArray {
        val rem = IntArray(ecLen)
        for (b in data) {
            val factor = b xor rem[0]
            System.arraycopy(rem, 1, rem, 0, ecLen - 1)
            rem[ecLen - 1] = 0
            for (j in 0 until ecLen) {
                rem[j] = rem[j] xor gfMul(generator[j + 1], factor)
            }
        }
        return rem
    }

    private fun gfMul(a: Int, b: Int): Int {
        if (a == 0 || b == 0) return 0
        return gfExp[gfLog[a] + gfLog[b]]
    }

    private fun placeFunctionPatterns(spec: VersionSpec, modules: BooleanArray, isFunction: BooleanArray) {
        val size = spec.size
        fun setFn(r: Int, c: Int, dark: Boolean) {
            if (r in 0 until size && c in 0 until size) {
                modules[r * size + c] = dark
                isFunction[r * size + c] = true
            }
        }

        fun drawFinder(top: Int, left: Int) {
            for (dr in -1..7) {
                for (dc in -1..7) {
                    val r = top + dr
                    val c = left + dc
                    if (r !in 0 until size || c !in 0 until size) continue
                    val dist = maxOf(kotlin.math.abs(dr - 3), kotlin.math.abs(dc - 3))
                    val dark = dist == 0 || dist == 1 || dist == 3
                    setFn(r, c, dark)
                }
            }
        }

        drawFinder(0, 0)
        drawFinder(0, size - 7)
        drawFinder(size - 7, 0)

        // Alignment patterns
        val centers = spec.alignmentCenters
        for (rCenter in centers) {
            for (cCenter in centers) {
                if ((rCenter == 6 && cCenter == 6) ||
                    (rCenter == 6 && cCenter == size - 7) ||
                    (rCenter == size - 7 && cCenter == 6)
                ) {
                    continue
                }
                for (dr in -2..2) {
                    for (dc in -2..2) {
                        val dist = maxOf(kotlin.math.abs(dr), kotlin.math.abs(dc))
                        setFn(rCenter + dr, cCenter + dc, dist != 1)
                    }
                }
            }
        }

        // Timing patterns
        for (i in 8 until size - 8) {
            val dark = (i % 2) == 0
            setFn(6, i, dark)
            setFn(i, 6, dark)
        }

        // Dark module
        setFn(size - 8, 8, true)

        // Reserve format info cells (values filled later)
        for (i in 0..8) {
            if (i != 6) {
                setFn(8, i, false)
                setFn(i, 8, false)
            }
        }
        for (i in size - 8 until size) {
            setFn(8, i, false)
            setFn(i, 8, false)
        }
    }

    private fun placeCodewords(
        codewords: IntArray,
        size: Int,
        modules: BooleanArray,
        isFunction: BooleanArray
    ) {
        var bitIdx = 0
        val totalBits = codewords.size * 8
        var rightCol = size - 1
        while (rightCol >= 1) {
            if (rightCol == 6) rightCol--
            val upward = ((size - 1 - rightCol) / 2) % 2 == 0
            for (step in 0 until size) {
                val r = if (upward) size - 1 - step else step
                for (offset in 0..1) {
                    val c = rightCol - offset
                    if (!isFunction[r * size + c]) {
                        val dark = if (bitIdx < totalBits) {
                            val cw = codewords[bitIdx ushr 3]
                            ((cw ushr (7 - (bitIdx and 7))) and 1) != 0
                        } else {
                            false
                        }
                        modules[r * size + c] = dark
                        bitIdx++
                    }
                }
            }
            rightCol -= 2
        }
    }

    private fun applyMask(
        mask: Int,
        size: Int,
        modules: BooleanArray,
        isFunction: BooleanArray
    ) {
        for (r in 0 until size) {
            for (c in 0 until size) {
                if (isFunction[r * size + c]) continue
                val invert = when (mask) {
                    0 -> (r + c) % 2 == 0
                    1 -> r % 2 == 0
                    2 -> c % 3 == 0
                    3 -> (r + c) % 3 == 0
                    4 -> ((r / 2) + (c / 3)) % 2 == 0
                    5 -> (r * c) % 2 + (r * c) % 3 == 0
                    6 -> ((r * c) % 2 + (r * c) % 3) % 2 == 0
                    7 -> ((r + c) % 2 + (r * c) % 3) % 2 == 0
                    else -> false
                }
                if (invert) {
                    modules[r * size + c] = !modules[r * size + c]
                }
            }
        }
    }

    private fun placeFormatInfo(mask: Int, size: Int, modules: BooleanArray) {
        // Error correction level M = 0b00
        val data = mask and 0b111
        var rem = data shl 10
        for (i in 14 downTo 10) {
            if ((rem and (1 shl i)) != 0) {
                rem = rem xor (0x537 shl (i - 10))
            }
        }
        val bits = ((data shl 10) or rem) xor 0x5412

        // Around top-left finder
        for (i in 0..5) modules[8 * size + i] = ((bits ushr i) and 1) != 0
        modules[8 * size + 7] = ((bits ushr 6) and 1) != 0
        modules[8 * size + 8] = ((bits ushr 7) and 1) != 0
        modules[7 * size + 8] = ((bits ushr 8) and 1) != 0
        for (i in 9..14) modules[(14 - i) * size + 8] = ((bits ushr i) and 1) != 0

        // Bottom-left and top-right
        for (i in 0..7) modules[(size - 1 - i) * size + 8] = ((bits ushr i) and 1) != 0
        for (i in 8..14) modules[8 * size + (size - 15 + i)] = ((bits ushr i) and 1) != 0
    }

    private fun computePenalty(size: Int, modules: BooleanArray): Int {
        var penalty = 0

        // Rule 1: 5+ consecutive same-color modules in rows/cols
        for (r in 0 until size) {
            var runColor = modules[r * size]
            var runLen = 1
            for (c in 1 until size) {
                val color = modules[r * size + c]
                if (color == runColor) {
                    runLen++
                } else {
                    if (runLen >= 5) penalty += 3 + (runLen - 5)
                    runColor = color
                    runLen = 1
                }
            }
            if (runLen >= 5) penalty += 3 + (runLen - 5)
        }
        for (c in 0 until size) {
            var runColor = modules[c]
            var runLen = 1
            for (r in 1 until size) {
                val color = modules[r * size + c]
                if (color == runColor) {
                    runLen++
                } else {
                    if (runLen >= 5) penalty += 3 + (runLen - 5)
                    runColor = color
                    runLen = 1
                }
            }
            if (runLen >= 5) penalty += 3 + (runLen - 5)
        }

        // Rule 2: 2x2 blocks of same color
        for (r in 0 until size - 1) {
            for (c in 0 until size - 1) {
                val color = modules[r * size + c]
                if (color == modules[r * size + c + 1] &&
                    color == modules[(r + 1) * size + c] &&
                    color == modules[(r + 1) * size + c + 1]
                ) {
                    penalty += 3
                }
            }
        }

        // Rule 4: Balance of dark modules
        var darkCount = 0
        for (m in modules) {
            if (m) darkCount++
        }
        val total = modules.size
        val percent = (darkCount * 100) / total
        val k = kotlin.math.abs(percent - 50) / 5
        penalty += k * 10

        return penalty
    }
}
