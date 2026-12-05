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
import android.graphics.RadialGradient
import android.graphics.Shader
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
import kotlin.math.min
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
                val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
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
                val hasGainmap = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && bitmap.hasGainmap()
                bitmap to hasGainmap
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, bounds)
                }
                val sample = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxEdge)
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                val bmp = context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, opts)
                } ?: return@runCatching null
                bmp to false
            }
        }.getOrNull()
    }

    fun detectMonochromeBitmap(bitmap: Bitmap): Boolean {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return false
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        return PhotoRestorationEngine.isMonochromeOrFaded(pixels, w, h)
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
            PhotoRestorationEngine.applyAutoFaceClean(
                pixels = pixels,
                width = w,
                height = h,
                cleanStrength = state.skinCleanStrength,
                smoothStrength = state.skinSmoothStrength
            )
        }
        if (state.healSpots.isNotEmpty()) {
            PhotoRestorationEngine.applyManualSpotHeals(pixels, w, h, state.healSpots)
        }

        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    }

    fun buildColorMatrix(state: PhotoEditState): ColorMatrix {
        val matrix = ColorMatrix()

        // LUT + user contrast & exposure
        val contrast = (state.contrast + state.lutPreset.contrastOffset).coerceIn(0.4f, 2.2f)
        val translate = (-0.5f * contrast + 0.5f) * 255f
        val exposureShift = (state.exposure + state.lutPreset.brightnessOffset) * 140f +
            (state.hdrGainBoost * 12f)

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
        val totalSat = (state.saturation * lutSatScale + state.hdrGainBoost * 0.12f).coerceIn(0f, 2.2f)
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

        onProgress(15, "Decodare imagine sursă & Gainmap HDR...")

        val maxEdge = state.resolutionPreset.maxEdgePx ?: 4096
        val loaded = loadPreviewBitmap(context, sourceUri, maxEdge = maxEdge)
            ?: return@withContext Result.failure(IllegalStateException("Format imagine nesuportat sau corupt."))

        var working = loaded.first
        val sourceGainmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && working.hasGainmap()) {
            working.gainmap
        } else null

        val hasRestoration = state.oldPhotoRestoreStrength > 0.01f ||
            state.colorizeStrength > 0.01f ||
            state.skinCleanStrength > 0.01f ||
            state.skinSmoothStrength > 0.01f ||
            state.healSpots.isNotEmpty()

        if (hasRestoration) {
            onProgress(28, "Curățare ten, restaurare & colorizare...")
            val mutable = if (working.isMutable && working.config == Bitmap.Config.ARGB_8888) {
                working
            } else {
                val copy = working.copy(Bitmap.Config.ARGB_8888, true)
                working.recycle()
                copy
            }
            applyPixelRestorationInPlace(mutable, state)
            working = mutable
        }

        onProgress(45, "Aplicare transformări 4K & profil culoare...")

        // Rotate & flip
        if (state.rotationDegrees != 0 || state.flipHorizontal) {
            val m = Matrix()
            if (state.flipHorizontal) m.postScale(-1f, 1f)
            if (state.rotationDegrees != 0) m.postRotate(state.rotationDegrees.toFloat())
            val transformed = Bitmap.createBitmap(working, 0, 0, working.width, working.height, m, true)
            if (transformed !== working) {
                working.recycle()
                working = transformed
            }
        }

        // Aspect crop
        state.aspectPreset.ratio?.let { targetRatio ->
            val cropped = cropBitmapToAspect(working, targetRatio)
            if (cropped !== working) {
                working.recycle()
                working = cropped
            }
        }

        // Upscale to 4K UHD target if requested and image is smaller
        state.resolutionPreset.maxEdgePx?.let { targetEdge ->
            val currentMax = max(working.width, working.height)
            if (currentMax != targetEdge && currentMax > 0) {
                val scale = targetEdge.toFloat() / currentMax.toFloat()
                val scaled = Bitmap.createScaledBitmap(
                    working,
                    (working.width * scale).roundToInt().coerceAtLeast(1),
                    (working.height * scale).roundToInt().coerceAtLeast(1),
                    true
                )
                if (scaled !== working) {
                    working.recycle()
                    working = scaled
                }
            }
        }

        onProgress(65, "Randare colorizare HDR & vinietare...")

        val outputBitmap = Bitmap.createBitmap(
            working.width,
            working.height,
            Bitmap.Config.ARGB_8888
        )
        val canvas = Canvas(outputBitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(buildColorMatrix(state))
        }
        canvas.drawBitmap(working, 0f, 0f, paint)
        working.recycle()

        if (state.vignette > 0.01f) {
            val cx = outputBitmap.width / 2f
            val cy = outputBitmap.height / 2f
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
            canvas.drawRect(0f, 0f, outputBitmap.width.toFloat(), outputBitmap.height.toFloat(), vignettePaint)
        }

        if (state.sharpness > 0.05f) {
            onProgress(76, "Aplicare claritate & detalii 4K...")
            applyUnsharpMaskInPlace(outputBitmap, state.sharpness)
        }

        // Preserve & enhance Ultra HDR Gainmap on Android 14+ when exporting Ultra HDR JPEG
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            state.exportFormat == PhotoExportFormat.ULTRA_HDR_JPEG &&
            sourceGainmap != null
        ) {
            val gmContents = sourceGainmap.gainmapContents
            val scaledGm = Bitmap.createScaledBitmap(
                gmContents,
                (outputBitmap.width / 2).coerceAtLeast(1),
                (outputBitmap.height / 2).coerceAtLeast(1),
                true
            )
            val newGainmap = Gainmap(scaledGm).apply {
                val boost = 1f + state.hdrGainBoost * 1.4f
                val maxR = sourceGainmap.ratioMax
                setRatioMax(maxR[0] * boost, maxR[1] * boost, maxR[2] * boost)
                setDisplayRatioForFullHdr(sourceGainmap.displayRatioForFullHdr)
            }
            outputBitmap.gainmap = newGainmap
        }

        onProgress(85, "Codare ${state.exportFormat.label} & salvare în Galerie...")

        val fileName = "VideoHDRPlus_Photo_${System.currentTimeMillis()}.${state.exportFormat.extension}"
        val savedUri = savePhotoToMediaStore(context, outputBitmap, fileName, state.exportFormat)
        outputBitmap.recycle()

        if (savedUri != null) {
            onProgress(100, "Salvat cu succes!")
            Result.success(savedUri to fileName)
        } else {
            Result.failure(IllegalStateException("Eroare la salvarea fotografiei în galerie."))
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
            resolver.openOutputStream(uri)?.use { out ->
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
                bitmap.compress(compressFmt, 98, out)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            }
            uri
        } catch (_: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }

    private fun applyUnsharpMaskInPlace(bitmap: Bitmap, sharpness: Float) {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 3 || h < 3) return
        val amount = sharpness.coerceIn(0f, 1f) * 0.9f
        val src = IntArray(w * h)
        val dst = IntArray(w * h)
        bitmap.getPixels(src, 0, w, 0, 0, w, h)
        System.arraycopy(src, 0, dst, 0, src.size)

        for (y in 1 until h - 1) {
            val rowOffset = y * w
            for (x in 1 until w - 1) {
                val idx = rowOffset + x
                val c = src[idx]
                val n = src[idx - w]
                val s = src[idx + w]
                val e = src[idx + 1]
                val we = src[idx - 1]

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

                dst[idx] = (a shl 24) or (outR shl 16) or (outG shl 8) or outB
            }
        }
        bitmap.setPixels(dst, 0, w, 0, 0, w, h)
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
