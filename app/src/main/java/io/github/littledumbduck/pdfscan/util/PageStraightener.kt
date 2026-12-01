package io.github.littledumbduck.pdfscan.util

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Endereza la foto de un documento: corrige la perspectiva si se ven los bordes del papel
 * y después gira la página hasta que las líneas de texto quedan horizontales.
 */
object PageStraightener {

    private const val PAPER_PX = 800
    private const val TEXT_PX = 1200
    private const val MIN_ANGLE = 0.1

    /** Tras corregir la perspectiva solo debería quedar una inclinación pequeña. */
    private const val MAX_ANGLE_AFTER_CROP = 5.0

    /** Devuelve una imagen nueva enderezada, o null si ya estaba recta o no se ha podido determinar. */
    fun straighten(src: Bitmap): Bitmap? {
        val corners = findCorners(src)
        val base = Matrix()
        var width = src.width.toFloat()
        var height = src.height.toFloat()
        if (corners != null) {
            fun side(a: Int, b: Int) =
                hypot(corners[2 * a] - corners[2 * b], corners[2 * a + 1] - corners[2 * b + 1])
            width = max(side(0, 1), side(3, 2))
            height = max(side(0, 3), side(1, 2))
            val target = floatArrayOf(0f, 0f, width, 0f, width, height, 0f, height)
            if (!base.setPolyToPoly(corners, 0, target, 0, 4)) return null
        }

        // La inclinación se mide sobre la imagen ya corregida, pero la original solo se remuestrea una vez.
        val previewScale = minOf(1f, TEXT_PX / max(width, height))
        val preview = render(
            src,
            Matrix(base).apply { postScale(previewScale, previewScale) },
            (width * previewScale).roundToInt(),
            (height * previewScale).roundToInt(),
        )
        val angle = try {
            val maxAngle = if (corners != null) MAX_ANGLE_AFTER_CROP else SkewDetector.MAX_SKEW
            SkewDetector.textSkew(toGray(preview), maxAngle)?.takeIf { abs(it) >= MIN_ANGLE } ?: 0.0
        } finally {
            preview.recycle()
        }
        if (corners == null && angle == 0.0) return null

        // El lienzo crece lo justo para no cortar nada al girar.
        val rad = Math.toRadians(abs(angle))
        val outW = width * cos(rad) + height * sin(rad)
        val outH = width * sin(rad) + height * cos(rad)
        val scale = minOf(1.0, ImageUtils.STORE_MAX_PX / max(outW, outH)).toFloat()
        val matrix = Matrix(base).apply {
            postTranslate(-width / 2, -height / 2)
            postRotate(-angle.toFloat())
            postTranslate((outW / 2).toFloat(), (outH / 2).toFloat())
            postScale(scale, scale)
        }
        // El margen de 1e-3 evita una columna extra de relleno por errores de redondeo.
        return render(src, matrix, ceil(outW * scale - 1e-3).toInt(), ceil(outH * scale - 1e-3).toInt())
    }

    /** Esquinas del papel en coordenadas de [src] (x0, y0, x1, y1…), o null. */
    private fun findCorners(src: Bitmap): FloatArray? {
        val scale = minOf(1f, PAPER_PX.toFloat() / max(src.width, src.height))
        val w = (src.width * scale).roundToInt().coerceAtLeast(1)
        val h = (src.height * scale).roundToInt().coerceAtLeast(1)
        val small = render(src, Matrix().apply { setScale(scale, scale) }, w, h)
        val quad = try {
            SkewDetector.findPaper(toGray(small))
        } finally {
            small.recycle()
        } ?: return null
        // Un píxel (de la imagen reducida) hacia dentro para no dejar un hilo del fondo.
        val cx = quad.sumOf { it.x } / 4
        val cy = quad.sumOf { it.y } / 4
        return FloatArray(8) { i ->
            val p = quad[i / 2]
            val v = if (i % 2 == 0) p.x + (if (p.x < cx) 1 else -1) else p.y + (if (p.y < cy) 1 else -1)
            ((v + 0.5) / scale).toFloat()
        }
    }

    /**
     * Dibuja [src] transformada. Lo que queda fuera de la foto continúa el color de su borde (CLAMP): con un
     * relleno liso se notarían las cuñas de las esquinas y la hoja seguiría pareciendo torcida.
     */
    private fun render(src: Bitmap, matrix: Matrix, width: Int, height: Int): Bitmap {
        val out = Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(matrix) }
        Canvas(out).drawPaint(Paint(Paint.FILTER_BITMAP_FLAG).apply { this.shader = shader })
        return out
    }

    private fun toGray(bmp: Bitmap): GrayImage {
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        for (i in px.indices) {
            val c = px[i]
            px[i] = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000
        }
        return GrayImage(bmp.width, bmp.height, px)
    }
}
