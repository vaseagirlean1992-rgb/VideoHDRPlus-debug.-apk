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

data class ProtectedEllipse(
    val normCenterX: Float,
    val normCenterY: Float,
    val normRadiusX: Float,
    val normRadiusY: Float
) {
    fun containsPixel(x: Int, y: Int, width: Int, height: Int): Boolean {
        if (normRadiusX <= 0f || normRadiusY <= 0f || width <= 0 || height <= 0) return false
        val nx = x.toFloat() / width.toFloat()
        val ny = y.toFloat() / height.toFloat()
        val dx = (nx - normCenterX) / normRadiusX
        val dy = (ny - normCenterY) / normRadiusY
        return (dx * dx + dy * dy) <= 1.0f
    }
}

/**
 * Memory-lean ARGB pixel-processing engine for:
 * 1) Automatic face skin blemish/blackhead/red-spot removal + edge-preserving smoothing
 * 2) Interactive manual spot-healing brush
 * 3) Old photo despeckle + histogram contrast restoration
 * 4) Natural multi-zone B&W / vintage photo colorization
 */
object PhotoRestorationEngine {

    fun isMonochromeOrFaded(pixels: IntArray, width: Int, height: Int): Boolean {
        if (pixels.isEmpty() || width <= 0 || height <= 0) return false
        val step = max(1, pixels.size / 3000)
        var sumChroma = 0L
        var count = 0
        var i = 0
        while (i < pixels.size) {
            val c = pixels[i]
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            val mx = max(r, max(g, b))
            val mn = min(r, min(g, b))
            sumChroma += (mx - mn)
            count++
            i += step
        }
        if (count == 0) return false
        val meanChroma = sumChroma.toFloat() / count
        return meanChroma < 8.5f
    }

    fun applyOldPhotoRestore(
        pixels: IntArray,
        width: Int,
        height: Int,
        strength: Float
    ) {
        val s = strength.coerceIn(0f, 1f)
        if (s <= 0.01f || width < 4 || height < 4) return

        // 1. Streaming 3-row impulse despeckle (dust & scratch removal) using tiny row buffers
        val rowPrev = IntArray(width)
        val rowCurr = IntArray(width)
        val rowNext = IntArray(width)
        val spikeThreshold = (38f - 18f * s).roundToInt()

        System.arraycopy(pixels, 0, rowPrev, 0, width)
        System.arraycopy(pixels, width, rowCurr, 0, width)

        for (y in 1 until height - 1) {
            val nextOff = (y + 1) * width
            System.arraycopy(pixels, nextOff, rowNext, 0, width)
            val currOff = y * width

            for (x in 1 until width - 1) {
                val c = rowCurr[x]
                val a = (c ushr 24) and 0xFF
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                val luma = (r * 77 + g * 150 + b * 29) ushr 8

                val n1 = rowPrev[x]
                val n2 = rowNext[x]
                val n3 = rowCurr[x - 1]
                val n4 = rowCurr[x + 1]

                val l1 = lumaOf(n1)
                val l2 = lumaOf(n2)
                val l3 = lumaOf(n3)
                val l4 = lumaOf(n4)
                val avgL = (l1 + l2 + l3 + l4) shr 2

                val neighborSpread = max(max(abs(l1 - avgL), abs(l2 - avgL)), max(abs(l3 - avgL), abs(l4 - avgL)))
                if (abs(luma - avgL) > spikeThreshold && neighborSpread < spikeThreshold) {
                    val avgR = (redOf(n1) + redOf(n2) + redOf(n3) + redOf(n4)) shr 2
                    val avgG = (greenOf(n1) + greenOf(n2) + greenOf(n3) + greenOf(n4)) shr 2
                    val avgB = (blueOf(n1) + blueOf(n2) + blueOf(n3) + blueOf(n4)) shr 2
                    val blend = 0.55f + 0.45f * s
                    val outR = (r + (avgR - r) * blend).roundToInt().coerceIn(0, 255)
                    val outG = (g + (avgG - g) * blend).roundToInt().coerceIn(0, 255)
                    val outB = (b + (avgB - b) * blend).roundToInt().coerceIn(0, 255)
                    pixels[currOff + x] = (a shl 24) or (outR shl 16) or (outG shl 8) or outB
                }
            }

            System.arraycopy(rowCurr, 0, rowPrev, 0, width)
            System.arraycopy(rowNext, 0, rowCurr, 0, width)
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
            val sCurve = stretched * stretched * (3f - 2f * stretched)
            val target = (stretched * 0.75f + sCurve * 0.25f) * 255f
            val blended = v + (target - v) * (0.80f * s)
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

        // Single IntArray for local luminance blur (separable box blur, low RAM)
        val radius = max(4, min(width, height) / 60)
        val localLuma = computeLumaBoxBlur(pixels, width, height, radius)

        val styleSat = when (style) {
            ColorizeStyle.NATURAL_PORTRAIT -> 0.86f
            ColorizeStyle.VINTAGE_WARM -> 0.96f
            ColorizeStyle.CINEMA_P3 -> 1.05f
        }

        for (y in 0 until height) {
            val ny = y.toFloat() / height.toFloat()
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
                val localY01 = (localLuma[idx] / 255f).coerceIn(0f, 1f)
                val localDetail = abs(y01 - localY01)

                val midtoneEnvelope = smoothStep(0.08f, 0.26f, y01) * (1f - smoothStep(0.84f, 0.97f, y01))

                val centerDist = ((nx - 0.5f) * (nx - 0.5f)) / 0.16f + ((ny - 0.42f) * (ny - 0.42f)) / 0.22f
                val centerWeight = exp(-centerDist)
                val skinLumaWeight = smoothStep(0.22f, 0.42f, y01) * (1f - smoothStep(0.75f, 0.90f, y01))
                val smoothness = 1f - (localDetail * 7f).coerceIn(0f, 0.70f)
                val portraitWeight = (0.30f + 0.70f * centerWeight) * skinLumaWeight * smoothness

                val upperWeight = smoothStep(0.55f, 0.05f, ny)
                val skyWeight = upperWeight * smoothStep(0.55f, 0.80f, y01) * (1f - (localDetail * 9f).coerceIn(0f, 0.85f))

                val foliageWeight = smoothStep(0.025f, 0.09f, localDetail) *
                    smoothStep(0.18f, 0.35f, y01) * (1f - smoothStep(0.58f, 0.78f, y01)) *
                    (1f - centerWeight * 0.75f) * smoothStep(0.12f, 0.45f, ny)

                val lowerWeight = smoothStep(0.54f, 0.88f, ny) * (1f - smoothStep(0.45f, 0.78f, y01))

                var cbOffset = portraitWeight * (-10f) +
                    skyWeight * 18f +
                    foliageWeight * (-9f) +
                    lowerWeight * 10f

                var crOffset = portraitWeight * 16f +
                    skyWeight * (-8f) +
                    foliageWeight * (-10f) +
                    lowerWeight * (-5f)

                if (style == ColorizeStyle.VINTAGE_WARM) {
                    crOffset += 4f * smoothStep(0.25f, 0.75f, y01)
                    cbOffset -= 3f * smoothStep(0.25f, 0.75f, y01)
                } else if (style == ColorizeStyle.CINEMA_P3) {
                    cbOffset += 4f * (1f - smoothStep(0.15f, 0.45f, y01))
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
        smoothStrength: Float,
        protectedZones: List<ProtectedEllipse> = emptyList()
    ) {
        val clean = cleanStrength.coerceIn(0f, 1f)
        val smooth = smoothStrength.coerceIn(0f, 1f)
        if ((clean <= 0.01f && smooth <= 0.01f) || width < 8 || height < 8) return

        // Tight spot-scale reference radius (keeps eyes, eyebrows, nostrils, and mouth untouched)
        val minDim = min(width, height)
        val refRadius = (minDim / 135).coerceIn(4, 11)

        if (clean > 0.01f) {
            val blurredRef = computeSeparableColorBoxBlur(pixels, width, height, refRadius)
            val lumaThresh = 12f - 7.5f * clean
            val redThresh = 10f - 6.5f * clean
            val ringSampleRadius = (refRadius * 1.15f).roundToInt().coerceIn(5, 13)

            for (y in 2 until height - 2) {
                val rowOff = y * width
                for (x in 2 until width - 2) {
                    if (isInProtectedZone(x, y, width, height, protectedZones)) continue

                    val idx = rowOff + x
                    val c = pixels[idx]
                    val a = (c ushr 24) and 0xFF
                    val r = (c ushr 16) and 0xFF
                    val g = (c ushr 8) and 0xFF
                    val b = c and 0xFF
                    val pixelLuma = 0.299f * r + 0.587f * g + 0.114f * b

                    // Cool/neutral dark pixels belong to iris, pupils, eyelashes, or eyebrows—never heal them
                    if (r - b < 10 && pixelLuma < 145f) continue

                    val refC = blurredRef[idx]
                    val refR = (refC ushr 16) and 0xFF
                    val refG = (refC ushr 8) and 0xFF
                    val refB = refC and 0xFF

                    // Verify surrounding neighborhood is genuinely skin-toned (protects hair, clothes, eyes)
                    if (!isSkinTone(refR, refG, refB)) continue

                    val refLuma = 0.299f * refR + 0.587f * refG + 0.114f * refB
                    if (pixelLuma < 44f && refLuma < 115f) continue

                    val dLuma = refLuma - pixelLuma
                    val dRed = (r - g).toFloat() - (refR - refG).toFloat()

                    val lumaScore = ((dLuma - lumaThresh) / 16f).coerceIn(0f, 1f)
                    val redScore = ((dRed - redThresh) / 14f).coerceIn(0f, 1f)
                    val blemishScore = max(lumaScore, redScore)
                    if (blemishScore <= 0.02f) continue

                    // Sample 8 tight ring pixels: isolated spots have uniform skin all around,
                    // whereas eyes/eyebrows/lips have sclera, cool iris, or horizontal/vertical dark edges
                    var cleanR = 0f
                    var cleanG = 0f
                    var cleanB = 0f
                    var cleanVotes = 0
                    var eyeLikeNeighbor = false
                    var rightClean = true
                    var leftClean = true
                    var bottomClean = true
                    var topClean = true

                    for (dir in 0 until 8) {
                        val sx = (x + RING_DX[dir] * ringSampleRadius).roundToInt().coerceIn(0, width - 1)
                        val sy = (y + RING_DY[dir] * ringSampleRadius).roundToInt().coerceIn(0, height - 1)
                        val nc = pixels[sy * width + sx]
                        val nr = (nc ushr 16) and 0xFF
                        val ng = (nc ushr 8) and 0xFF
                        val nb = nc and 0xFF
                        val nLuma = 0.299f * nr + 0.587f * ng + 0.114f * nb

                        val isScleraWhite = nr > 185 && ng > 185 && nb > 180 && (nr - nb) < 16
                        val isCoolEyeOrShadow = (nb > nr - 6 && nLuma < 160f) || nLuma < 60f
                        if (isScleraWhite || isCoolEyeOrShadow) {
                            eyeLikeNeighbor = true
                            break
                        }

                        val isCleanSkin = isSkinTone(nr, ng, nb) && nLuma >= refLuma - 14f &&
                            ((nr - ng) <= (refR - refG) + 9)
                        if (isCleanSkin) {
                            cleanR += nr
                            cleanG += ng
                            cleanB += nb
                            cleanVotes++
                        } else {
                            when (dir) {
                                0 -> rightClean = false
                                2 -> bottomClean = false
                                4 -> leftClean = false
                                6 -> topClean = false
                            }
                        }
                    }

                    // Reject eye regions, horizontal slits (eyes/eyebrows/mouth), vertical ridges, or non-isolated areas
                    if (eyeLikeNeighbor || (!leftClean && !rightClean) || (!topClean && !bottomClean) || cleanVotes < 6) {
                        continue
                    }

                    val ringAvgR = cleanR / cleanVotes
                    val ringAvgG = cleanG / cleanVotes
                    val ringAvgB = cleanB / cleanVotes
                    val targetBaseR = ringAvgR * 0.72f + refR * 0.28f
                    val targetBaseG = ringAvgG * 0.72f + refG * 0.28f
                    val targetBaseB = ringAvgB * 0.72f + refB * 0.28f

                    val microNoise = (((x * 37 + y * 91) and 7) - 3) * 0.65f
                    val blend = (blemishScore * (0.82f + 0.18f * clean)).coerceIn(0f, 1f)
                    val targetR = (targetBaseR + microNoise).coerceIn(0f, 255f)
                    val targetG = (targetBaseG + microNoise).coerceIn(0f, 255f)
                    val targetB = (targetBaseB + microNoise).coerceIn(0f, 255f)

                    val outR = (r + (targetR - r) * blend).roundToInt().coerceIn(0, 255)
                    val outG = (g + (targetG - g) * blend).roundToInt().coerceIn(0, 255)
                    val outB = (b + (targetB - b) * blend).roundToInt().coerceIn(0, 255)
                    pixels[idx] = (a shl 24) or (outR shl 16) or (outG shl 8) or outB
                }
            }
        }

        if (smooth > 0.02f) {
            applyEdgePreservingSkinSmooth(pixels, width, height, smooth, protectedZones)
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
            val cx = spot.normX.coerceIn(0f, 1f) * width
            val cy = spot.normY.coerceIn(0f, 1f) * height
            val radius = (spot.radiusNorm.coerceIn(0.01f, 0.12f) * minDim).coerceIn(4f, 96f)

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
                    val weight = if (t < 0.50f) {
                        1f
                    } else {
                        0.5f * (1f + cos(PI * ((t - 0.50f) / 0.50f)).toFloat())
                    }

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
        width: Int,
        height: Int,
        smooth: Float,
        protectedZones: List<ProtectedEllipse> = emptyList()
    ) {
        val radius = max(1, min(width, height) / 360).coerceAtMost(3)
        val colorSigmaSq = 28f * 28f * 2f
        // Keep only (2*radius + 1) row buffers instead of cloning the full image!
        val ringHeight = radius * 2 + 1
        val rowBuf = Array(ringHeight) { IntArray(width) }
        for (ry in 0 until min(ringHeight, height)) {
            System.arraycopy(pixels, ry * width, rowBuf[ry], 0, width)
        }

        for (y in radius until height - radius) {
            if (y + radius < height) {
                val targetSlot = (y + radius) % ringHeight
                System.arraycopy(pixels, (y + radius) * width, rowBuf[targetSlot], 0, width)
            }
            val centerRow = rowBuf[y % ringHeight]
            val outOff = y * width

            for (x in radius until width - radius) {
                if (isInProtectedZone(x, y, width, height, protectedZones)) continue

                val c = centerRow[x]
                val a = (c ushr 24) and 0xFF
                val r0 = (c ushr 16) and 0xFF
                val g0 = (c ushr 8) and 0xFF
                val b0 = c and 0xFF

                if (!isSkinTone(r0, g0, b0) || (r0 - b0 < 10 && lumaOf(c) < 145)) continue

                var wSum = 1f
                var rAcc = r0.toFloat()
                var gAcc = g0.toFloat()
                var bAcc = b0.toFloat()

                for (dy in -radius..radius) {
                    val nRow = rowBuf[(y + dy) % ringHeight]
                    for (dx in -radius..radius) {
                        if (dx == 0 && dy == 0) continue
                        val nc = nRow[x + dx]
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
                val alpha = (smooth * 0.78f).coerceIn(0f, 0.85f)
                val outR = (r0 + (filtR - r0) * alpha).roundToInt().coerceIn(0, 255)
                val outG = (g0 + (filtG - g0) * alpha).roundToInt().coerceIn(0, 255)
                val outB = (b0 + (filtB - b0) * alpha).roundToInt().coerceIn(0, 255)
                pixels[outOff + x] = (a shl 24) or (outR shl 16) or (outG shl 8) or outB
            }
        }
    }

    /**
     * Separable sliding-window box blur producing packed RGB IntArray in O(W*H)
     * with only ONE full-frame IntArray allocation.
     */
    private fun computeSeparableColorBoxBlur(
        pixels: IntArray,
        width: Int,
        height: Int,
        radius: Int
    ): IntArray {
        val temp = IntArray(width * height)
        val out = IntArray(width * height)

        // Horizontal pass
        for (y in 0 until height) {
            val rowOff = y * width
            var rSum = 0
            var gSum = 0
            var bSum = 0
            val win = radius * 2 + 1
            for (k in -radius..radius) {
                val sx = k.coerceIn(0, width - 1)
                val c = pixels[rowOff + sx]
                rSum += (c ushr 16) and 0xFF
                gSum += (c ushr 8) and 0xFF
                bSum += c and 0xFF
            }
            for (x in 0 until width) {
                temp[rowOff + x] = ((rSum / win) shl 16) or ((gSum / win) shl 8) or (bSum / win)
                val leftX = (x - radius).coerceIn(0, width - 1)
                val rightX = (x + radius + 1).coerceIn(0, width - 1)
                val cl = pixels[rowOff + leftX]
                val cr = pixels[rowOff + rightX]
                rSum += ((cr ushr 16) and 0xFF) - ((cl ushr 16) and 0xFF)
                gSum += ((cr ushr 8) and 0xFF) - ((cl ushr 8) and 0xFF)
                bSum += (cr and 0xFF) - (cl and 0xFF)
            }
        }

        // Vertical pass
        val win = radius * 2 + 1
        for (x in 0 until width) {
            var rSum = 0
            var gSum = 0
            var bSum = 0
            for (k in -radius..radius) {
                val sy = k.coerceIn(0, height - 1)
                val c = temp[sy * width + x]
                rSum += (c ushr 16) and 0xFF
                gSum += (c ushr 8) and 0xFF
                bSum += c and 0xFF
            }
            for (y in 0 until height) {
                out[y * width + x] = ((rSum / win) shl 16) or ((gSum / win) shl 8) or (bSum / win)
                val topY = (y - radius).coerceIn(0, height - 1)
                val botY = (y + radius + 1).coerceIn(0, height - 1)
                val ct = temp[topY * width + x]
                val cb = temp[botY * width + x]
                rSum += ((cb ushr 16) and 0xFF) - ((ct ushr 16) and 0xFF)
                gSum += ((cb ushr 8) and 0xFF) - ((ct ushr 8) and 0xFF)
                bSum += (cb and 0xFF) - (ct and 0xFF)
            }
        }
        return out
    }

    private fun computeLumaBoxBlur(
        pixels: IntArray,
        width: Int,
        height: Int,
        radius: Int
    ): IntArray {
        val temp = IntArray(width * height)
        val out = IntArray(width * height)
        val win = radius * 2 + 1

        for (y in 0 until height) {
            val rowOff = y * width
            var sum = 0
            for (k in -radius..radius) {
                sum += lumaOf(pixels[rowOff + k.coerceIn(0, width - 1)])
            }
            for (x in 0 until width) {
                temp[rowOff + x] = sum / win
                val cl = lumaOf(pixels[rowOff + (x - radius).coerceIn(0, width - 1)])
                val cr = lumaOf(pixels[rowOff + (x + radius + 1).coerceIn(0, width - 1)])
                sum += cr - cl
            }
        }
        for (x in 0 until width) {
            var sum = 0
            for (k in -radius..radius) {
                sum += temp[k.coerceIn(0, height - 1) * width + x]
            }
            for (y in 0 until height) {
                out[y * width + x] = sum / win
                val ct = temp[(y - radius).coerceIn(0, height - 1) * width + x]
                val cb = temp[(y + radius + 1).coerceIn(0, height - 1) * width + x]
                sum += cb - ct
            }
        }
        return out
    }

    private fun isInProtectedZone(
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        zones: List<ProtectedEllipse>
    ): Boolean {
        for (i in zones.indices) {
            if (zones[i].containsPixel(x, y, width, height)) return true
        }
        return false
    }

    private fun isSkinTone(r: Int, g: Int, b: Int): Boolean {
        val y = 0.299f * r + 0.587f * g + 0.114f * b
        if (y < 42f) return false
        val cb = 128f - 0.168736f * r - 0.331264f * g + 0.5f * b
        val cr = 128f + 0.5f * r - 0.418688f * g - 0.081312f * b
        return cb in 74f..135f && cr in 129f..184f && r >= g - 2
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

    private val RING_DX = floatArrayOf(1f, 0.707f, 0f, -0.707f, -1f, -0.707f, 0f, 0.707f)
    private val RING_DY = floatArrayOf(0f, 0.707f, 1f, 0.707f, 0f, -0.707f, -1f, -0.707f)
}
