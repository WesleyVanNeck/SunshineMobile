package dev.sunshinemobile

/*
 * Reed-Solomon erasure coding as used by Moonlight (nanors): GF(256) with polynomial 0x11D.
 * Any [data shard count] shards out of data + parity are enough to rebuild the rest.
 */
object Fec {
    private val mul = ByteArray(65536)
    private val inv = IntArray(256)

    init {
        val exp = IntArray(510)
        val log = IntArray(256)
        var v = 1
        for (i in 0 until 255) {
            exp[i] = v; exp[i + 255] = v; log[v] = i
            v = v shl 1
            if (v and 0x100 != 0) v = v xor 0x11D
        }
        for (a in 1..255) {
            inv[a] = exp[255 - log[a]]
            for (b in 1..255) mul[(a shl 8) or b] = exp[log[a] + log[b]].toByte()
        }
    }

    /* Matrix for video, one row per parity shard (data + parity must be at most 255). */
    fun matrix(data: Int, parity: Int) = Array(parity) { j -> IntArray(data) { i -> inv[(parity + i) xor j] } }

    /* NVIDIA's fixed matrix for audio: 4 data shards, 2 parity shards. */
    val AUDIO = arrayOf(intArrayOf(0x77, 0x40, 0x38, 0x0E), intArrayOf(0xC7, 0xA7, 0x0D, 0x6C))

    /* out[outOff...] = one row of the matrix applied to bytes [from, from + len) of the first data shards. */
    fun encode(row: IntArray, shards: Array<ByteArray>, from: Int, out: ByteArray, outOff: Int, len: Int) {
        java.util.Arrays.fill(out, outOff, outOff + len, 0)
        for (i in row.indices) {
            val s = shards[i]
            val m = row[i] shl 8
            for (k in 0 until len) {
                out[outOff + k] = (out[outOff + k].toInt() xor mul[m or (s[from + k].toInt() and 0xFF)].toInt()).toByte()
            }
        }
    }
}
