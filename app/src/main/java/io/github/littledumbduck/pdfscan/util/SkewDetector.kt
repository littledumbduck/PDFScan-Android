package io.github.littledumbduck.pdfscan.util

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Imagen en escala de grises (0..255) por filas. */
class GrayImage(val width: Int, val height: Int, val pixels: IntArray) {
    init {
        require(pixels.size == width * height)
    }
}

data class PointD(val x: Double, val y: Double)

/**
 * Detecta cuánto hay que corregir una página para que quede recta. No depende de Android
 * (se prueba con tests JVM) y es conservador: si no está claro, devuelve null y la página no se toca.
 */
object SkewDetector {

    // ------------------------------------------------------------------ esquinas del papel

    /**
     * Esquinas del papel (sup. izq., sup. der., inf. der., inf. izq.) si es claro sobre un fondo más oscuro,
     * se ve entero y está torcido. Null si no se distingue, está cortado por el borde de la foto o ya está recto.
     */
    fun findPaper(img: GrayImage): List<PointD>? {
        val w = img.width
        val h = img.height
        if (w < 50 || h < 50) return null
        val threshold = paperThreshold(img.pixels) ?: return null
        val paper = largestComponent(BooleanArray(w * h) { img.pixels[it] > threshold }, w, h)

        // Contorno exterior: primer y último píxel de cada fila y columna (ignora el texto interior).
        val left = IntArray(h) { w }
        val right = IntArray(h) { -1 }
        val top = IntArray(w) { h }
        val bottom = IntArray(w) { -1 }
        for (y in 0 until h) for (x in 0 until w) {
            if (!paper[y * w + x]) continue
            if (x < left[y]) left[y] = x
            if (x > right[y]) right[y] = x
            if (y < top[x]) top[x] = y
            if (y > bottom[x]) bottom[x] = y
        }
        val outline = ArrayList<PointD>()
        var filledArea = 0.0
        for (y in 0 until h) if (right[y] >= 0) {
            outline += PointD(left[y].toDouble(), y.toDouble())
            outline += PointD(right[y].toDouble(), y.toDouble())
            filledArea += right[y] - left[y] + 1
        }
        for (x in 0 until w) if (bottom[x] >= 0) {
            outline += PointD(x.toDouble(), top[x].toDouble())
            outline += PointD(x.toDouble(), bottom[x].toDouble())
        }
        if (filledArea < MIN_PAPER_AREA * w * h) return null

        val hull = convexHull(outline)
        if (hull.size < 4) return null
        val hullArea = area(hull)
        // Una forma con entrantes (mano, varios papeles juntos…) no es una hoja limpia.
        if (filledArea / hullArea < 0.93) return null

        val rough = largestQuad(hull) ?: return null
        val quad = refine(orderCorners(rough), outline, w, h) ?: return null
        if (abs(area(quad) / hullArea - 1.0) > 0.05) return null
        if (!isPlausible(quad, w, h)) return null
        if (maxTilt(quad) < MIN_QUAD_TILT) return null
        return quad
    }

    /** Umbral de Otsu, o null si no hay dos tonos claramente separados (papel y fondo). */
    private fun paperThreshold(px: IntArray): Int? {
        val hist = IntArray(256)
        px.forEach { hist[it]++ }
        val total = px.size.toDouble()
        val sum = hist.indices.sumOf { it * hist[it].toDouble() }
        var count = 0.0
        var partial = 0.0
        var best = -1.0
        var threshold = 0
        var contrast = 0.0
        for (t in 0 until 255) {
            count += hist[t]
            partial += t * hist[t].toDouble()
            if (count == 0.0 || count == total) continue
            val dark = partial / count
            val light = (sum - partial) / (total - count)
            val between = count * (total - count) * (light - dark) * (light - dark)
            if (between > best) {
                best = between
                threshold = t
                contrast = light - dark
            }
        }
        return threshold.takeIf { contrast >= MIN_CONTRAST }
    }

    private fun largestComponent(mask: BooleanArray, w: Int, h: Int): BooleanArray {
        val label = IntArray(mask.size)
        val queue = IntArray(mask.size)
        var current = 0
        var bestLabel = -1
        var bestSize = 0
        for (start in mask.indices) {
            if (!mask[start] || label[start] != 0) continue
            current++
            var head = 0
            var tail = 0
            queue[tail++] = start
            label[start] = current
            while (head < tail) {
                val p = queue[head++]
                val x = p % w
                fun visit(n: Int) {
                    if (mask[n] && label[n] == 0) {
                        label[n] = current
                        queue[tail++] = n
                    }
                }
                if (x > 0) visit(p - 1)
                if (x < w - 1) visit(p + 1)
                if (p >= w) visit(p - w)
                if (p < w * (h - 1)) visit(p + w)
            }
            if (tail > bestSize) {
                bestSize = tail
                bestLabel = current
            }
        }
        return BooleanArray(mask.size) { label[it] == bestLabel }
    }

    private fun cross(o: PointD, a: PointD, b: PointD) = (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)

    private fun area(poly: List<PointD>): Double = abs(poly.indices.sumOf { i ->
        val a = poly[i]
        val b = poly[(i + 1) % poly.size]
        a.x * b.y - b.x * a.y
    }) / 2

    private fun convexHull(points: List<PointD>): List<PointD> {
        val sorted = points.distinct().sortedWith(compareBy({ it.x }, { it.y }))
        if (sorted.size < 3) return sorted
        fun half(pts: List<PointD>): List<PointD> {
            val out = ArrayList<PointD>()
            for (p in pts) {
                while (out.size >= 2 && cross(out[out.size - 2], out.last(), p) <= 0) out.removeAt(out.lastIndex)
                out += p
            }
            return out.dropLast(1)
        }
        return half(sorted) + half(sorted.reversed())
    }

    /** Cuadrilátero de mayor área con vértices del contorno convexo (simplificado antes a 14 vértices). */
    private fun largestQuad(hull: List<PointD>): List<PointD>? {
        val pts = hull.toMutableList()
        while (pts.size > 14) {
            val drop = pts.indices.minByOrNull { i ->
                abs(cross(pts[(i + pts.size - 1) % pts.size], pts[i], pts[(i + 1) % pts.size]))
            }!!
            pts.removeAt(drop)
        }
        var best: List<PointD>? = null
        var bestArea = 0.0
        for (a in 0 until pts.size - 3) for (b in a + 1 until pts.size - 2)
            for (c in b + 1 until pts.size - 1) for (d in c + 1 until pts.size) {
                val q = listOf(pts[a], pts[b], pts[c], pts[d])
                val s = area(q)
                if (s > bestArea) {
                    bestArea = s
                    best = q
                }
            }
        return best
    }

    private fun orderCorners(q: List<PointD>): List<PointD> {
        val cx = q.sumOf { it.x } / 4
        val cy = q.sumOf { it.y } / 4
        val clockwise = q.sortedBy { atan2(it.y - cy, it.x - cx) }
        val first = clockwise.indices.minByOrNull { clockwise[it].x + clockwise[it].y }!!
        return List(4) { clockwise[(first + it) % 4] }
    }

    private class Line(val px: Double, val py: Double, val dx: Double, val dy: Double)

    /**
     * Ajusta una recta a cada lado con todos sus puntos (precisión subpíxel, ignora esquinas dobladas)
     * y recalcula las esquinas. Null si algún lado es en realidad el borde de la foto (papel cortado).
     */
    private fun refine(quad: List<PointD>, outline: List<PointD>, w: Int, h: Int): List<PointD>? {
        val lines = List(4) { i ->
            val a = quad[i]
            val b = quad[(i + 1) % 4]
            val len = hypot(b.x - a.x, b.y - a.y)
            if (len < 0.2 * min(w, h)) return null
            var line = Line(a.x, a.y, (b.x - a.x) / len, (b.y - a.y) / len)
            var tolerance = max(3.0, 0.015 * max(w, h))
            repeat(3) {
                val side = outline.filter { p ->
                    val t = ((p.x - a.x) * (b.x - a.x) + (p.y - a.y) * (b.y - a.y)) / (len * len)
                    val dist = abs((p.x - line.px) * line.dy - (p.y - line.py) * line.dx)
                    t in 0.08..0.92 && dist <= tolerance
                }
                if (side.size < 0.4 * len) return null
                val onBorder = side.count { it.x <= 1 || it.y <= 1 || it.x >= w - 2 || it.y >= h - 2 }
                if (onBorder > 0.2 * side.size) return null
                line = fitLine(side)
                tolerance = max(1.5, tolerance / 2)
            }
            line
        }
        return List(4) { i -> intersect(lines[(i + 3) % 4], lines[i]) ?: return null }
    }

    private fun fitLine(pts: List<PointD>): Line {
        val mx = pts.sumOf { it.x } / pts.size
        val my = pts.sumOf { it.y } / pts.size
        val sxx = pts.sumOf { (it.x - mx) * (it.x - mx) }
        val syy = pts.sumOf { (it.y - my) * (it.y - my) }
        val sxy = pts.sumOf { (it.x - mx) * (it.y - my) }
        val angle = 0.5 * atan2(2 * sxy, sxx - syy)
        return Line(mx, my, cos(angle), sin(angle))
    }

    private fun intersect(a: Line, b: Line): PointD? {
        val det = a.dx * b.dy - a.dy * b.dx
        if (abs(det) < 0.2) return null
        val t = ((b.px - a.px) * b.dy - (b.py - a.py) * b.dx) / det
        return PointD(a.px + t * a.dx, a.py + t * a.dy)
    }

    /** Esquinas dentro de la foto y ángulos razonables para una hoja vista en perspectiva. */
    private fun isPlausible(q: List<PointD>, w: Int, h: Int): Boolean {
        val margin = 0.01 * max(w, h)
        if (q.any { it.x < -margin || it.y < -margin || it.x > w + margin || it.y > h + margin }) return false
        return q.indices.all { i ->
            val p = q[(i + 3) % 4]
            val c = q[i]
            val n = q[(i + 1) % 4]
            val dot = (p.x - c.x) * (n.x - c.x) + (p.y - c.y) * (n.y - c.y)
            val cosine = dot / (hypot(p.x - c.x, p.y - c.y) * hypot(n.x - c.x, n.y - c.y))
            abs(cosine) < 0.5 // entre 60° y 120°
        }
    }

    /** Mayor desviación (en grados) de un lado respecto a la horizontal o la vertical. */
    private fun maxTilt(q: List<PointD>): Double = q.indices.maxOf { i ->
        val a = q[i]
        val b = q[(i + 1) % 4]
        val dx = abs(b.x - a.x)
        val dy = abs(b.y - a.y)
        Math.toDegrees(atan2(min(dx, dy), max(dx, dy)))
    }

    // ------------------------------------------------------------------ inclinación del texto

    /**
     * Inclinación en grados de las líneas de texto o tablas (positiva = giradas en sentido horario),
     * o null si no hay una dirección clara. Para enderezar hay que girar la imagen el ángulo contrario.
     */
    fun textSkew(img: GrayImage, maxAngle: Double = MAX_SKEW): Double? {
        val ink = inkPoints(img)
        if (ink.x.size < MIN_INK) return null
        val bins = Math.ceil(hypot(img.width.toDouble(), img.height.toDouble())).toInt() + 6
        val hist = DoubleArray(bins)

        fun search(sideways: Boolean): Pair<Double, Double>? {
            fun score(angle: Double) = profileScore(ink, angle, sideways, hist)
            val steps = (maxAngle / COARSE_STEP).toInt()
            val angles = DoubleArray(2 * steps + 1) { (it - steps) * COARSE_STEP }
            val scores = DoubleArray(angles.size) { score(angles[it]) }
            val peak = scores.indices.maxByOrNull { scores[it] }!!
            if (peak == 0 || peak == scores.lastIndex) return null // el máximo real puede estar fuera
            var best = angles[peak]
            var bestScore = scores[peak]
            for ((range, step) in listOf(COARSE_STEP to 0.1, 0.1 to 0.02)) {
                val center = best
                val n = Math.round(range / step).toInt()
                for (i in -n..n) {
                    val candidate = center + i * step
                    val value = score(candidate)
                    if (value > bestScore) {
                        bestScore = value
                        best = candidate
                    }
                }
            }
            val median = scores.sortedArray()[scores.size / 2]
            return best to bestScore / max(median, 1e-9)
        }

        // La página puede estar apaisada: se prueba con líneas horizontales y verticales.
        val result = listOfNotNull(search(false), search(true)).maxByOrNull { it.second } ?: return null
        return result.first.takeIf { result.second >= MIN_CONFIDENCE }
    }

    private class Ink(val x: DoubleArray, val y: DoubleArray, val weight: DoubleArray)

    /** Píxeles más oscuros que su entorno (umbral local: aguanta sombras e iluminación desigual). */
    private fun inkPoints(img: GrayImage): Ink {
        val w = img.width
        val h = img.height
        val integral = LongArray((w + 1) * (h + 1))
        for (y in 0 until h) {
            var row = 0L
            for (x in 0 until w) {
                row += img.pixels[y * w + x]
                integral[(y + 1) * (w + 1) + x + 1] = integral[y * (w + 1) + x + 1] + row
            }
        }
        val r = max(6, max(w, h) / 60)
        val mx = w * 3 / 100
        val my = h * 3 / 100
        val found = IntArray(w * h)
        var n = 0
        for (y in my until h - my) for (x in mx until w - mx) {
            val x0 = max(0, x - r)
            val y0 = max(0, y - r)
            val x1 = min(w, x + r + 1)
            val y1 = min(h, y + r + 1)
            val sum = integral[y1 * (w + 1) + x1] - integral[y0 * (w + 1) + x1] -
                integral[y1 * (w + 1) + x0] + integral[y0 * (w + 1) + x0]
            val mean = sum.toDouble() / ((x1 - x0) * (y1 - y0))
            if (img.pixels[y * w + x] < mean * 0.85 - 5) found[n++] = y * w + x
        }
        val stride = max(1, n / MAX_INK)
        // Salto pseudoaleatorio pero determinista, para no crear patrones con las columnas.
        val random = java.util.Random(42)
        val picked = if (stride == 1) found.copyOf(n) else IntArray(n / stride) { found[it * stride + random.nextInt(stride)] }
        // Se reparte cada punto dentro de su píxel: alineados a la cuadrícula crearían un falso pico en 0°.
        val xs = DoubleArray(picked.size) { picked[it] % w + random.nextDouble() }
        val ys = DoubleArray(picked.size) { picked[it] / w + random.nextDouble() }
        // El peso baja poco a poco hacia los bordes: un corte brusco parecería una línea recta a 0°.
        fun fade(pos: Double, start: Int, size: Int): Double {
            val t = (min(pos - start, size - start - pos) / (0.1 * size)).coerceIn(0.0, 1.0)
            return t * t * (3 - 2 * t)
        }
        return Ink(xs, ys, DoubleArray(picked.size) { fade(xs[it], mx, w) * fade(ys[it], my, h) })
    }

    /**
     * Proyecta la tinta en la dirección dada. Cuando coincide con las líneas de texto, el perfil alterna
     * renglones llenos y huecos vacíos, y la suma de diferencias al cuadrado es máxima.
     */
    private fun profileScore(ink: Ink, angle: Double, sideways: Boolean, hist: DoubleArray): Double {
        val xs = ink.x
        val ys = ink.y
        hist.fill(0.0)
        val rad = angle * PI / 180
        val c = cos(rad)
        val s = sin(rad)
        val ax = if (sideways) c else -s
        val ay = if (sideways) s else c
        var lowest = Double.MAX_VALUE
        for (i in xs.indices) lowest = min(lowest, xs[i] * ax + ys[i] * ay)
        for (i in xs.indices) {
            val pos = xs[i] * ax + ys[i] * ay - lowest + 2
            val bin = pos.toInt()
            val f = pos - bin
            hist[bin] += (1 - f) * ink.weight[i]
            hist[bin + 1] += f * ink.weight[i]
        }
        // Suavizado 1-2-1 para que el ruido de píxel no tape los renglones.
        var total = 0.0
        var previous = 0.0
        for (i in 1 until hist.size - 1) {
            val smooth = (hist[i - 1] + 2 * hist[i] + hist[i + 1]) / 4
            total += (smooth - previous) * (smooth - previous)
            previous = smooth
        }
        return sqrt(total)
    }

    private const val MIN_PAPER_AREA = 0.25
    private const val MIN_CONTRAST = 45.0
    private const val MIN_QUAD_TILT = 0.4
    const val MAX_SKEW = 25.0
    private const val COARSE_STEP = 0.5
    private const val MIN_INK = 400
    private const val MAX_INK = 60_000
    private const val MIN_CONFIDENCE = 1.35
}
