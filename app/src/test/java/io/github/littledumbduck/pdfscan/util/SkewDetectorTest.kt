package io.github.littledumbduck.pdfscan.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Path2D
import java.awt.image.BufferedImage
import java.util.Random
import kotlin.math.hypot

class SkewDetectorTest {

    private fun image(w: Int, h: Int, background: Int, draw: Graphics2D.() -> Unit): GrayImage {
        val bmp = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        bmp.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            color = Color(background, background, background)
            fillRect(0, 0, w, h)
            draw()
            dispose()
        }
        val noise = Random(1)
        return GrayImage(w, h, IntArray(w * h) {
            ((bmp.getRGB(it % w, it / w) and 0xFF) + noise.nextGaussian() * 4).toInt().coerceIn(0, 255)
        })
    }

    private fun Graphics2D.text(x: Int, y: Int, lines: Int, size: Int = 18) {
        color = Color(30, 30, 30)
        font = Font(Font.SANS_SERIF, Font.PLAIN, size)
        val words = "Contrato de arrendamiento entre las partes que suscriben este documento y firman".split(" ")
        val random = Random(7)
        repeat(lines) { i ->
            val count = 3 + random.nextInt(5)
            drawString(List(count) { words[random.nextInt(words.size)] }.joinToString(" "), x, y + i * size * 2)
        }
    }

    private fun tiltedText(degrees: Double, lines: Int = 24) = image(850, 1200, 235) {
        rotate(Math.toRadians(degrees), 425.0, 600.0)
        text(120, 150, lines)
    }

    private fun photo(corners: List<PointD>, background: Int = 70) = image(600, 800, background) {
        color = Color(230, 230, 230)
        fill(Path2D.Double().apply {
            moveTo(corners[0].x, corners[0].y)
            corners.drop(1).forEach { lineTo(it.x, it.y) }
            closePath()
        })
        text(220, 250, 8, 10)
    }

    @Test
    fun `mide la inclinacion del texto`() {
        for (angle in listOf(-20.0, -7.3, -2.0, -0.6, -0.3, 0.0, 0.3, 0.6, 1.5, 4.2, 12.0, 23.0)) {
            val found = SkewDetector.textSkew(tiltedText(angle))
            assertNotNull("sin resultado a $angle", found)
            assertEquals("a $angle", angle, found!!, 0.12)
        }
    }

    @Test
    fun `funciona con pocas lineas`() {
        assertEquals(3.0, SkewDetector.textSkew(tiltedText(3.0, lines = 4))!!, 0.2)
    }

    @Test
    fun `funciona con la pagina apaisada`() {
        val img = image(1200, 850, 235) {
            rotate(Math.toRadians(92.5), 600.0, 425.0)
            text(250, 100, 18)
        }
        assertEquals(2.5, SkewDetector.textSkew(img)!!, 0.15)
    }

    @Test
    fun `aguanta una sombra fuerte`() {
        val base = tiltedText(2.4)
        val shaded = GrayImage(base.width, base.height, IntArray(base.pixels.size) {
            (base.pixels[it] * (1.0 - 0.6 * (it % base.width) / base.width)).toInt()
        })
        assertEquals(2.4, SkewDetector.textSkew(shaded)!!, 0.15)
    }

    @Test
    fun `no gira una pagina en blanco, ruido ni manchas sin direccion`() {
        assertNull(SkewDetector.textSkew(image(850, 1200, 235) {}))
        val r = Random(3)
        assertNull(SkewDetector.textSkew(GrayImage(600, 800, IntArray(600 * 800) { r.nextInt(256) })))
        assertNull(SkewDetector.textSkew(image(850, 1200, 235) {
            color = Color(40, 40, 40)
            val p = Random(5)
            repeat(300) { fillOval(50 + p.nextInt(740), 50 + p.nextInt(1080), 5 + p.nextInt(20), 5 + p.nextInt(20)) }
        }))
    }

    @Test
    fun `encuentra las esquinas del papel girado o en perspectiva`() {
        val cases = listOf(
            listOf(PointD(120.0, 90.0), PointD(540.0, 150.0), PointD(470.0, 700.0), PointD(50.0, 640.0)),
            listOf(PointD(150.0, 100.0), PointD(450.0, 110.0), PointD(540.0, 720.0), PointD(60.0, 700.0)),
            listOf(PointD(60.0, 60.0), PointD(540.0, 70.0), PointD(530.0, 740.0), PointD(50.0, 730.0)),
        )
        for (expected in cases) {
            val found = SkewDetector.findPaper(photo(expected))
            assertNotNull("sin esquinas en $expected", found)
            expected.zip(found!!).forEach { (e, f) ->
                assertEquals("esperado $e, encontrado $f", 0.0, hypot(e.x - f.x, e.y - f.y), 2.0)
            }
        }
    }

    @Test
    fun `no recorta si el papel ya esta recto`() {
        val straight = listOf(PointD(60.0, 60.0), PointD(540.0, 60.0), PointD(540.0, 740.0), PointD(60.0, 740.0))
        assertNull(SkewDetector.findPaper(photo(straight)))
    }

    @Test
    fun `no deforma si el papel esta cortado, sin contraste o ya recortado`() {
        val cut = listOf(PointD(120.0, -90.0), PointD(540.0, -30.0), PointD(470.0, 700.0), PointD(50.0, 640.0))
        assertNull(SkewDetector.findPaper(photo(cut)))
        val whole = listOf(PointD(120.0, 90.0), PointD(540.0, 150.0), PointD(470.0, 700.0), PointD(50.0, 640.0))
        assertNull(SkewDetector.findPaper(photo(whole, background = 215)))
        assertNull(SkewDetector.findPaper(tiltedText(3.0)))
    }

    @Test
    fun `no recorta una cabecera oscura de la propia pagina`() {
        val page = image(600, 800, 235) {
            rotate(Math.toRadians(3.0), 300.0, 400.0)
            color = Color(20, 40, 120)
            fillRect(-100, -100, 900, 250)
            text(80, 250, 12, 12)
        }
        assertNull(SkewDetector.findPaper(page))
    }
}
