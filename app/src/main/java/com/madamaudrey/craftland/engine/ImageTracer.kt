package com.madamaudrey.craftland.engine

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

object ImageTracer {
    fun traceBitmap(
        src: Bitmap,
        is3D: Boolean,
        budget: Int,
        scale: Float,
        removeBg: Boolean
    ): List<VoxelBlock> {
        val maxBlocks = max(20, (budget - 40) / 14)
        val targetCells = if (is3D) min(900, max(160, (maxBlocks * 0.7).toInt())) else min(1600, max(120, maxBlocks))
        val aspect = src.width.toFloat() / max(src.height, 1).toFloat()
        val cols = sqrt(targetCells * aspect).roundToInt().coerceIn(8, 48)
        val rows = (targetCells / max(cols, 1)).coerceIn(8, 48)

        val small = Bitmap.createScaledBitmap(src, cols, rows, true)
        val bgCol = small.getPixel(0, 0)
        val bgR = Color.red(bgCol); val bgG = Color.green(bgCol); val bgB = Color.blue(bgCol)

        val blocks = mutableListOf<VoxelBlock>()
        for (y in 0 until rows) {
            var x = 0
            while (x < cols) {
                val px = small.getPixel(x, y)
                val a = Color.alpha(px)
                val r = Color.red(px); val g = Color.green(px); val b = Color.blue(px)
                val isBg = a < 110 || (removeBg && abs(r - bgR) + abs(g - bgG) + abs(b - bgB) < 42)
                if (isBg) {
                    x++
                    continue
                }
                val qr = ((r / 24) * 24 + 12).coerceIn(0, 255)
                val qg = ((g / 24) * 24 + 12).coerceIn(0, 255)
                val qb = ((b / 24) * 24 + 12).coerceIn(0, 255)

                // Greedy horizontal merge of same-color adjacent pixels
                var run = 1
                while (x + run < cols) {
                    val npx = small.getPixel(x + run, y)
                    val na = Color.alpha(npx)
                    val nr = Color.red(npx); val ng = Color.green(npx); val nb = Color.blue(npx)
                    val nBg = na < 110 || (removeBg && abs(nr - bgR) + abs(ng - bgG) + abs(nb - bgB) < 42)
                    if (nBg) break
                    val nqr = ((nr / 24) * 24 + 12).coerceIn(0, 255)
                    val nqg = ((ng / 24) * 24 + 12).coerceIn(0, 255)
                    val nqb = ((nb / 24) * 24 + 12).coerceIn(0, 255)
                    if (nqr != qr || nqg != qg || nqb != qb) break
                    run++
                }

                val centerX = (x + run / 2f - cols / 2f) * scale
                if (is3D) {
                    val wy = (rows - 1 - y) * scale
                    blocks.add(VoxelBlock(centerX, wy, 0f, run * scale, scale, scale * 2.2f, qr, qg, qb))
                } else {
                    val wz = (y - rows / 2f) * scale
                    blocks.add(VoxelBlock(centerX, 0f, wz, run * scale, scale, scale, qr, qg, qb))
                }
                x += run
            }
        }
        return blocks.take(maxBlocks)
    }
}
