package com.personal.retrocam

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

object PhotoEditorEngine {

    fun loadPreviewBitmap(context: Context, uri: Uri, maxEdge: Int = 1080): Bitmap? {
        return decodeOrientedBitmap(context, uri, maxEdge)
    }

    fun loadFullBitmap(context: Context, uri: Uri): Bitmap? {
        return decodeOrientedBitmap(context, uri, maxEdge = null)
    }

    /**
     * Renders all active edits in strict order:
     * 1. Camera Style -> 2. Light -> 3. Colour -> 4. Damage -> 5. Extras
     * When [isFinalExport] is true and Low Res is enabled, the output is intentionally
     * exported at the reduced resolution.
     */
    fun render(source: Bitmap, state: EditorState, isFinalExport: Boolean = false): Bitmap {
        var current = source.copy(Bitmap.Config.ARGB_8888, true)

        // 1. Camera Style (one at a time, blended by intensity)
        val styleId = state.cameraStyleId
        if (styleId != null && state.cameraStyleEnabled && state.cameraStyleIntensity > 0) {
            val style = CameraCatalog.findStyle(styleId)
            if (style != null) {
                val next = applyCameraStyle(current, style, state.cameraStyleIntensity / 100f)
                current.recycle()
                current = next
            }
        }

        val activeEffects = state.effects.filter { it.enabled && it.intensity > 0 }

        // 2. Light
        for (effect in activeEffects.filter { it.type.category == EffectCategory.LIGHT }) {
            val t = effect.intensity.coerceIn(0, 100) / 100f
            val next = when (effect.type) {
                EditorEffectType.FLASH_BOOST -> applyFlashBoost(current, t)
                EditorEffectType.SOFT_GLOW -> applySoftGlow(current, t)
                EditorEffectType.LIGHT_LEAK -> applyLightLeak(current, t, effect.lightLeakPosition)
                EditorEffectType.RED_EYE -> applyRedEyeGlow(current, t)
                else -> null
            }
            if (next != null) {
                current.recycle()
                current = next
            }
        }

        // 3. Colour (combined into a single pass)
        val colourEffects = activeEffects.filter { it.type.category == EffectCategory.COLOUR }
        if (colourEffects.isNotEmpty()) {
            val combinedMatrix = ColorMatrix()
            for (effect in colourEffects) {
                val t = effect.intensity.coerceIn(0, 100) / 100f
                buildColourEffectMatrix(effect.type, t)?.let { combinedMatrix.postConcat(it) }
            }
            val next = applyColorMatrix(current, combinedMatrix)
            current.recycle()
            current = next
        }

        // 4. Damage
        for (effect in activeEffects.filter { it.type.category == EffectCategory.DAMAGE }) {
            val t = effect.intensity.coerceIn(0, 100) / 100f
            val next = when (effect.type) {
                EditorEffectType.MOTION_BLUR -> applyMotionBlur(current, t)
                EditorEffectType.COLOUR_FRINGING -> applyColourFringing(current, t)
                EditorEffectType.LOW_RES -> applyLowRes(current, t, keepReducedSize = isFinalExport)
                EditorEffectType.JPEG_CRUNCH -> applyJpegCrunch(current, t)
                EditorEffectType.FILM_GRAIN -> applyFilmGrain(current, t)
                else -> null
            }
            if (next != null) {
                current.recycle()
                current = next
            }
        }

        // 5. Extras
        for (effect in activeEffects.filter { it.type.category == EffectCategory.EXTRAS }) {
            val t = effect.intensity.coerceIn(0, 100) / 100f
            val next = when (effect.type) {
                EditorEffectType.VIGNETTE -> applyVignette(current, t)
                EditorEffectType.DATE_STAMP -> applyDateStamp(current, t)
                EditorEffectType.OLD_BORDER -> applyOldPhotoBorder(current, t)
                else -> null
            }
            if (next != null) {
                current.recycle()
                current = next
            }
        }

        return current
    }

    /**
     * Processes the full-resolution original and saves it as a NEW copy in Pictures/RetroCam.
     * Never overwrites [sourceUri].
     */
    fun saveEditedCopy(context: Context, sourceUri: Uri, state: EditorState): Uri? {
        val fullSource = loadFullBitmap(context, sourceUri) ?: return null
        val rendered = try {
            render(fullSource, state, isFinalExport = true)
        } finally {
            fullSource.recycle()
        }

        return try {
            saveBitmapToGallery(context, rendered)
        } finally {
            rendered.recycle()
        }
    }

    // --- 1. CAMERA STYLE ---

    private fun applyCameraStyle(source: Bitmap, style: CameraStyle, t: Float): Bitmap {
        val output = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(output)

        val w = style.warmth / 100f
        val tint = style.tint / 100f
        val redGain = 1f + w * 0.25f + tint * 0.12f
        val greenGain = 1f + w * 0.05f - tint * 0.18f
        val blueGain = 1f - w * 0.25f + tint * 0.12f

        val sat = (1f + style.saturation / 100f).coerceAtLeast(0f)
        val con = (1f + (style.contrast / 100f) * 0.85f).coerceAtLeast(0.1f)
        val clipInv = 255f / style.highlightClip.coerceIn(128, 255).toFloat()
        val lift = style.blackLift.coerceIn(0, 60).toFloat()
        val liftScale = 1f - (lift / 255f)

        val satMatrix = ColorMatrix().apply { setSaturation(sat) }
        val offset = lift + liftScale * 128f * (1f - con)
        val toneMatrix = ColorMatrix(
            floatArrayOf(
                redGain * clipInv * con * liftScale, 0f, 0f, 0f, offset,
                0f, greenGain * clipInv * con * liftScale, 0f, 0f, offset,
                0f, 0f, blueGain * clipInv * con * liftScale, 0f, offset,
                0f, 0f, 0f, 1f, 0f
            )
        )
        satMatrix.postConcat(toneMatrix)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(satMatrix)
            alpha = (t * 255f).roundToInt().coerceIn(0, 255)
        }
        canvas.drawBitmap(source, 0f, 0f, paint)
        return output
    }

    // --- 2. LIGHT EFFECTS ---

    private fun applyFlashBoost(source: Bitmap, t: Float): Bitmap {
        val w = source.width
        val h = source.height
        val output = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)

        // Slight exposure & contrast punch
        val c = 1f + 0.18f * t
        val brightness = 18f * t
        val offset = 128f * (1f - c) + brightness
        val matrix = ColorMatrix(
            floatArrayOf(
                c, 0f, 0f, 0f, offset,
                0f, c, 0f, 0f, offset,
                0f, 0f, c, 0f, offset,
                0f, 0f, 0f, 1f, 0f
            )
        )
        val basePaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(matrix)
        }
        canvas.drawBitmap(source, 0f, 0f, basePaint)

        // Center direct-flash highlight pool
        val radius = max(w, h) * 0.75f
        val flashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.5f,
                h * 0.48f,
                radius,
                intArrayOf(
                    Color.argb((120 * t).roundToInt().coerceIn(0, 255), 255, 252, 244),
                    Color.argb((30 * t).roundToInt().coerceIn(0, 255), 255, 250, 240),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), flashPaint)

        // Subtle outer flash falloff
        val falloffPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.5f,
                h * 0.5f,
                max(w, h) * 0.85f,
                intArrayOf(
                    Color.TRANSPARENT,
                    Color.argb((85 * t).roundToInt().coerceIn(0, 255), 0, 0, 0)
                ),
                floatArrayOf(0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), falloffPaint)
        return output
    }

    private fun applySoftGlow(source: Bitmap, t: Float): Bitmap {
        val w = source.width
        val h = source.height
        val output = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(output)

        // Downscale & upscale for smooth dreamy bloom (resolution-independent)
        val scaleDown = (0.06f - 0.03f * t).coerceIn(0.025f, 0.08f)
        val bw = (w * scaleDown).roundToInt().coerceAtLeast(16)
        val bh = (h * scaleDown).roundToInt().coerceAtLeast(16)
        val tiny = Bitmap.createScaledBitmap(source, bw, bh, true)
        val bloom = Bitmap.createScaledBitmap(tiny, w, h, true)
        tiny.recycle()

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            alpha = (155 * t).roundToInt().coerceIn(0, 255)
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
        }
        canvas.drawBitmap(bloom, 0f, 0f, paint)
        bloom.recycle()
        return output
    }

    private fun applyLightLeak(source: Bitmap, t: Float, pos: LightLeakPosition): Bitmap {
        val w = source.width.toFloat()
        val h = source.height.toFloat()
        val output = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(output)

        val coords = when (pos) {
            LightLeakPosition.LEFT -> floatArrayOf(0f, h * 0.48f, 0f, h * 0.5f, w * 0.65f, h * 0.5f)
            LightLeakPosition.RIGHT -> floatArrayOf(w, h * 0.52f, w, h * 0.5f, w * 0.35f, h * 0.5f)
            LightLeakPosition.TOP -> floatArrayOf(w * 0.5f, 0f, w * 0.5f, 0f, w * 0.5f, h * 0.62f)
            LightLeakPosition.BOTTOM -> floatArrayOf(w * 0.5f, h, w * 0.5f, h, w * 0.5f, h * 0.38f)
            LightLeakPosition.TOP_LEFT -> floatArrayOf(0f, 0f, 0f, 0f, w * 0.72f, h * 0.72f)
            LightLeakPosition.TOP_RIGHT -> floatArrayOf(w, 0f, w, 0f, w * 0.28f, h * 0.72f)
            LightLeakPosition.BOTTOM_LEFT -> floatArrayOf(0f, h, 0f, h, w * 0.72f, h * 0.28f)
            LightLeakPosition.BOTTOM_RIGHT -> floatArrayOf(w, h, w, h, w * 0.28f, h * 0.28f)
        }
        val cx = coords[0]
        val cy = coords[1]
        val lx1 = coords[2]
        val ly1 = coords[3]
        val lx2 = coords[4]
        val ly2 = coords[5]

        // Primary warm red-orange film burn gradient
        val linearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                lx1, ly1, lx2, ly2,
                intArrayOf(
                    Color.argb((210 * t).roundToInt().coerceIn(0, 255), 255, 58, 22),
                    Color.argb((150 * t).roundToInt().coerceIn(0, 255), 255, 138, 35),
                    Color.argb((55 * t).roundToInt().coerceIn(0, 255), 255, 198, 92),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.32f, 0.65f, 1f),
                Shader.TileMode.CLAMP
            )
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
        }
        canvas.drawRect(0f, 0f, w, h, linearPaint)

        // Secondary organic hotspot flare
        val radius = max(w, h) * 0.62f
        val radialPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx, cy, radius,
                intArrayOf(
                    Color.argb((195 * t).roundToInt().coerceIn(0, 255), 255, 210, 120),
                    Color.argb((120 * t).roundToInt().coerceIn(0, 255), 255, 72, 42),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
        }
        canvas.drawRect(0f, 0f, w, h, radialPaint)
        return output
    }

    private fun applyRedEyeGlow(source: Bitmap, t: Float): Bitmap {
        val w = source.width
        val h = source.height
        val output = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(output)

        // Crimson flash halation glow on bright specular highlights (Cinestill / harsh flash vibe)
        val bw = (w * 0.08f).roundToInt().coerceAtLeast(24)
        val bh = (h * 0.08f).roundToInt().coerceAtLeast(24)
        val tiny = Bitmap.createScaledBitmap(source, bw, bh, true)
        val halo = Bitmap.createScaledBitmap(tiny, w, h, true)
        tiny.recycle()

        val redTintMatrix = ColorMatrix(
            floatArrayOf(
                1.35f, 0.25f, 0f, 0f, -95f,
                0.08f, 0.05f, 0f, 0f, -110f,
                0.05f, 0f, 0.05f, 0f, -110f,
                0f, 0f, 0f, 1f, 0f
            )
        )
        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(redTintMatrix)
            alpha = (210 * t).roundToInt().coerceIn(0, 255)
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
        }
        canvas.drawBitmap(halo, 0f, 0f, haloPaint)
        halo.recycle()
        return output
    }

    // --- 3. COLOUR EFFECTS ---

    private fun buildColourEffectMatrix(type: EditorEffectType, t: Float): ColorMatrix? {
        return when (type) {
            EditorEffectType.WARM_FADE -> {
                val sat = ColorMatrix().apply { setSaturation(1f - 0.15f * t) }
                val scale = 1f - 0.12f * t
                val lift = 20f * t
                val warm = ColorMatrix(
                    floatArrayOf(
                        (1f + 0.14f * t) * scale, 0f, 0f, 0f, lift + 6f * t,
                        0f, (1f + 0.04f * t) * scale, 0f, 0f, lift + 2f * t,
                        0f, 0f, (1f - 0.12f * t) * scale, 0f, lift - 4f * t,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                sat.postConcat(warm)
                sat
            }

            EditorEffectType.COOL_BLUE -> {
                val sat = ColorMatrix().apply { setSaturation(1f - 0.10f * t) }
                val cool = ColorMatrix(
                    floatArrayOf(
                        1f - 0.14f * t, 0f, 0f, 0f, -4f * t,
                        0f, 1f + 0.02f * t, 0f, 0f, 4f * t,
                        0f, 0f, 1f + 0.18f * t, 0f, 16f * t,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                sat.postConcat(cool)
                sat
            }

            EditorEffectType.FADED_PRINT -> {
                val sat = ColorMatrix().apply { setSaturation(1f - 0.28f * t) }
                val contrast = 1f - 0.24f * t
                val lift = 34f * t
                val fade = ColorMatrix(
                    floatArrayOf(
                        contrast, 0f, 0f, 0f, lift + 6f * t,
                        0f, contrast, 0f, 0f, lift + 2f * t,
                        0f, 0f, contrast, 0f, lift - 4f * t,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                sat.postConcat(fade)
                sat
            }

            EditorEffectType.BLACK_AND_WHITE -> {
                val bw = ColorMatrix().apply { setSaturation(1f - t) }
                val c = 1f + 0.15f * t
                val offset = 128f * (1f - c)
                val contrast = ColorMatrix(
                    floatArrayOf(
                        c, 0f, 0f, 0f, offset,
                        0f, c, 0f, 0f, offset,
                        0f, 0f, c, 0f, offset,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                bw.postConcat(contrast)
                bw
            }

            EditorEffectType.SEPIA -> {
                val inv = 1f - t
                ColorMatrix(
                    floatArrayOf(
                        inv + 0.393f * t, 0.769f * t, 0.189f * t, 0f, 0f,
                        0.349f * t, inv + 0.686f * t, 0.168f * t, 0f, 0f,
                        0.272f * t, 0.534f * t, inv + 0.131f * t, 0f, 0f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            }

            else -> null
        }
    }

    private fun applyColorMatrix(source: Bitmap, matrix: ColorMatrix): Bitmap {
        val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(matrix)
        }
        canvas.drawBitmap(source, 0f, 0f, paint)
        return output
    }

    // --- 4. DAMAGE EFFECTS ---

    private fun applyMotionBlur(source: Bitmap, t: Float): Bitmap {
        val w = source.width
        val h = source.height
        val output = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val maxShift = max(w, h) * 0.032f * t
        val steps = 9
        val alphaPerStep = (255f / steps).roundToInt().coerceIn(1, 255)

        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        for (i in 0 until steps) {
            val frac = (i.toFloat() / (steps - 1)) - 0.5f
            val dx = frac * maxShift
            val dy = frac * maxShift * 0.18f
            paint.alpha = if (i == 0) 255 else (255 / (i + 1)).coerceAtLeast(alphaPerStep)
            canvas.drawBitmap(source, dx, dy, paint)
        }
        return output
    }

    private fun applyColourFringing(source: Bitmap, t: Float): Bitmap {
        val w = source.width
        val h = source.height
        val output = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        canvas.drawColor(Color.BLACK)

        val shiftX = max(1f, w * 0.011f * t)
        val shiftY = shiftX * 0.25f

        val redPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(
                ColorMatrix(
                    floatArrayOf(
                        1f, 0f, 0f, 0f, 0f,
                        0f, 0f, 0f, 0f, 0f,
                        0f, 0f, 0f, 0f, 0f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        }
        val greenPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(
                ColorMatrix(
                    floatArrayOf(
                        0f, 0f, 0f, 0f, 0f,
                        0f, 1f, 0f, 0f, 0f,
                        0f, 0f, 0f, 0f, 0f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
            xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
        }
        val bluePaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(
                ColorMatrix(
                    floatArrayOf(
                        0f, 0f, 0f, 0f, 0f,
                        0f, 0f, 0f, 0f, 0f,
                        0f, 0f, 1f, 0f, 0f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
            xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
        }

        canvas.drawBitmap(source, -shiftX, -shiftY, redPaint)
        canvas.drawBitmap(source, 0f, 0f, greenPaint)
        canvas.drawBitmap(source, shiftX, shiftY, bluePaint)
        return output
    }

    private fun applyLowRes(source: Bitmap, t: Float, keepReducedSize: Boolean): Bitmap {
        val w = source.width
        val h = source.height
        val longest = max(w, h)
        val targetLongest = (640f - 500f * t).roundToInt().coerceIn(140, 640)
        if (longest <= targetLongest) {
            return source.copy(Bitmap.Config.ARGB_8888, true)
        }

        val scale = targetLongest.toFloat() / longest.toFloat()
        val smallW = (w * scale).roundToInt().coerceAtLeast(32)
        val smallH = (h * scale).roundToInt().coerceAtLeast(32)
        val reduced = Bitmap.createScaledBitmap(source, smallW, smallH, true)

        if (keepReducedSize) {
            return reduced
        }

        val previewUp = Bitmap.createScaledBitmap(reduced, w, h, false)
        reduced.recycle()
        return previewUp
    }

    private fun applyJpegCrunch(source: Bitmap, t: Float): Bitmap {
        val w = source.width
        val h = source.height
        val longest = max(w, h)
        // Normalize compression block scale so full-res matches preview blockiness
        val crunchEdge = min(longest, (960f - 480f * t).roundToInt().coerceIn(480, 960))
        val working = if (longest > crunchEdge) {
            val scale = crunchEdge.toFloat() / longest.toFloat()
            Bitmap.createScaledBitmap(
                source,
                (w * scale).roundToInt().coerceAtLeast(32),
                (h * scale).roundToInt().coerceAtLeast(32),
                true
            )
        } else {
            source
        }

        val quality = (52f - 46f * t).roundToInt().coerceIn(5, 55)
        val baos = ByteArrayOutputStream()
        working.compress(Bitmap.CompressFormat.JPEG, quality, baos)
        if (working !== source) working.recycle()

        val bytes = baos.toByteArray()
        val crunched = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            ?: return source.copy(Bitmap.Config.ARGB_8888, true)

        return if (crunched.width != w || crunched.height != h) {
            val restored = Bitmap.createScaledBitmap(crunched, w, h, true)
            crunched.recycle()
            restored
        } else {
            crunched
        }
    }

    private fun applyFilmGrain(source: Bitmap, t: Float): Bitmap {
        val w = source.width
        val h = source.height
        val output = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(output)

        val tileSize = 256
        val tile = Bitmap.createBitmap(tileSize, tileSize, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(tileSize * tileSize)
        val rng = Random(4207)
        val strength = (t * 145f).roundToInt().coerceIn(0, 165)

        for (i in pixels.indices) {
            // Centered luminance noise with subtle warm/cool film variance
            val n = ((rng.nextFloat() + rng.nextFloat()) - 1f)
            val v = if (n >= 0f) 255 else 0
            val a = (kotlin.math.abs(n) * strength).roundToInt().coerceIn(0, 180)
            pixels[i] = Color.argb(a, v, v, v)
        }
        tile.setPixels(pixels, 0, tileSize, 0, 0, tileSize, tileSize)

        val shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        val scaleFactor = (max(w, h) / 1080f).coerceAtLeast(1f)
        if (scaleFactor > 1.01f) {
            val m = Matrix().apply { setScale(scaleFactor, scaleFactor) }
            shader.setLocalMatrix(m)
        }

        val paint = Paint().apply {
            this.shader = shader
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        tile.recycle()
        return output
    }

    // --- 5. EXTRAS ---

    private fun applyVignette(source: Bitmap, t: Float): Bitmap {
        val w = source.width.toFloat()
        val h = source.height.toFloat()
        val output = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(output)

        val radius = max(w, h) * (0.85f - 0.18f * t)
        val edgeAlpha = (220 * t).roundToInt().coerceIn(0, 235)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.5f,
                h * 0.5f,
                radius,
                intArrayOf(
                    Color.TRANSPARENT,
                    Color.argb((edgeAlpha * 0.35f).roundToInt(), 0, 0, 0),
                    Color.argb(edgeAlpha, 0, 0, 0)
                ),
                floatArrayOf(0.42f, 0.78f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, paint)
        return output
    }

    private fun applyDateStamp(source: Bitmap, t: Float): Bitmap {
        val w = source.width.toFloat()
        val h = source.height.toFloat()
        val output = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(output)

        val stampText = SimpleDateFormat("''yy MM dd", Locale.US).format(Date())
        val textSize = min(w, h) * 0.042f
        val marginX = w * 0.05f
        val marginY = h * 0.055f

        val alpha = (95 + 160 * t).roundToInt().coerceIn(0, 255)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            this.textSize = textSize
            color = Color.argb(alpha, 255, 122, 26)
            textAlign = Paint.Align.RIGHT
            letterSpacing = 0.08f
            setShadowLayer(textSize * 0.22f, 0f, 0f, Color.argb(alpha, 255, 70, 0))
        }
        canvas.drawText(stampText, w - marginX, h - marginY, paint)
        return output
    }

    private fun applyOldPhotoBorder(source: Bitmap, t: Float): Bitmap {
        val w = source.width
        val h = source.height
        val output = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)

        // Warm aged paper background
        val paperColor = Color.rgb(241, 236, 224)
        canvas.drawColor(paperColor)

        val borderFrac = 0.025f + 0.055f * t
        val padX = (w * borderFrac).roundToInt()
        val padTop = (h * borderFrac).roundToInt()
        val padBottom = (h * borderFrac * 1.45f).roundToInt()

        val dstRect = RectF(
            padX.toFloat(),
            padTop.toFloat(),
            (w - padX).toFloat().coerceAtLeast(padX + 10f),
            (h - padBottom).toFloat().coerceAtLeast(padTop + 10f)
        )

        val imgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(source, null, dstRect, imgPaint)

        // Subtle inner aged print edge
        val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(1f, min(w, h) * 0.003f)
            color = Color.argb(75, 95, 82, 65)
        }
        canvas.drawRect(dstRect, framePaint)

        // Soft warm ageing around outer paper edges
        val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.5f,
                h * 0.5f,
                max(w, h) * 0.72f,
                intArrayOf(
                    Color.TRANSPARENT,
                    Color.argb((65 * t).roundToInt().coerceIn(0, 90), 110, 92, 68)
                ),
                floatArrayOf(0.75f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), edgePaint)
        return output
    }

    // --- IO & ORIENTATION HELPERS ---

    private fun decodeOrientedBitmap(context: Context, uri: Uri, maxEdge: Int?): Bitmap? {
        return try {
            val sampleSize = if (maxEdge != null) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, bounds)
                }
                val longest = max(bounds.outWidth, bounds.outHeight)
                var s = 1
                while (longest / (s * 2) >= maxEdge) {
                    s *= 2
                }
                s
            } else {
                1
            }

            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val raw = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return null

            val orientation = readExifOrientation(context, uri)
            val rotated = applyExifOrientation(raw, orientation)
            if (rotated !== raw) raw.recycle()

            if (maxEdge != null && max(rotated.width, rotated.height) > maxEdge) {
                val scale = maxEdge.toFloat() / max(rotated.width, rotated.height).toFloat()
                val scaled = Bitmap.createScaledBitmap(
                    rotated,
                    (rotated.width * scale).toInt().coerceAtLeast(1),
                    (rotated.height * scale).toInt().coerceAtLeast(1),
                    true
                )
                if (scaled !== rotated) rotated.recycle()
                scaled
            } else {
                rotated
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun readExifOrientation(context: Context, uri: Uri): Int {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.preScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.preScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun saveBitmapToGallery(context: Context, bitmap: Bitmap): Uri? {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "RETRO_EDIT_$timestamp.jpg"

        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/RetroCam")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }

        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null

        return try {
            resolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            uri
        } catch (_: Exception) {
            resolver.delete(uri, null, null)
            null
        }
    }
}