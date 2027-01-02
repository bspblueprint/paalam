package com.bspblueprint.paalam.core

/**
 * A QR code for a short address: up to 106 bytes, and readable with about 15% of it damaged (level M).
 * True in [cells] is a dark square. Whoever draws it must leave four empty squares around it.
 */
class QrCode private constructor(val size: Int) {
    val cells = Array(size) { BooleanArray(size) }
    /** Squares with a fixed job, which the data goes around. */
    private val fixed = Array(size) { BooleanArray(size) }

    private fun set(x: Int, y: Int, dark: Boolean) {
        cells[y][x] = dark
        fixed[y][x] = true
    }

    private fun drawFixed(version: Int) {
        for (i in 0 until size) {
            set(6, i, i % 2 == 0)
            set(i, 6, i % 2 == 0)
        }
        for ((cx, cy) in listOf(3 to 3, size - 4 to 3, 3 to size - 4)) {
            for (dy in -4..4) for (dx in -4..4) {
                val x = cx + dx
                val y = cy + dy
                if (x in 0 until size && y in 0 until size) set(x, y, maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)).let { it != 2 && it != 4 })
            }
        }
        // Sizes 2 to 6 have one small square near the corner without a big one.
        if (version > 1) for (dy in -2..2) for (dx in -2..2) set(size - 7 + dx, size - 7 + dy, maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) != 1)
        drawFormat(0)
    }

    private fun drawFormat(mask: Int) {
        // Level M is 00 in these bits.
        var rest = mask
        repeat(10) { rest = (rest shl 1) xor ((rest ushr 9) * 0x537) }
        val bits = ((mask shl 10) or rest) xor 0x5412
        fun bit(i: Int) = (bits ushr i) and 1 == 1
        for (i in 0..5) set(8, i, bit(i))
        set(8, 7, bit(6))
        set(8, 8, bit(7))
        set(7, 8, bit(8))
        for (i in 9..14) set(14 - i, 8, bit(i))
        for (i in 0..7) set(size - 1 - i, 8, bit(i))
        for (i in 8..14) set(8, size - 15 + i, bit(i))
        set(8, size - 8, true)
    }

    private fun drawData(data: ByteArray) {
        var i = 0
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right = 5
            for (step in 0 until size) for (j in 0..1) {
                val x = right - j
                val y = if ((right + 1) and 2 == 0) size - 1 - step else step
                if (!fixed[y][x] && i < data.size * 8) {
                    cells[y][x] = (data[i ushr 3].toInt() ushr (7 - (i and 7))) and 1 == 1
                    i++
                }
            }
            right -= 2
        }
    }

    private fun mask(m: Int) {
        for (y in 0 until size) for (x in 0 until size) {
            val flip = when (m) {
                0 -> (x + y) % 2 == 0
                1 -> y % 2 == 0
                2 -> x % 3 == 0
                3 -> (x + y) % 3 == 0
                4 -> (x / 3 + y / 2) % 2 == 0
                5 -> x * y % 2 + x * y % 3 == 0
                6 -> (x * y % 2 + x * y % 3) % 2 == 0
                else -> ((x + y) % 2 + x * y % 3) % 2 == 0
            }
            if (flip && !fixed[y][x]) cells[y][x] = !cells[y][x]
        }
    }

    /** How hard the pattern is for a camera: long runs, blocks, shapes like the corner squares, too much of one colour. */
    private fun penalty(): Int {
        var sum = 0
        val lines = (0 until size).map { y -> BooleanArray(size) { cells[y][it] } } + (0 until size).map { x -> BooleanArray(size) { cells[it][x] } }
        val corner = listOf(true, false, true, true, true, false, true)
        for (line in lines) {
            var run = 1
            for (i in 1..size) {
                if (i < size && line[i] == line[i - 1]) run++ else {
                    if (run >= 5) sum += run - 2
                    run = 1
                }
            }
            for (i in 0..size - 7) {
                if ((0..6).all { line[i + it] == corner[it] }) {
                    fun clear(from: Int) = (from until from + 4).all { it !in 0 until size || !line[it] }
                    if (clear(i - 4) || clear(i + 7)) sum += 40
                }
            }
        }
        for (y in 0 until size - 1) for (x in 0 until size - 1) {
            if (cells[y][x] == cells[y][x + 1] && cells[y][x] == cells[y + 1][x] && cells[y][x] == cells[y + 1][x + 1]) sum += 3
        }
        val dark = cells.sumOf { row -> row.count { it } } * 100 / (size * size)
        return sum + kotlin.math.abs(dark - 50) / 5 * 10
    }

    companion object {
        /** For sizes 1 to 6: blocks, data bytes in each, and check bytes in each. */
        private val BLOCKS = listOf(Triple(1, 16, 10), Triple(1, 28, 16), Triple(1, 44, 26), Triple(2, 32, 18), Triple(2, 43, 24), Triple(4, 27, 16))

        /** Null when [text] is too long. */
        fun of(text: String): QrCode? {
            val bytes = text.toByteArray(Charsets.UTF_8)
            val version = BLOCKS.indexOfFirst { (n, data, _) -> bytes.size + 2 <= n * data } + 1
            if (version == 0) return null
            val (blocks, perBlock, checks) = BLOCKS[version - 1]
            val code = QrCode(17 + 4 * version)
            code.drawFixed(version)
            code.drawData(mixed(packed(bytes, blocks * perBlock), blocks, perBlock, checks))
            val best = (0..7).minByOrNull { m ->
                code.mask(m)
                code.drawFormat(m)
                code.penalty().also { code.mask(m) }
            } ?: 0
            code.mask(best)
            code.drawFormat(best)
            return code
        }

        /** Four bits that say "bytes", eight for the length, the bytes, four that say "end", and filling. */
        private fun packed(bytes: ByteArray, room: Int): ByteArray {
            val out = ByteArray(room)
            val n = bytes.size
            out[0] = (0x40 or (n ushr 4)).toByte()
            out[1] = (n shl 4).toByte()
            bytes.forEachIndexed { i, b ->
                val v = b.toInt() and 0xff
                out[i + 1] = (out[i + 1].toInt() or (v ushr 4)).toByte()
                out[i + 2] = (v shl 4).toByte()
            }
            for (i in n + 2 until room) out[i] = (if ((i - n) % 2 == 0) 0xEC else 0x11).toByte()
            return out
        }

        private fun mixed(data: ByteArray, blocks: Int, perBlock: Int, checks: Int): ByteArray {
            val parts = (0 until blocks).map { data.copyOfRange(it * perBlock, (it + 1) * perBlock) }
            val ends = parts.map { checksOf(it, checks) }
            val out = ArrayList<Byte>()
            for (i in 0 until perBlock) parts.forEach { out += it[i] }
            for (i in 0 until checks) ends.forEach { out += it[i] }
            return out.toByteArray()
        }

        private fun times(a: Int, b: Int): Int {
            var z = 0
            for (i in 7 downTo 0) {
                z = (z shl 1) xor ((z ushr 7) * 0x11D)
                z = z xor (((b ushr i) and 1) * a)
            }
            return z
        }

        private fun checksOf(data: ByteArray, count: Int): ByteArray {
            val divisor = IntArray(count).also { it[count - 1] = 1 }
            var root = 1
            repeat(count) {
                for (j in 0 until count) {
                    divisor[j] = times(divisor[j], root)
                    if (j + 1 < count) divisor[j] = divisor[j] xor divisor[j + 1]
                }
                root = times(root, 2)
            }
            val rest = IntArray(count)
            for (b in data) {
                val factor = (b.toInt() and 0xff) xor rest[0]
                rest.copyInto(rest, 0, 1)
                rest[count - 1] = 0
                for (i in 0 until count) rest[i] = rest[i] xor times(divisor[i], factor)
            }
            return ByteArray(count) { rest[it].toByte() }
        }
    }
}
