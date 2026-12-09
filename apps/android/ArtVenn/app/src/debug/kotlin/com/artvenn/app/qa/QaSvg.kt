package com.artvenn.app.qa

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.Xml
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.PathParser
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader

/**
 * The SVG subset of the Web's demo media (docs/design-system/assets/demo/), drawn with the platform
 * canvas: `svg` with a viewBox, `g`, `rect` and `path`; solid colors and object-bounding-box
 * linear and radial gradients; fill, stroke, stroke width, line cap and dash array (inherited),
 * and element or group opacity. Filters are approximated: an element whose filter reads the
 * source graphic (the displacement of stone-detail.svg) is drawn unfiltered, and an element whose
 * filter only generates noise (the feTurbulence grain overlays) is omitted, since the platform has
 * no turbulence primitive. QA media only; the product never decodes SVG.
 */
object QaSvg {
    sealed interface Fill {
        data object None : Fill

        data class Solid(val argb: Int) : Fill

        data class Gradient(val id: String) : Fill
    }

    data class Style(
        val fill: Fill = Fill.Solid(BLACK),
        val stroke: Fill = Fill.None,
        val strokeWidth: Float = 1f,
        val strokeCap: Paint.Cap = Paint.Cap.BUTT,
        val dashes: List<Float>? = null,
    )

    sealed interface Element {
        val opacity: Float
    }

    data class Shape(val path: String, val style: Style, override val opacity: Float) : Element

    data class Group(val children: List<Element>, override val opacity: Float) : Element

    data class Stop(val offset: Float, val argb: Int)

    data class Gradient(val radial: Boolean, val stops: List<Stop>, val x1: Float, val y1: Float, val x2: Float, val y2: Float)

    data class Document(
        val width: Float,
        val height: Float,
        val minX: Float,
        val minY: Float,
        val elements: List<Element>,
        val gradients: Map<String, Gradient>,
        val omitted: Int,
    )

    private const val BLACK = 0xFF000000.toInt()

    private class Node(val name: String, val attributes: Map<String, String>, val children: MutableList<Node> = mutableListOf())

    fun parse(text: String): Document {
        val parser = Xml.newPullParser()
        parser.setInput(StringReader(text))
        val stack = ArrayDeque<Node>()
        var root: Node? = null
        while (true) {
            when (parser.next()) {
                XmlPullParser.START_TAG -> {
                    val attributes = (0 until parser.attributeCount).associate { parser.getAttributeName(it) to parser.getAttributeValue(it) }
                    val node = Node(parser.name, attributes)
                    stack.lastOrNull()?.children?.add(node) ?: run { root = node }
                    stack.addLast(node)
                }
                XmlPullParser.END_TAG -> stack.removeLast()
                XmlPullParser.END_DOCUMENT -> break
            }
        }
        val svg = requireNotNull(root?.takeIf { it.name == "svg" }) { "Not an SVG document" }
        val box = requireNotNull(svg.attributes["viewBox"]) { "The SVG has no viewBox" }.trim().split(Regex("[\\s,]+")).map(String::toFloat)
        require(box.size == 4 && box[2] > 0 && box[3] > 0) { "Invalid viewBox" }

        val gradients = LinkedHashMap<String, Gradient>()
        val filters = HashMap<String, Boolean>()
        fun collect(node: Node) {
            val id = node.attributes["id"]
            when (node.name) {
                "linearGradient", "radialGradient" -> if (id != null) gradients[id] = gradient(node)
                // Whether the filter reads the element itself (SourceGraphic) or only generates noise.
                "filter" -> if (id != null) filters[id] = node.children.any { it.attributes["in"] == "SourceGraphic" }
            }
            node.children.forEach(::collect)
        }
        collect(svg)

        var omitted = 0
        fun elements(nodes: List<Node>, inherited: Style): List<Element> = nodes.mapNotNull { node ->
            if (node.name != "g" && node.name != "path" && node.name != "rect") return@mapNotNull null
            val filter = reference(node.attributes["filter"])
            if (filter != null && filters[filter] != true) {
                omitted++
                return@mapNotNull null
            }
            val style = style(node.attributes, inherited)
            val opacity = node.attributes["opacity"]?.toFloat()?.coerceIn(0f, 1f) ?: 1f
            when (node.name) {
                "g" -> Group(elements(node.children, style), opacity)
                "rect" -> {
                    val x = node.attributes["x"]?.toFloat() ?: 0f
                    val y = node.attributes["y"]?.toFloat() ?: 0f
                    val w = node.attributes["width"]?.toFloat() ?: 0f
                    val h = node.attributes["height"]?.toFloat() ?: 0f
                    Shape("M$x ${y}h${w}v${h}h${-w}z", style, opacity)
                }
                else -> Shape(node.attributes["d"].orEmpty(), style, opacity)
            }
        }
        return Document(box[2], box[3], box[0], box[1], elements(svg.children, Style()), gradients, omitted)
    }

    private fun gradient(node: Node): Gradient {
        val radial = node.name == "radialGradient"
        val stops = node.children.filter { it.name == "stop" }.map { stop ->
            Stop(fraction(stop.attributes["offset"]) ?: 0f, color(stop.attributes["stop-color"]) ?: BLACK)
        }
        val a = node.attributes
        return if (radial) {
            // cx, cy and r (objectBoundingBox defaults 50 %), kept in x1, y1 and x2.
            Gradient(true, stops, fraction(a["cx"]) ?: 0.5f, fraction(a["cy"]) ?: 0.5f, fraction(a["r"]) ?: 0.5f, 0f)
        } else {
            Gradient(false, stops, fraction(a["x1"]) ?: 0f, fraction(a["y1"]) ?: 0f, fraction(a["x2"]) ?: 1f, fraction(a["y2"]) ?: 0f)
        }
    }

    private fun style(attributes: Map<String, String>, inherited: Style): Style = inherited.copy(
        fill = attributes["fill"]?.let(::paint) ?: inherited.fill,
        stroke = attributes["stroke"]?.let(::paint) ?: inherited.stroke,
        strokeWidth = attributes["stroke-width"]?.toFloat() ?: inherited.strokeWidth,
        strokeCap = when (attributes["stroke-linecap"]) {
            "square" -> Paint.Cap.SQUARE
            "round" -> Paint.Cap.ROUND
            "butt" -> Paint.Cap.BUTT
            else -> inherited.strokeCap
        },
        dashes = attributes["stroke-dasharray"]?.let { value ->
            val numbers = value.trim().split(Regex("[\\s,]+")).map(String::toFloat)
            if (numbers.size % 2 == 1) numbers + numbers else numbers
        } ?: inherited.dashes,
    )

    private fun paint(value: String): Fill = when {
        value == "none" -> Fill.None
        value.startsWith("url(") -> reference(value)?.let { Fill.Gradient(it) } ?: Fill.None
        else -> color(value)?.let { Fill.Solid(it) } ?: Fill.None
    }

    private fun reference(value: String?): String? = value?.trim()?.removePrefix("url(#")?.removeSuffix(")")?.takeIf { value.trim().startsWith("url(#") }

    private fun fraction(value: String?): Float? = value?.trim()?.let { if (it.endsWith("%")) it.dropLast(1).toFloat() / 100f else it.toFloat() }

    /** `#rgb` or `#rrggbb`. */
    fun color(value: String?): Int? {
        val hex = value?.trim()?.removePrefix("#")?.takeIf { value.trim().startsWith("#") } ?: return null
        val full = when (hex.length) {
            3 -> hex.map { "$it$it" }.joinToString("")
            6 -> hex
            else -> return null
        }
        return (0xFF000000 or full.toLong(16)).toInt()
    }

    /** Draw [document] onto [canvas], whose current matrix maps the viewBox to the bitmap. */
    fun draw(document: Document, canvas: Canvas) {
        canvas.translate(-document.minX, -document.minY)
        document.elements.forEach { draw(it, document, canvas) }
    }

    private fun draw(element: Element, document: Document, canvas: Canvas) {
        val layered = element.opacity < 1f
        if (layered) canvas.saveLayerAlpha(null, (element.opacity * 255).toInt())
        when (element) {
            is Group -> element.children.forEach { draw(it, document, canvas) }
            is Shape -> {
                val path: Path = PathParser().parsePathString(element.path).toPath().asAndroidPath()
                val bounds = RectF().also { path.computeBounds(it, true) }
                paintFor(element.style.fill, bounds, document)?.let { fill ->
                    fill.style = Paint.Style.FILL
                    canvas.drawPath(path, fill)
                }
                paintFor(element.style.stroke, bounds, document)?.let { stroke ->
                    stroke.style = Paint.Style.STROKE
                    stroke.strokeWidth = element.style.strokeWidth
                    stroke.strokeCap = element.style.strokeCap
                    element.style.dashes?.let { stroke.pathEffect = DashPathEffect(it.toFloatArray(), 0f) }
                    canvas.drawPath(path, stroke)
                }
            }
        }
        if (layered) canvas.restore()
    }

    private fun paintFor(fill: Fill, bounds: RectF, document: Document): Paint? {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        when (fill) {
            Fill.None -> return null
            is Fill.Solid -> paint.color = fill.argb
            is Fill.Gradient -> {
                val gradient = document.gradients[fill.id] ?: return null
                if (gradient.stops.isEmpty()) return null
                val colors = gradient.stops.map { it.argb }.toIntArray()
                val offsets = gradient.stops.map { it.offset }.toFloatArray()
                // Defined in the unit square of the element's bounding box (objectBoundingBox).
                val shader = if (gradient.radial) {
                    RadialGradient(gradient.x1, gradient.y1, gradient.x2.coerceAtLeast(MIN_RADIUS), colors, offsets, Shader.TileMode.CLAMP)
                } else {
                    LinearGradient(gradient.x1, gradient.y1, gradient.x2, gradient.y2, colors, offsets, Shader.TileMode.CLAMP)
                }
                shader.setLocalMatrix(
                    Matrix().apply {
                        setScale(bounds.width(), bounds.height())
                        postTranslate(bounds.left, bounds.top)
                    },
                )
                paint.shader = shader
            }
        }
        return paint
    }

    private const val MIN_RADIUS = 0.0001f
}
