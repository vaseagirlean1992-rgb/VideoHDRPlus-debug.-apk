package com.example.media

import com.example.model.ColorizeStyle
import com.example.model.HealSpot
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin ARGB pixel-processing engine for:
 * 1) Automatic face skin blemish/blackhead removal + edge-preserving smoothing
 * 2) Interactive manual spot-healing brush
 * 3) Old photo despeckle + histogram contrast restoration
 * 4) Multi-zone B&W / vintage photo colorization
 */
object PhotoRestorationEngine {

    fun isMonochromeOrFaded(pixels: IntArray, width: Int, height: Int): Boolean {
        if (pixels.isEmpty() || width <= 0 || height <= 0) return false
        val step = max(1, pixels.size / 3000)
        var sumChroma = 0L
        var count = 0
        var sumRgDiff = 0L
        var sumGbDiff = 0L
        var i = 0
        while (i < pixels.size) {
            val c = pixels[i]
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            val mx = max(r, max(g, b))
            val mn = min(r, min(g, b))
            sumChroma += (mx - mn)
            sumRgDiff += abs(r - g)
            sumGbDiff += abs(g - b)
            count++
            i += step
        }
        if (count == 0) return false
        val meanChroma = sumChroma.toFloat() / count
        if (meanChroma < 11.5f) return true

        // Check for pure sepia/monochrome tint where R-G & G-B vary linearly with luma
        val meanRg = sumRgDiff.toFloat() / count
        val meanGb = sumGbDiff.toFloat() / count
        return meanChroma < 24f && (meanRg + meanGb) < 28f
    }

    fun applyOldPhotoRestore(
        pixels: IntArray,
        width: Int,
        height: Int,
        strength: Float
    ) {
        val s = strength.coerceIn(0f, 1f)
        if (s <= 0.01f || width < 4 || height < 4) return

        // 1. Dust & scratch impulse despeckle pass
        val copy = pixels.copyOf()
        val spikeThreshold = (38f - 18f * s).roundToInt()
        for (y in 1 until height - 1) {
            val row = y * width
            for (x in 1 until width - 1) {
                val idx = row + x
                val c = copy[idx]
                val a = (c ushr 24) and 0xFF
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                val luma = (r * 77 + g * 150 + b * 29) ushr 8

                val n1 = copy[idx - width]
                val n2 = copy[idx + width]
                val n3 = copy[idx - 1]
                val n4 = copy[idx + 1]

                val l1 = lumaOf(n1)
                val l2 = lumaOf(n2)
                val l3 = lumaOf(n3)
                val l4 = lumaOf(n4)
                val avgL = (l1 + l2 + l3 + l4) shr 2

                val neighborSpread = max(max(abs(l1 - avgL), abs(l2 - avgL)), max(abs(l3 - avgL), abs(l4 - avgL)))
                // Only heal isolated dust/scratches, never real structural edges
                if (abs(luma - avgL) > spikeThreshold && neighborSpread < spikeThreshold) {
                    val avgR = (redOf(n1) + redOf(n2) + redOf(n3) + redOf(n4)) shr 2
                    val avgG = (greenOf(n1) + greenOf(n2) + greenOf(n3) + greenOf(n4)) shr 2
                    val avgB = (blueOf(n1) + blueOf(n2) + blueOf(n3) + blueOf(n4)) shr 2
                    val blend = (0.55f + 0.45f * s)
                    val outR = (r + (avgR - r) * blend).roundToInt().coerceIn(0, 255)
                    val outG = (g + (avgG - g) * blend).roundToInt().coerceIn(0, 255)
                    val outB = (b + (avgB - b) * blend).roundToInt().coerceIn(0, 255)
                    pixels[idx] = (a shl 24) or (outR shl 16) or (outG shl 8) or outB
                }
            }
        }

        // 2. Histogram fade recovery (black/white point stretch + gentle S-curve)
        val hist = IntArray(256)
        val sampleStep = max(1, pixels.size / 12000)
        var totalSamples = 0
        var k = 0
        while (k < pixels.size) {
            hist[lumaOf(pixels[k]).coerceIn(0, 255)]++
            totalSamples++
            k += sampleStep
        }
        if (totalSamples < 16) return

        val lowTarget = (totalSamples * 0.015f).roundToInt()
        val highTarget = (totalSamples * 0.985f).roundToInt()
        var acc = 0
        var blackPt = 0
        var whitePt = 255
        for (bin in 0..255) {
            acc += hist[bin]
            if (acc <= lowTarget) blackPt = bin
            if (acc >= highTarget) {
                whitePt = bin
                break
            }
        }
        if (whitePt - blackPt < 24) return

        val span = (whitePt - blackPt).toFloat()
        val lut = IntArray(256)
        for (v in 0..255) {
            val stretched = ((v - blackPt).toFloat() / span).coerceIn(0f, 1f)
            // Gentle perceptual S-curve
            val sCurve = stretched * stretched * (3f - 2f * stretched)
            val target = (stretched * 0.70f + sCurve * 0.30f) * 255f
            val blended = v + (target - v) * (0.85f * s)
            lut[v] = blended.roundToInt().coerceIn(0, 255)
        }

        for (idx in pixels.indices) {
            val c = pixels[idx]
            val a = (c ushr 24) and 0xFF
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            val luma = (r * 77 + g * 150 + b * 29) ushr 8
            val mappedLuma = lut[luma.coerceIn(0, 255)]
            val scale = if (luma > 4) mappedLuma.toFloat() / luma.toFloat() else 1f
            val outR = (r * scale).roundToInt().coerceIn(0, 255)
            val outG = (g * scale).roundToInt().coerceIn(0, 255)
            val outB = (b * scale).roundToInt().coerceIn(0, 255)
            pixels[idx] = (a shl 24) or (outR shl 16) or (outG shl 8) or outB
        }
    }

    fun applyColorizeBw(
        pixels: IntArray,
        width: Int,
        height: Int,
        strength: Float,
        style: ColorizeStyle
    ) {
        val s = strength.coerceIn(0f, 1f)
        if (s <= 0.01f || width < 4 || height < 4) return

        val stride = width + 1
        val sumY = LongArray(stride * (height + 1))
        for (y in 0 until height) {
            var rowSum = 0L
            val rowOff = y * width
            val satPrev = y * stride
            val satCurr = (y + 1) * stride
            for (x in 0 until width) {
                val luma = lumaOf(pixels[rowOff + x])
                rowSum += luma
                sumY[satCurr + x + 1] = sumY[satPrev + x + 1] + rowSum
            }
        }

        val radius = max(4, min(width, height) / 60)
        val styleSat = when (style) {
            ColorizeStyle.NATURAL_PORTRAIT -> 1.0f
            ColorizeStyle.VINTAGE_WARM -> 1.12f
            ColorizeStyle.CINEMA_P3 -> 1.24f
        }

        for (y in 0 until height) {
            val ny = y.toFloat() / height.toFloat()
            val y0 = max(0, y - radius)
            val y1 = min(height - 1, y + radius)
            val rowOff = y * width

            for (x in 0 until width) {
                val nx = x.toFloat() / width.toFloat()
                val idx = rowOff + x
                val c = pixels[idx]
                val a = (c ushr 24) and 0xFF
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF

                val y255 = 0.299f * r + 0.587f * g + 0.114f * b
                val y01 = (y255 / 255f).coerceIn(0f, 1f)

                val x0 = max(0, x - radius)
                val x1 = min(width - 1, x + radius)
                val area = ((x1 - x0 + 1) * (y1 - y0 + 1)).toFloat()
                val boxSum = sumY[(y1 + 1) * stride + (x1 + 1)] -
                    sumY[y0 * stride + (x1 + 1)] -
                    sumY[(y1 + 1) * stride + x0] +
                    sumY[y0 * stride + x0]
                val localY01 = (boxSum.toFloat() / (area * 255f)).coerceIn(0f, 1f)
                val localDetail = abs(y01 - localY01)

                // Protect pure deep blacks and specular whites (eyes/teeth/clouds)
                val midtoneEnvelope = smoothStep(0.08f, 0.26f, y01) * (1f - smoothStep(0.84f, 0.97f, y01))

                // Zone 1: Central portrait / skin warmth
                val centerDist = ((nx - 0.5f) * (nx - 0.5f)) / 0.16f + ((ny - 0.42f) * (ny - 0.42f)) / 0.22f
                val centerWeight = exp(-centerDist)
                val skinLumaWeight = smoothStep(0.20f, 0.40f, y01) * (1f - smoothStep(0.75f, 0.90f, y01))
                val smoothness = (1f - (localDetail * 7f).coerceIn(0f, 0.70f))
                val portraitWeight = (0.35f + 0.65f * centerWeight) * skinLumaWeight * smoothness

                // Zone 2: Bright smooth upper background (Sky)
                val upperWeight = smoothStep(0.55f, 0.05f, ny)
                val skyWeight = upperWeight * smoothStep(0.55f, 0.80f, y01) * (1f - (localDetail * 9f).coerceIn(0f, 0.85f))

                // Zone 3: Textured background / foliage
                val foliageWeight = smoothStep(0.025f, 0.09f, localDetail) *
                    smoothStep(0.18f, 0.35f, y01) * (1f - smoothStep(0.58f, 0.78f, y01)) *
                    (1f - centerWeight * 0.72f) * smoothStep(0.12f, 0.45f, ny)

                // Zone 4: Lower frame clothing / shadows cool contrast
                val lowerWeight = smoothStep(0.54f, 0.88f, ny) * (1f - smoothStep(0.45f, 0.78f, y01))

                var cbOffset = portraitWeight * (-14f) +
                    skyWeight * 22f +
                    foliageWeight * (-11f) +
                    lowerWeight * 12f

                var crOffset = portraitWeight * 23f +
                    skyWeight * (-10f) +
                    foliageWeight * (-13f) +
                    lowerWeight * (-7f)

                if (style == ColorizeStyle.VINTAGE_WARM) {
                    crOffset += 5f * smoothStep(0.25f, 0.75f, y01)
                    cbOffset -= 4f * smoothStep(0.25f, 0.75f, y01)
                } else if (style == ColorizeStyle.CINEMA_P3) {
                    // Slight cool shadow split + warm skin highlights
                    cbOffset += 5f * (1f - smoothStep(0.15f, 0.45f, y01))
                }

                val weightSum = max(1f, portraitWeight + skyWeight + foliageWeight + lowerWeight)
                val cb = 128f + (cbOffset / weightSum) * styleSat * midtoneEnvelope
                val cr = 128f + (crOffset / weightSum) * styleSat * midtoneEnvelope

                val colorR = (y255 + 1.402f * (cr - 128f)).coerceIn(0f, 255f)
                val colorG = (y255 - 0.344136f * (cb - 128f) - 0.714136f * (cr - 128f)).coerceIn(0f, 255f)
                val colorB = (y255 + 1.772f * (cb - 128f)).coerceIn(0f, 255f)

                val outR = (r + (colorR - r) * s).roundToInt().coerceIn(0, 255)
                val outG = (g + (colorG - g) * s).roundToInt().coerceIn(0, 255)
                val outB = (b + (colorB - b) * s).roundToInt().coerceIn(0, 255)
                pixels[idx] = (a shl 24) or (outR shl 16) or (outG shl 8) or outB
            }
        }
    }

    fun applyAutoFaceClean(
        pixels: IntArray,
        width: Int,
        height: Int,
        cleanStrength: Float,
        smoothStrength: Float
    ) {
        val clean = cleanStrength.coerceIn(0f, 1f)
        val smooth = smoothStrength.coerceIn(0f, 1f)
        if ((clean <= 0.01f && smooth <= 0.01f) || width < 8 || height < 8) return

        val total = width * height
        val skinMask = FloatArray(total)
        val stride = width + 1
        val sumR = LongArray(stride * (height + 1))
        val sumG = LongArray(stride * (height + 1))
        val sumB = LongArray(stride * (height + 1))
        val sumSkin = LongArray(stride * (height + 1))

        for (y in 0 until height) {
            var rAcc = 0L
            var gAcc = 0L
            var bAcc = 0L
            var sAcc = 0L
            val rowOff = y * width
            val satPrev = y * stride
            val satCurr = (y + 1) * stride

            for (x in 0 until width) {
                val idx = rowOff + x
                val c = pixels[idx]
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF

                val prob = computeSkinProbability(r, g, b)
                skinMask[idx] = prob
                val wInt = (prob * 255f).roundToInt().toLong()

                rAcc += r * wInt
                gAcc += g * wInt
                bAcc += b * wInt
                sAcc += wInt

                sumR[satCurr + x + 1] = sumR[satPrev + x + 1] + rAcc
                sumG[satCurr + x + 1] = sumG[satPrev + x + 1] + gAcc
                sumB[satCurr + x + 1] = sumB[satPrev + x + 1] + bAcc
                sumSkin[satCurr + x + 1] = sumSkin[satPrev + x + 1] + sAcc
            }
        }

        if (clean > 0.01f) {
            val minDim = min(width, height)
            val innerR = max(2, minDim / 150)
            val outerR = max(innerR + 4, minDim / 44)
            val lumaThresh = 16f - 10f * clean // lower threshold as user raises strength
            val redThresh = 14f - 9f * clean
            val src = pixels.copyOf()

            for (y in 0 until height) {
                val oy0 = max(0, y - outerR)
                val oy1 = min(height - 1, y + outerR)
                val iy0 = max(0, y - innerR)
                val iy1 = min(height - 1, y + innerR)
                val rowOff = y * width

                for (x in 0 until width) {
                    val idx = rowOff + x
                    val c = src[idx]
                    val a = (c ushr 24) and 0xFF
                    val r = (c ushr 16) and 0xFF
                    val g = (c ushr 8) and 0xFF
                    val b = c and 0xFF
                    val pixelLuma = 0.299f * r + 0.587f * g + 0.114f * b

                    val ox0 = max(0, x - outerR)
                    val ox1 = min(width - 1, x + outerR)
                    val ix0 = max(0, x - innerR)
                    val ix1 = min(width - 1, x + innerR)

                    val outerArea = ((ox1 - ox0 + 1) * (oy1 - oy0 + 1))
                    val innerArea = ((ix1 - ix0 + 1) * (iy1 - iy0 + 1))
                    val ringArea = max(1, outerArea - innerArea)

                    val ringSkinSum = boxSum(sumSkin, stride, ox0, oy0, ox1, oy1) -
                        boxSum(sumSkin, stride, ix0, iy0, ix1, iy1)
                    val ringSkinDensity = ringSkinSum.toFloat() / (ringArea * 255f)

                    // Only treat isolated spots completely surrounded by clean skin
                    if (ringSkinDensity < 0.62f || ringSkinSum < 255L) continue

                    val ringR = (boxSum(sumR, stride, ox0, oy0, ox1, oy1) -
                        boxSum(sumR, stride, ix0, iy0, ix1, iy1)).toFloat() / ringSkinSum.toFloat()
                    val ringG = (boxSum(sumG, stride, ox0, oy0, ox1, oy1) -
                        boxSum(sumG, stride, ix0, iy0, ix1, iy1)).toFloat() / ringSkinSum.toFloat()
                    val ringB = (boxSum(sumB, stride, ox0, oy0, ox1, oy1) -
                        boxSum(sumB, stride, ix0, iy0, ix1, iy1)).toFloat() / ringSkinSum.toFloat()

                    val ringLuma = 0.299f * ringR + 0.587f * ringG + 0.114f * ringB
                    val dLuma = ringLuma - pixelLuma
                    val dRed = (r - g).toFloat() - (ringR - ringG)

                    // Guard very dark eyes/eyebrows/hair unless deeply embedded in bright skin
                    val isLikelyEyeOrHair = pixelLuma < 44f && ringSkinDensity < 0.86f
                    if (isLikelyEyeOrHair) continue

                    val lumaScore = ((dLuma - lumaThresh) / 22f).coerceIn(0f, 1f)
                    val redScore = ((dRed - redThresh) / 20f).coerceIn(0f, 1f)
                    val blemishScore = max(lumaScore, redScore)
                    if (blemishScore <= 0.02f) continue

                    // Preserve subtle natural skin micro-grain so healed skin blends naturally
                    val microNoise = (((x * 37 + y * 91) and 7) - 3) * 0.7f
                    val blend = (blemishScore * (0.65f + 0.35f * clean)).coerceIn(0f, 1f)
                    val targetR = (ringR + microNoise).coerceIn(0f, 255f)
                    val targetG = (ringG + microNoise).coerceIn(0f, 255f)
                    val targetB = (ringB + microNoise).coerceIn(0f, 255f)

                    val outR = (r + (targetR - r) * blend).roundToInt().coerceIn(0, 255)
                    val outG = (g + (targetG - g) * blend).roundToInt().coerceIn(0, 255)
                    val outB = (b + (targetB - b) * blend).roundToInt().coerceIn(0, 255)
                    pixels[idx] = (a shl 24) or (outR shl 16) or (outG shl 8) or outB
                }
            }
        }

        if (smooth > 0.02f) {
            applyEdgePreservingSkinSmooth(pixels, skinMask, width, height, smooth)
        }
    }

    fun applyManualSpotHeals(
        pixels: IntArray,
        width: Int,
        height: Int,
        spots: List<HealSpot>
    ) {
        if (spots.isEmpty() || width < 4 || height < 4) return
        val minDim = min(width, height).toFloat()

        for (spot in spots) {
            val cx = (spot.normX.coerceIn(0f, 1f) * width)
            val cy = (spot.normY.coerceIn(0f, 1f) * height)
            val radius = (spot.radiusNorm.coerceIn(0.01f, 0.12f) * minDim).coerceIn(4f, 96f)

            // Sample clean annular ring around the spot
            val sampleCount = 24
            val ringSamplesR = IntArray(sampleCount)
            val ringSamplesG = IntArray(sampleCount)
            val ringSamplesB = IntArray(sampleCount)
            val ringSamplesL = IntArray(sampleCount)
            var validCount = 0

            for (i in 0 until sampleCount) {
                val angle = (2.0 * PI * i) / sampleCount
                val sr = radius * 1.45f
                val sx = (cx + cos(angle) * sr).roundToInt().coerceIn(0, width - 1)
                val sy = (cy + sin(angle) * sr).roundToInt().coerceIn(0, height - 1)
                val c = pixels[sy * width + sx]
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                ringSamplesR[validCount] = r
                ringSamplesG[validCount] = g
                ringSamplesB[validCount] = b
                ringSamplesL[validCount] = (r * 77 + g * 150 + b * 29) ushr 8
                validCount++
            }
            if (validCount == 0) continue

            // Find median luminance of the ring to reject dark hair/eyebrow outliers
            val sortedL = ringSamplesL.copyOf(validCount).apply { sort() }
            val medianL = sortedL[validCount / 2]

            var sumR = 0f
            var sumG = 0f
            var sumB = 0f
            var cleanCount = 0
            for (i in 0 until validCount) {
                if (abs(ringSamplesL[i] - medianL) <= 32) {
                    sumR += ringSamplesR[i]
                    sumG += ringSamplesG[i]
                    sumB += ringSamplesB[i]
                    cleanCount++
                }
            }
            if (cleanCount == 0) {
                for (i in 0 until validCount) {
                    sumR += ringSamplesR[i]
                    sumG += ringSamplesG[i]
                    sumB += ringSamplesB[i]
                    cleanCount++
                }
            }
            val avgRingR = sumR / cleanCount
            val avgRingG = sumG / cleanCount
            val avgRingB = sumB / cleanCount

            val minX = max(0, (cx - radius).toInt())
            val maxX = min(width - 1, (cx + radius).toInt())
            val minY = max(0, (cy - radius).toInt())
            val maxY = min(height - 1, (cy + radius).toInt())

            for (y in minY..maxY) {
                val dy = y - cy
                val rowOff = y * width
                for (x in minX..maxX) {
                    val dx = x - cx
                    val dist = sqrt(dx * dx + dy * dy)
                    if (dist >= radius) continue

                    val t = (dist / radius).coerceIn(0f, 1f)
                    // Smooth cosine feathering at outer border
                    val weight = if (t < 0.50f) {
                        1f
                    } else {
                        0.5f * (1f + cos(PI * ((t - 0.50f) / 0.50f)).toFloat())
                    }

                    // Sample radial boundary point on same ray to preserve natural lighting gradient
                    val invDist = if (dist > 0.5f) 1f / dist else 0f
                    val edgeR = radius * 1.35f
                    val bx = (cx + dx * invDist * edgeR).roundToInt().coerceIn(0, width - 1)
                    val by = (cy + dy * invDist * edgeR).roundToInt().coerceIn(0, height - 1)
                    val bc = pixels[by * width + bx]
                    val br = ((bc ushr 16) and 0xFF).toFloat()
                    val bg = ((bc ushr 8) and 0xFF).toFloat()
                    val bb = (bc and 0xFF).toFloat()

                    val targetR = avgRingR * 0.65f + br * 0.35f
                    val targetG = avgRingG * 0.65f + bg * 0.35f
                    val targetB = avgRingB * 0.65f + bb * 0.35f

                    val idx = rowOff + x
                    val orig = pixels[idx]
                    val a = (orig ushr 24) and 0xFF
                    val orR = (orig ushr 16) and 0xFF
                    val orG = (orig ushr 8) and 0xFF
                    val orB = orig and 0xFF

                    val outR = (orR + (targetR - orR) * weight).roundToInt().coerceIn(0, 255)
                    val outG = (orG + (targetG - orG) * weight).roundToInt().coerceIn(0, 255)
                    val outB = (orB + (targetB - orB) * weight).roundToInt().coerceIn(0, 255)
                    pixels[idx] = (a shl 24) or (outR shl 16) or (outG shl 8) or outB
                }
            }
        }
    }

    private fun applyEdgePreservingSkinSmooth(
        pixels: IntArray,
        skinMask: FloatArray,
        width: Int,
        height: Int,
        smooth: Float
    ) {
        val copy = pixels.copyOf()
        val radius = max(1, min(width, height) / 240)
        val colorSigmaSq = 28f * 28f * 2f

        for (y in radius until height - radius) {
            val rowOff = y * width
            for (x in radius until width - radius) {
                val idx = rowOff + x
                val skinW = skinMask[idx]
                if (skinW < 0.35f) continue

                val c = copy[idx]
                val a = (c ushr 24) and 0xFF
                val r0 = (c ushr 16) and 0xFF
                val g0 = (c ushr 8) and 0xFF
                val b0 = c and 0xFF

                var wSum = 1f
                var rAcc = r0.toFloat()
                var gAcc = g0.toFloat()
                var bAcc = b0.toFloat()

                for (dy in -radius..radius) {
                    val nRow = (y + dy) * width
                    for (dx in -radius..radius) {
                        if (dx == 0 && dy == 0) continue
                        val nc = copy[nRow + (x + dx)]
                        val nr = (nc ushr 16) and 0xFF
                        val ng = (nc ushr 8) and 0xFF
                        val nb = nc and 0xFF
                        val dr = nr - r0
                        val dg = ng - g0
                        val db = nb - b0
                        val diffSq = (dr * dr + dg * dg + db * db).toFloat()
                        val w = exp(-diffSq / colorSigmaSq)
                        rAcc += nr * w
                        gAcc += ng * w
                        bAcc += nb * w
                        wSum += w
                    }
                }

                val filtR = rAcc / wSum
                val filtG = gAcc / wSum
                val filtB = bAcc / wSum
                val alpha = (smooth * 0.85f * skinW).coerceIn(0f, 0.9f)
                val outR = (r0 + (filtR - r0) * alpha).roundToInt().coerceIn(0, 255)
                val outG = (g0 + (filtG - g0) * alpha).roundToInt().coerceIn(0, 255)
                val outB = (b0 + (filtB - b0) * alpha).roundToInt().coerceIn(0, 255)
                pixels[idx] = (a shl 24) or (outR shl 16) or (outG shl 8) or outB
            }
        }
    }

    private fun computeSkinProbability(r: Int, g: Int, b: Int): Float {
        val y = 0.299f * r + 0.587f * g + 0.114f * b
        if (y < 38f) return 0f
        val cb = 128f - 0.168736f * r - 0.331264f * g + 0.5f * b
        val cr = 128f + 0.5f * r - 0.418688f * g - 0.081312f * b
        if (cb < 74f || cb > 134f || cr < 130f || cr > 184f) return 0f
        val cbWeight = 1f - (abs(cb - 103f) / 31f).coerceIn(0f, 1f)
        val crWeight = 1f - (abs(cr - 154f) / 30f).coerceIn(0f, 1f)
        return (cbWeight * crWeight * 1.4f).coerceIn(0f, 1f)
    }

    private fun boxSum(sat: LongArray, stride: Int, x0: Int, y0: Int, x1: Int, y1: Int): Long {
        return sat[(y1 + 1) * stride + (x1 + 1)] -
            sat[y0 * stride + (x1 + 1)] -
            sat[(y1 + 1) * stride + x0] +
            sat[y0 * stride + x0]
    }

    private fun smoothStep(edge0: Float, edge1: Float, x: Float): Float {
        if (edge0 == edge1) return if (x >= edge1) 1f else 0f
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun lumaOf(c: Int): Int {
        val r = (c ushr 16) and 0xFF
        val g = (c ushr 8) and 0xFF
        val b = c and 0xFF
        return (r * 77 + g * 150 + b * 29) ushr 8
    }

    private fun redOf(c: Int): Int = (c ushr 16) and 0xFF
    private fun greenOf(c: Int): Int = (c ushr 8) and 0xFF
    private fun blueOf(c: Int): Int = c and 0xFF
}
