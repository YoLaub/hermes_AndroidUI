package store.johnworld.famille.drawing

import java.io.ByteArrayInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.serialization.Serializable
import org.w3c.dom.Element

/** translate, rotate or scale, in the order written. */
@Serializable
data class Move(val kind: String, val values: List<Float>)

/** One shape of a dish, on a 100 x 100 square. Colours are 0xAARRGGBB; null means not painted. */
@Serializable
data class DrawnShape(
    val path: String,
    val fill: Long?,
    val stroke: Long?,
    val strokeWidth: Float,
    val alpha: Float,
    val evenOdd: Boolean,
    val moves: List<Move>,
)

private data class Paint(
    val fill: Long? = 0xFF000000,
    val stroke: Long? = null,
    val width: Float = 1f,
    val alpha: Float = 1f,
    val evenOdd: Boolean = false,
    val moves: List<Move> = emptyList(),
)

private val move = Regex("(translate|rotate|scale)\\(([^)]*)\\)")

/**
 * Reads the few shapes the relay lets through (`gaston/domain/dish_drawing.py`). Anything else is ignored, and an
 * unreadable drawing gives null: the dish then keeps its icon.
 */
fun parseDrawing(svg: String): List<DrawnShape>? {
    if ("<!" in svg) return null
    return runCatching {
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(ByteArrayInputStream(svg.toByteArray())).documentElement
        buildList { read(root, Paint(), this) }.ifEmpty { null }
    }.getOrNull()
}

private fun read(parent: Element, inherited: Paint, into: MutableList<DrawnShape>) {
    for (index in 0 until parent.childNodes.length) {
        val element = parent.childNodes.item(index) as? Element ?: continue
        val paint = element.paint(inherited)
        if (element.tagName == "g") {
            read(element, paint, into)
        } else {
            element.pathData()?.let {
                into += DrawnShape(it, paint.fill, paint.stroke, paint.width, paint.alpha, paint.evenOdd, paint.moves)
            }
        }
    }
}

private fun Element.value(name: String): String? = getAttribute(name).ifEmpty { null }
private fun Element.number(name: String): Float = value(name)?.toFloat() ?: 0f
private fun Element.paint(from: Paint) = Paint(
    fill = value("fill")?.let(::color).let { if (hasAttribute("fill")) it else from.fill },
    stroke = value("stroke")?.let(::color).let { if (hasAttribute("stroke")) it else from.stroke },
    width = value("stroke-width")?.toFloat() ?: from.width,
    alpha = from.alpha * (value("opacity")?.toFloat() ?: 1f).coerceIn(0f, 1f),
    evenOdd = value("fill-rule")?.let { it == "evenodd" } ?: from.evenOdd,
    moves = from.moves + move.findAll(value("transform").orEmpty()).map { found ->
        Move(found.groupValues[1], found.groupValues[2].trim().split(Regex("[\\s,]+")).map(String::toFloat))
    },
)

private fun color(text: String): Long? {
    if (text == "none") return null
    val digits = text.removePrefix("#").let { if (it.length == 3) it.map { c -> "$c$c" }.joinToString("") else it }
    return 0xFF000000 or digits.toLong(16)
}

private fun n(value: Float): String = if (value % 1f == 0f) value.toInt().toString() else value.toString()

private fun ellipse(cx: Float, cy: Float, rx: Float, ry: Float): String {
    val arc = "a${n(rx)},${n(ry)} 0 1,0"
    return "M${n(cx - rx)},${n(cy)}$arc ${n(2 * rx)},0$arc ${n(-2 * rx)},0Z"
}

private fun Element.pathData(): String? = when (tagName) {
    "path" -> value("d")
    "circle" -> ellipse(number("cx"), number("cy"), number("r"), number("r"))
    "ellipse" -> ellipse(number("cx"), number("cy"), number("rx"), number("ry"))
    "line" -> "M${n(number("x1"))},${n(number("y1"))}L${n(number("x2"))},${n(number("y2"))}"
    "polyline" -> value("points")?.let { "M$it" }
    "polygon" -> value("points")?.let { "M${it}Z" }
    "rect" -> rect(number("x"), number("y"), number("width"), number("height"),
        value("rx")?.toFloat() ?: number("ry"), value("ry")?.toFloat() ?: number("rx"))
    else -> null
}

private fun rect(x: Float, y: Float, width: Float, height: Float, wantedRx: Float, wantedRy: Float): String {
    val rx = wantedRx.coerceIn(0f, width / 2)
    val ry = wantedRy.coerceIn(0f, height / 2)
    if (rx == 0f || ry == 0f) return "M${n(x)},${n(y)}h${n(width)}v${n(height)}h${n(-width)}Z"
    val corner = "a${n(rx)},${n(ry)} 0 0,1"
    return "M${n(x + rx)},${n(y)}h${n(width - 2 * rx)}$corner ${n(rx)},${n(ry)}v${n(height - 2 * ry)}$corner ${n(-rx)},${n(ry)}" +
        "h${n(2 * rx - width)}$corner ${n(-rx)},${n(-ry)}v${n(2 * ry - height)}$corner ${n(rx)},${n(-ry)}Z"
}
