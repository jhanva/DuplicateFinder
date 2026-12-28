package com.duplicatefinder.util.hash

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.core.graphics.scale
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.cos
import kotlin.math.sqrt

@Singleton
class PerceptualHashCalculator @Inject constructor(
    @ApplicationContext private val context: Context
) {
    suspend fun calculate(uri: Uri): String? = withContext(Dispatchers.Default) {
        try {
            val bitmap = loadScaledBitmap(uri) ?: return@withContext null
            calculateHash(bitmap).also { bitmap.recycle() }
        } catch (e: Exception) {
            null
        }
    }

    private fun loadScaledBitmap(uri: Uri): Bitmap? {
        val options = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }

        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, options)
        }

        val sampleSize = calculateSampleSize(options.outWidth, options.outHeight)

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }

        return context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOptions)?.let { bitmap ->
                bitmap.scale(HASH_SIZE, HASH_SIZE).also {
                    if (it != bitmap) bitmap.recycle()
                }
            }
        }
    }

    private fun calculateSampleSize(width: Int, height: Int): Int {
        var sampleSize = 1
        val targetSize = HASH_SIZE * 4

        while (width / sampleSize > targetSize && height / sampleSize > targetSize) {
            sampleSize *= 2
        }

        return sampleSize
    }

    private fun calculateHash(bitmap: Bitmap): String {
        val grayscale = toGrayscale(bitmap)
        val dct = applyDCT(grayscale)
        val average = calculateAverage(dct)

        return buildString {
            for (y in 0 until LOW_FREQ_SIZE) {
                for (x in 0 until LOW_FREQ_SIZE) {
                    if (!(x == 0 && y == 0)) {
                        append(if (dct[y][x] > average) '1' else '0')
                    }
                }
            }
        }
    }

    private fun toGrayscale(bitmap: Bitmap): Array<DoubleArray> {
        // Read all pixels in one call; per-pixel getPixel() would be HASH_SIZE^2
        // JNI round-trips per image (~1k × every image in the library).
        val pixels = IntArray(HASH_SIZE * HASH_SIZE)
        bitmap.getPixels(pixels, 0, HASH_SIZE, 0, 0, HASH_SIZE, HASH_SIZE)

        val result = Array(HASH_SIZE) { DoubleArray(HASH_SIZE) }
        var index = 0
        for (y in 0 until HASH_SIZE) {
            for (x in 0 until HASH_SIZE) {
                val pixel = pixels[index++]
                val r = Color.red(pixel)
                val g = Color.green(pixel)
                val b = Color.blue(pixel)
                result[y][x] = 0.299 * r + 0.587 * g + 0.114 * b
            }
        }

        return result
    }

    private fun applyDCT(input: Array<DoubleArray>): Array<DoubleArray> {
        val size = input.size
        val result = Array(size) { DoubleArray(size) }
        val temp = Array(size) { DoubleArray(size) }
        val coefficient = sqrt(2.0 / size)
        val cosTable = COS_TABLE

        for (u in 0 until size) {
            for (j in 0 until size) {
                var sum = 0.0
                for (i in 0 until size) {
                    sum += input[i][j] * cosTable[u][i]
                }
                temp[u][j] = sum
            }
        }

        for (u in 0 until size) {
            val cu = if (u == 0) 1.0 / sqrt(2.0) else 1.0
            for (v in 0 until size) {
                val cv = if (v == 0) 1.0 / sqrt(2.0) else 1.0

                var sum = 0.0
                for (j in 0 until size) {
                    sum += temp[u][j] * cosTable[v][j]
                }

                result[u][v] = coefficient * coefficient * cu * cv * sum
            }
        }

        return result
    }

    private fun calculateAverage(dct: Array<DoubleArray>): Double {
        var sum = 0.0
        var count = 0

        for (y in 0 until LOW_FREQ_SIZE) {
            for (x in 0 until LOW_FREQ_SIZE) {
                if (!(x == 0 && y == 0)) {
                    sum += dct[y][x]
                    count++
                }
            }
        }

        return sum / count
    }

    companion object {
        private const val HASH_SIZE = 32
        private const val LOW_FREQ_SIZE = 8
        const val HASH_BITS = LOW_FREQ_SIZE * LOW_FREQ_SIZE - 1
        private val PI_OVER_2N = Math.PI / (2 * HASH_SIZE)
        private val COS_TABLE: Array<DoubleArray> by lazy {
            Array(HASH_SIZE) { u ->
                DoubleArray(HASH_SIZE) { i ->
                    cos((2 * i + 1) * u * PI_OVER_2N)
                }
            }
        }

        fun hammingDistance(hash1: String, hash2: String): Int {
            if (hash1.length != hash2.length) return Int.MAX_VALUE

            return hash1.zip(hash2).count { (a, b) -> a != b }
        }

        fun hammingDistance(hash1: Long, hash2: Long): Int {
            return java.lang.Long.bitCount(hash1 xor hash2)
        }

        fun similarity(hash1: String, hash2: String): Float {
            if (hash1.isEmpty() || hash2.isEmpty()) return 0f
            if (hash1.length != hash2.length) return 0f

            val distance = hammingDistance(hash1, hash2)
            return 1f - (distance.toFloat() / hash1.length)
        }

        fun similarity(hash1: Long, hash2: Long, bitCount: Int): Float {
            if (bitCount <= 0) return 0f
            val distance = hammingDistance(hash1, hash2)
            return 1f - (distance.toFloat() / bitCount)
        }

        fun toLong(hash: String): Long? {
            if (hash.isEmpty() || hash.length > 63) return null

            var value = 0L
            for (ch in hash) {
                value = value shl 1
                when (ch) {
                    '1' -> value = value or 1L
                    '0' -> Unit
                    else -> return null
                }
            }
            return value
        }
    }
}
