package com.example.media

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Gainmap
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RadialGradient
import android.graphics.Shader
import android.media.FaceDetector
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.R
import com.example.model.PhotoEditState
import com.example.model.PhotoExportFormat
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object PhotoProcessor {

    suspend fun createDemoPhotoUri(context: Context): Uri = withContext(Dispatchers.IO) {
        val file = File(context.cacheDir, "VideoHDRPlus_Demo_Photo.jpg")
        val bmp = BitmapFactory.decodeResource(context.resources, R.drawable.img_demo_hdr_scene_1796504288532)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.JPEG, 96, out)
        }
        bmp.recycle()
        Uri.fromFile(file)
    }

    suspend fun loadPreviewBitmap(
        context: Context,
        uri: Uri,
        maxEdge: Int = 1800
    ): Pair<Bitmap, Boolean>? = withContext(Dispatchers.IO) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val w = info.size.width
                    val h = info.size.height
                    val longest = max(w, h)
                    if (longest > maxEdge && longest > 0) {
                        val scale = maxEdge.toFloat() / longest.toFloat()
                        decoder.setTargetSize(
                            (w * scale).roundToInt().coerceAtLeast(1),
                            (h * scale).roundToInt().coerceAtLeast(1)
                        )
                    }
                }
                val hasGainmap = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && decoded.hasGainmap()
                val argb = ensureArgb8888(decoded, preserveGainmap = true)
                argb to hasGainmap
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, bounds)
                }
                val sample = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxEdge)
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val bmp = context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, opts)
                } ?: return@runCatching null
                ensureArgb8888(bmp, preserveGainmap = false) to false
            }
        }.getOrNull()
    }

    private fun ensureArgb8888(bitmap: Bitmap, preserveGainmap: Boolean): Bitmap {
        if (bitmap.config == Bitmap.Config.ARGB_8888) return bitmap
        val copy = bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return bitmap
        if (preserveGainmap && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && bitmap.hasGainmap()) {
            runCatching { copy.gainmap = bitmap.gainmap }
        }
        bitmap.recycle()
        return copy
    }

    fun detectMonochromeBitmap(bitmap: Bitmap): Boolean {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return false
        val safeBmp = if (bitmap.config == Bitmap.Config.ARGB_8888) bitmap else {
            bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return false
        }
        return try {
            val pixels = IntArray(w * h)
            safeBmp.getPixels(pixels, 0, w, 0, 0, w, h)
            PhotoRestorationEngine.isMonochromeOrFaded(pixels, w, h)
        } catch (_: Throwable) {
            false
        } finally {
            if (safeBmp !== bitmap) safeBmp.recycle()
        }
    }

    suspend fun renderRestoredPreviewBitmap(
        source: Bitmap,
        state: PhotoEditState,
        maxPreviewEdge: Int = 1080
    ): Bitmap = withContext(Dispatchers.Default) {
        val needsPixelPass = state.oldPhotoRestoreStrength > 0.01f ||
            state.colorizeStrength > 0.01f ||
            state.skinCleanStrength > 0.01f ||
            state.skinSmoothStrength > 0.01f ||
            state.healSpots.isNotEmpty()

        if (!needsPixelPass) return@withContext source

        val longest = max(source.width, source.height).coerceAtLeast(1)
        val working = if (longest > maxPreviewEdge) {
            val scale = maxPreviewEdge.toFloat() / longest.toFloat()
            Bitmap.createScaledBitmap(
                source,
                (source.width * scale).roundToInt().coerceAtLeast(1),
                (source.height * scale).roundToInt().coerceAtLeast(1),
                true
            )
        } else {
            source.copy(Bitmap.Config.ARGB_8888, true)
        }

        val mutable = if (working.isMutable && working.config == Bitmap.Config.ARGB_8888) {
            working
        } else {
            val copy = working.copy(Bitmap.Config.ARGB_8888, true)
            if (working !== source) working.recycle()
            copy
        }

        applyPixelRestorationInPlace(mutable, state)
        mutable
    }

    private fun applyPixelRestorationInPlace(bitmap: Bitmap, state: PhotoEditState) {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 4 || h < 4) return
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        if (state.oldPhotoRestoreStrength > 0.01f) {
            PhotoRestorationEngine.applyOldPhotoRestore(pixels, w, h, state.oldPhotoRestoreStrength)
        }
        if (state.colorizeStrength > 0.01f) {
            PhotoRestorationEngine.applyColorizeBw(
                pixels = pixels,
                width = w,
                height = h,
                strength = state.colorizeStrength,
                style = state.colorizeStyle
            )
        }
        if (state.skinCleanStrength > 0.01f || state.skinSmoothStrength > 0.01f) {
            val protectedZones = detectProtectedFaceZones(bitmap)
            PhotoRestorationEngine.applyAutoFaceClean(
                pixels = pixels,
                width = w,
                height = h,
                cleanStrength = state.skinCleanStrength,
                smoothStrength = state.skinSmoothStrength,
                protectedZones = protectedZones
            )
        }
        if (state.healSpots.isNotEmpty()) {
            PhotoRestorationEngine.applyManualSpotHeals(pixels, w, h, state.healSpots)
        }

        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    }

    @Suppress("DEPRECATION")
    private fun detectProtectedFaceZones(bitmap: Bitmap): List<ProtectedEllipse> = runCatching {
        val longest = max(bitmap.width, bitmap.height).coerceAtLeast(1)
        val scale = (420f / longest.toFloat()).coerceAtMost(1f)
        val targetW = ((bitmap.width * scale).roundToInt() and 1.inv()).coerceAtLeast(8)
        val targetH = (bitmap.height * scale).roundToInt().coerceAtLeast(8)

        val scaled = Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
        val rgb565 = if (scaled.config == Bitmap.Config.RGB_565) {
            scaled
        } else {
            val copy = scaled.copy(Bitmap.Config.RGB_565, false)
            if (scaled !== bitmap) scaled.recycle()
            copy
        } ?: return@runCatching emptyList()

        try {
            val maxFaces = 4
            val faces = arrayOfNulls<FaceDetector.Face>(maxFaces)
            val detector = FaceDetector(rgb565.width, rgb565.height, maxFaces)
            val count = detector.findFaces(rgb565, faces)
            if (count <= 0) return@runCatching emptyList()

            val zones = ArrayList<ProtectedEllipse>(count * 4)
            val fw = rgb565.width.toFloat()
            val fh = rgb565.height.toFloat()
            val mid = PointF()
            for (i in 0 until count) {
                val face = faces[i] ?: continue
                if (face.confidence() < 0.25f) continue
                face.getMidPoint(mid)
                val d = face.eyesDistance()
                if (d <= 2f) continue

                // Left eye + eyebrow
                zones += ProtectedEllipse(
                    normCenterX = (mid.x - 0.48f * d) / fw,
                    normCenterY = (mid.y - 0.06f * d) / fh,
                    normRadiusX = (0.36f * d) / fw,
                    normRadiusY = (0.32f * d) / fh
                )
                // Right eye + eyebrow
                zones += ProtectedEllipse(
                    normCenterX = (mid.x + 0.48f * d) / fw,
                    normCenterY = (mid.y - 0.06f * d) / fh,
                    normRadiusX = (0.36f * d) / fw,
                    normRadiusY = (0.32f * d) / fh
                )
                // Nose bridge & nostrils
                zones += ProtectedEllipse(
                    normCenterX = mid.x / fw,
                    normCenterY = (mid.y + 0.56f * d) / fh,
                    normRadiusX = (0.28f * d) / fw,
                    normRadiusY = (0.24f * d) / fh
                )
                // Mouth & lips
                zones += ProtectedEllipse(
                    normCenterX = mid.x / fw,
                    normCenterY = (mid.y + 1.02f * d) / fh,
                    normRadiusX = (0.48f * d) / fw,
                    normRadiusY = (0.30f * d) / fh
                )
            }
            zones
        } finally {
            if (rgb565 !== bitmap) rgb565.recycle()
        }
    }.getOrDefault(emptyList())

    fun buildColorMatrix(state: PhotoEditState): ColorMatrix {
        val matrix = ColorMatrix()

        // LUT + user contrast & exposure
        val contrast = (state.contrast + state.lutPreset.contrastOffset).coerceIn(0.4f, 2.2f)
        val translate = (-0.5f * contrast + 0.5f) * 255f
        val exposureShift = (state.exposure + state.lutPreset.brightnessOffset) * 140f +
            ((state.hdrGainBoost - 0.05f).coerceAtLeast(0f) * 6f)

        val contrastExposure = ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, translate + exposureShift,
                0f, contrast, 0f, 0f, translate + exposureShift,
                0f, 0f, contrast, 0f, translate + exposureShift,
                0f, 0f, 0f, 1f, 0f
            )
        )
        matrix.postConcat(contrastExposure)

        // Saturation
        val lutSatScale = ((100f + state.lutPreset.saturationOffset) / 100f).coerceIn(0f, 2f)
        val totalSat = (state.saturation * lutSatScale).coerceIn(0f, 2.2f)
        val satMatrix = ColorMatrix().apply { setSaturation(totalSat) }
        matrix.postConcat(satMatrix)

        // Warmth, Tint, and LUT RGB scale
        val rScale = (state.lutPreset.redScale * (1f + state.warmth * 0.16f)).coerceIn(0.4f, 1.8f)
        val gScale = (state.lutPreset.greenScale * (1f - state.tint * 0.14f)).coerceIn(0.4f, 1.8f)
        val bScale = (state.lutPreset.blueScale * (1f - state.warmth * 0.16f)).coerceIn(0.4f, 1.8f)
        val balanceMatrix = ColorMatrix(
            floatArrayOf(
                rScale, 0f, 0f, 0f, 0f,
                0f, gScale, 0f, 0f, 0f,
                0f, 0f, bScale, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )
        )
        matrix.postConcat(balanceMatrix)

        return matrix
    }

    suspend fun exportPhotoToGallery(
        context: Context,
        state: PhotoEditState,
        onProgress: (Int, String) -> Unit
    ): Result<Pair<Uri, String>> = withContext(Dispatchers.IO) {
        val sourceUri = state.sourceUri
            ?: return@withContext Result.failure(IllegalArgumentException("Nicio fotografie selectată."))

        var working: Bitmap? = null
        var outputBitmap: Bitmap? = null
        var safeGainmapCopy: Bitmap? = null
        var gainmapMaxRatio: FloatArray? = null
        var gainmapDisplayRatio = 2.0f

        try {
            onProgress(15, "Decodare imagine sursă & profil culoare...")

            val hasRestoration = state.oldPhotoRestoreStrength > 0.01f ||
                state.colorizeStrength > 0.01f ||
                state.skinCleanStrength > 0.01f ||
                state.skinSmoothStrength > 0.01f ||
                state.healSpots.isNotEmpty()

            val targetMaxEdge = state.resolutionPreset.maxEdgePx ?: 3840
            // Decode at <= 2048px when pixel restoration runs to prevent OOM, then upscale cleanly to 4K
            val decodeMaxEdge = if (hasRestoration) minOf(targetMaxEdge, 2048) else minOf(targetMaxEdge, 3840)

            val loaded = loadPreviewBitmap(context, sourceUri, maxEdge = decodeMaxEdge)
                ?: return@withContext Result.failure(IllegalStateException("Format imagine nesuportat sau corupt."))

            var currentWorking: Bitmap = loaded.first
            working = currentWorking

            // Safely copy Gainmap metadata before any bitmap recycling
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                state.exportFormat == PhotoExportFormat.ULTRA_HDR_JPEG &&
                currentWorking.hasGainmap()
            ) {
                runCatching {
                    val gm = currentWorking.gainmap
                    if (gm != null) {
                        safeGainmapCopy = gm.gainmapContents.copy(gm.gainmapContents.config ?: Bitmap.Config.ARGB_8888, false)
                        gainmapMaxRatio = gm.ratioMax.copyOf()
                        gainmapDisplayRatio = gm.displayRatioForFullHdr
                    }
                }
            }

            if (hasRestoration) {
                onProgress(28, "Curățare ten, restaurare & colorizare...")
                val mutable = if (currentWorking.isMutable && currentWorking.config == Bitmap.Config.ARGB_8888) {
                    currentWorking
                } else {
                    val copy = currentWorking.copy(Bitmap.Config.ARGB_8888, true)
                    currentWorking.recycle()
                    copy
                }
                currentWorking = mutable
                working = currentWorking
                applyPixelRestorationInPlace(mutable, state)
            }

            onProgress(45, "Aplicare transformări 4K & profil culoare...")

            // Rotate & flip
            if (state.rotationDegrees != 0 || state.flipHorizontal) {
                val m = Matrix()
                if (state.flipHorizontal) m.postScale(-1f, 1f)
                if (state.rotationDegrees != 0) m.postRotate(state.rotationDegrees.toFloat())
                val transformed = Bitmap.createBitmap(
                    currentWorking,
                    0,
                    0,
                    currentWorking.width,
                    currentWorking.height,
                    m,
                    true
                )
                if (transformed !== currentWorking) {
                    currentWorking.recycle()
                    currentWorking = transformed
                    working = currentWorking
                }
            }

            // Aspect crop
            val targetAspect = state.aspectPreset.ratio
            if (targetAspect != null) {
                val cropped = cropBitmapToAspect(currentWorking, targetAspect)
                if (cropped !== currentWorking) {
                    currentWorking.recycle()
                    currentWorking = cropped
                    working = currentWorking
                }
            }

            // Upscale to 4K UHD target if requested
            val targetEdge = state.resolutionPreset.maxEdgePx
            if (targetEdge != null) {
                val safeEdge = targetEdge.coerceAtMost(3840)
                val currentMax = max(currentWorking.width, currentWorking.height)
                if (currentMax != safeEdge && currentMax > 0) {
                    val scale = safeEdge.toFloat() / currentMax.toFloat()
                    val scaled = Bitmap.createScaledBitmap(
                        currentWorking,
                        (currentWorking.width * scale).roundToInt().coerceAtLeast(1),
                        (currentWorking.height * scale).roundToInt().coerceAtLeast(1),
                        true
                    )
                    if (scaled !== currentWorking) {
                        currentWorking.recycle()
                        currentWorking = scaled
                        working = currentWorking
                    }
                }
            }

            onProgress(65, "Randare HDR & vinietare...")

            val outBmp = Bitmap.createBitmap(
                currentWorking.width,
                currentWorking.height,
                Bitmap.Config.ARGB_8888
            )
            outputBitmap = outBmp
            val canvas = Canvas(outBmp)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                colorFilter = ColorMatrixColorFilter(buildColorMatrix(state))
            }
            canvas.drawBitmap(currentWorking, 0f, 0f, paint)
            currentWorking.recycle()
            working = null

            if (state.vignette > 0.01f) {
                val cx = outBmp.width / 2f
                val cy = outBmp.height / 2f
                val radius = max(cx, cy) * 1.15f
                val vignettePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = RadialGradient(
                        cx,
                        cy,
                        radius,
                        intArrayOf(0x00000000, ((state.vignette * 195).roundToInt().coerceIn(0, 220) shl 24)),
                        floatArrayOf(0.45f, 1.0f),
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRect(0f, 0f, outBmp.width.toFloat(), outBmp.height.toFloat(), vignettePaint)
            }

            if (state.sharpness > 0.05f) {
                onProgress(76, "Aplicare claritate & detalii 4K...")
                applyStreamingUnsharpMaskInPlace(outBmp, state.sharpness)
            }

            // Preserve Ultra HDR Gainmap gently on Android 14+ without blowing out colors
            val gmBase = safeGainmapCopy
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                state.exportFormat == PhotoExportFormat.ULTRA_HDR_JPEG &&
                state.colorizeStrength <= 0.05f &&
                gmBase != null &&
                gainmapMaxRatio != null
            ) {
                runCatching {
                    val scaledGm = Bitmap.createScaledBitmap(
                        gmBase,
                        (outBmp.width / 2).coerceAtLeast(1),
                        (outBmp.height / 2).coerceAtLeast(1),
                        true
                    )
                    val newGainmap = Gainmap(scaledGm).apply {
                        val boost = 1f + (state.hdrGainBoost - 0.05f).coerceAtLeast(0f) * 0.35f
                        val maxR = gainmapMaxRatio
                        setRatioMax(
                            (maxR[0] * boost).coerceAtLeast(1f),
                            (maxR[1] * boost).coerceAtLeast(1f),
                            (maxR[2] * boost).coerceAtLeast(1f)
                        )
                        setDisplayRatioForFullHdr(gainmapDisplayRatio.coerceAtLeast(1f))
                    }
                    outBmp.gainmap = newGainmap
                }
            }
            safeGainmapCopy?.recycle()
            safeGainmapCopy = null

            onProgress(85, "Codare ${state.exportFormat.label} & salvare în Galerie...")

            val fileName = "VideoHDRPlus_Photo_${System.currentTimeMillis()}.${state.exportFormat.extension}"
            val savedUri = savePhotoToMediaStore(context, outBmp, fileName, state.exportFormat)
            outBmp.recycle()
            outputBitmap = null

            if (savedUri != null) {
                onProgress(100, "Salvat cu succes!")
                Result.success(savedUri to fileName)
            } else {
                Result.failure(IllegalStateException("Eroare la salvarea fotografiei în galerie."))
            }
        } catch (oom: OutOfMemoryError) {
            working?.recycle()
            outputBitmap?.recycle()
            safeGainmapCopy?.recycle()
            Result.failure(IllegalStateException("Memorie insuficientă pentru 4K (${oom.message ?: "OOM"}). Încearcă Full HD 1920px."))
        } catch (t: Throwable) {
            working?.recycle()
            outputBitmap?.recycle()
            safeGainmapCopy?.recycle()
            Result.failure(t)
        }
    }

    private fun cropBitmapToAspect(source: Bitmap, targetRatio: Float): Bitmap {
        val w = source.width
        val h = source.height
        val currentRatio = w.toFloat() / h.toFloat()
        return if (kotlin.math.abs(currentRatio - targetRatio) < 0.01f) {
            source
        } else if (currentRatio > targetRatio) {
            val newW = (h * targetRatio).roundToInt().coerceIn(1, w)
            val x = (w - newW) / 2
            Bitmap.createBitmap(source, x, 0, newW, h)
        } else {
            val newH = (w / targetRatio).roundToInt().coerceIn(1, h)
            val y = (h - newH) / 2
            Bitmap.createBitmap(source, 0, y, w, newH)
        }
    }

    private fun savePhotoToMediaStore(
        context: Context,
        bitmap: Bitmap,
        fileName: String,
        format: PhotoExportFormat
    ): Uri? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, format.mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Video HDR+")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        return try {
            val compressFmt = when (format) {
                PhotoExportFormat.PNG -> Bitmap.CompressFormat.PNG
                PhotoExportFormat.WEBP -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
                PhotoExportFormat.JPEG, PhotoExportFormat.ULTRA_HDR_JPEG -> Bitmap.CompressFormat.JPEG
            }
            var written = resolver.openOutputStream(uri)?.use { out ->
                runCatching { bitmap.compress(compressFmt, 96, out) }.getOrDefault(false)
            } ?: false
            if (!written && compressFmt == Bitmap.CompressFormat.JPEG &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                bitmap.hasGainmap()
            ) {
                bitmap.gainmap = null
                written = resolver.openOutputStream(uri, "wt")?.use { retryOut ->
                    runCatching { bitmap.compress(Bitmap.CompressFormat.JPEG, 96, retryOut) }.getOrDefault(false)
                } ?: false
            }
            if (!written) {
                runCatching { resolver.delete(uri, null, null) }
                return null
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            }
            uri
        } catch (_: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }

    /**
     * Streaming 3-row unsharp mask using < 50 KB buffer instead of two full-frame IntArrays,
     * eliminating OOM crashes on 4K (3840px) photos.
     */
    private fun applyStreamingUnsharpMaskInPlace(bitmap: Bitmap, sharpness: Float) {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 3 || h < 3) return
        val amount = sharpness.coerceIn(0f, 1f) * 0.75f

        var rowPrev = IntArray(w)
        var rowCurr = IntArray(w)
        var rowNext = IntArray(w)
        val outRow = IntArray(w)

        bitmap.getPixels(rowPrev, 0, w, 0, 0, w, 1)
        bitmap.getPixels(rowCurr, 0, w, 0, 1, w, 1)

        for (y in 1 until h - 1) {
            bitmap.getPixels(rowNext, 0, w, 0, y + 1, w, 1)
            outRow[0] = rowCurr[0]
            outRow[w - 1] = rowCurr[w - 1]

            for (x in 1 until w - 1) {
                val c = rowCurr[x]
                val n = rowPrev[x]
                val s = rowNext[x]
                val e = rowCurr[x + 1]
                val we = rowCurr[x - 1]

                val a = (c ushr 24) and 0xFF
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF

                val blurR = (((n ushr 16) and 0xFF) + ((s ushr 16) and 0xFF) + ((e ushr 16) and 0xFF) + ((we ushr 16) and 0xFF)) shr 2
                val blurG = (((n ushr 8) and 0xFF) + ((s ushr 8) and 0xFF) + ((e ushr 8) and 0xFF) + ((we ushr 8) and 0xFF)) shr 2
                val blurB = ((n and 0xFF) + (s and 0xFF) + (e and 0xFF) + (we and 0xFF)) shr 2

                val outR = (r + ((r - blurR) * amount).roundToInt()).coerceIn(0, 255)
                val outG = (g + ((g - blurG) * amount).roundToInt()).coerceIn(0, 255)
                val outB = (b + ((b - blurB) * amount).roundToInt()).coerceIn(0, 255)

                outRow[x] = (a shl 24) or (outR shl 16) or (outG shl 8) or outB
            }

            bitmap.setPixels(outRow, 0, w, 0, y, w, 1)
            val tmp = rowPrev
            rowPrev = rowCurr
            rowCurr = rowNext
            rowNext = tmp
        }
    }

    private fun calculateInSampleSize(width: Int, height: Int, maxEdge: Int): Int {
        var inSampleSize = 1
        val longest = max(width, height)
        if (longest > maxEdge) {
            while ((longest / inSampleSize) > maxEdge * 1.5f) {
                inSampleSize *= 2
            }
        }
        return inSampleSize.coerceAtLeast(1)
    }
}
