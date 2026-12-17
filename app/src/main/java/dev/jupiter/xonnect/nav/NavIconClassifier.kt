package dev.jupiter.xonnect.nav

import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import dev.jupiter.xonnect.protocol.ManeuverResolver
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sqrt

data class IconClassification(
    val pictogramId: Int,
    val source: String,
    val detail: String = "",
)

/**
 * Turn-by-turn arrow icon classifier combining:
 * 1. Exact cosine-similarity template matching against installed Google Maps `maneuver_*` drawables
 *    (adapted from `aiyu-ayaan/RideLink` `ManeuverIcon`/`MapsTurnIcons`).
 * 2. Pure geometric & topological shape analysis (`TVSRideCompanion/ArrowGridClassifier` +
 *    `TVS-Ronin-App/MapsIcon` hole/leg/centroid analysis) for Maps updates or other nav apps.
 *
 * All core pixel math in this object is free of Android framework types so it can run directly in JVM unit tests.
 */
object NavIconClassifier {

    const val TEMPLATE_GRID_SIZE = 24
    const val MIN_TEMPLATE_SIMILARITY = 0.85f

    data class Template(
        val name: String,
        val pictogramId: Int,
        val grid: FloatArray,
    )

    data class TemplateMatch(
        val name: String,
        val pictogramId: Int,
        val score: Float,
    )

    /**
     * Converts ARGB pixels into a cropped [gridSize] x [gridSize] foreground ink grid (`0f..1f`),
     * handling both transparent vector icons and opaque colored discs (like Maps dark/colored tiles).
     */
    fun extractInkGrid(
        argb: IntArray,
        width: Int,
        height: Int,
        gridSize: Int = TEMPLATE_GRID_SIZE,
    ): FloatArray? {
        if (width <= 0 || height <= 0 || argb.size < width * height) return null
        val bg = argb[0]
        val bgTransparent = (bg ushr 24) < 128
        val ink = FloatArray(width * height) { i ->
            val p = argb[i]
            if (bgTransparent) {
                (p ushr 24) / 255f
            } else {
                max(
                    max(abs(ch(p, 16) - ch(bg, 16)), abs(ch(p, 8) - ch(bg, 8))),
                    abs(ch(p, 0) - ch(bg, 0)),
                ) / 255f
            }
        }

        var x0 = width
        var y0 = height
        var x1 = -1
        var y1 = -1
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (ink[y * width + x] > 0.2f) {
                    if (x < x0) x0 = x
                    if (x > x1) x1 = x
                    if (y < y0) y0 = y
                    if (y > y1) y1 = y
                }
            }
        }
        if (x1 < 0) return null

        val side = max(x1 - x0 + 1, y1 - y0 + 1).toFloat()
        val sx = (x0 + x1 + 1) / 2f - side / 2f
        val sy = (y0 + y1 + 1) / 2f - side / 2f
        val cell = side / gridSize
        val out = FloatArray(gridSize * gridSize)
        for (gy in 0 until gridSize) {
            for (gx in 0 until gridSize) {
                val ax = floor(sx + gx * cell).toInt()
                val bx = ceil(sx + (gx + 1) * cell).toInt()
                val ay = floor(sy + gy * cell).toInt()
                val by = ceil(sy + (gy + 1) * cell).toInt()
                var sum = 0f
                for (y in ay until by) {
                    for (x in ax until bx) {
                        if (x in 0 until width && y in 0 until height) {
                            sum += ink[y * width + x]
                        }
                    }
                }
                out[gy * gridSize + gx] = sum / max(1, (bx - ax) * (by - ay))
            }
        }
        return out
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size) return 0f
        var dot = 0f
        var na = 0f
        var nb = 0f
        for (i in a.indices) {
            dot += a[i] * b[i]
            na += a[i] * a[i]
            nb += b[i] * b[i]
        }
        return if (na == 0f || nb == 0f) 0f else dot / sqrt(na * nb)
    }

    fun matchTemplates(grid: FloatArray, templates: List<Template>): TemplateMatch? {
        var best: TemplateMatch? = null
        for (t in templates) {
            val score = cosineSimilarity(grid, t.grid)
            if (best == null || score > best.score) {
                best = TemplateMatch(t.name, t.pictogramId, score)
            }
        }
        return best?.takeIf { it.score >= MIN_TEMPLATE_SIMILARITY }
    }

    /**
     * Pure geometric & topological classifier for rendered notification arrow bitmaps.
     * Supports white-on-disc arrows, solid opaque arrows, roundabouts (enclosed hole),
     * destination pins (hole containing floating dot), U-turns (two bottom legs + horizontal shift),
     * and centroid-angle turns (straight / slight / normal / sharp left & right).
     */
    fun classifyShapeFromArgb(argb: IntArray, width: Int, height: Int): Int? {
        if (width < 8 || height < 8 || argb.size < width * height) return null

        // First downsample to 24x24 mask via extractInkGrid for crisp topological checks,
        // and also track light/bright foreground pixels vs disc background.
        val sampleSize = 24
        val fg = Array(sampleSize) { BooleanArray(sampleSize) }
        val faint = Array(sampleSize) { BooleanArray(sampleSize) }

        val bg = argb[0]
        val bgAlpha = bg ushr 24
        val bgTransparent = bgAlpha < 48

        var brightCount = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                val p = argb[y * width + x]
                val a = p ushr 24
                if (a >= 140 && ch(p, 16) > 175 && ch(p, 8) > 175 && ch(p, 0) > 175) {
                    brightCount++
                }
            }
        }
        val preferBrightOverDisc = !bgTransparent && brightCount >= (width * height) / 25

        var fgCount = 0
        for (gy in 0 until sampleSize) {
            val sy = ((gy + 0.5f) * height / sampleSize).toInt().coerceIn(0, height - 1)
            for (gx in 0 until sampleSize) {
                val sx = ((gx + 0.5f) * width / sampleSize).toInt().coerceIn(0, width - 1)
                val p = argb[sy * width + sx]
                val a = p ushr 24
                val isFg = when {
                    bgTransparent -> a >= 120
                    preferBrightOverDisc -> a >= 120 && ch(p, 16) > 170 && ch(p, 8) > 170 && ch(p, 0) > 170
                    else -> {
                        val diff = abs(ch(p, 16) - ch(bg, 16)) + abs(ch(p, 8) - ch(bg, 8)) + abs(ch(p, 0) - ch(bg, 0))
                        a >= 120 && diff > 90
                    }
                }
                val isFaint = when {
                    bgTransparent -> a >= 40
                    preferBrightOverDisc -> a >= 40 && (ch(p, 16) > 95 && ch(p, 8) > 95 && ch(p, 0) > 95)
                    else -> {
                        val diff = abs(ch(p, 16) - ch(bg, 16)) + abs(ch(p, 8) - ch(bg, 8)) + abs(ch(p, 0) - ch(bg, 0))
                        a >= 40 && diff > 40
                    }
                }
                fg[gy][gx] = isFg
                faint[gy][gx] = isFaint || isFg
                if (isFg) fgCount++
            }
        }
        if (fgCount < 10) return null

        var minX = sampleSize
        var maxX = -1
        var minY = sampleSize
        var maxY = -1
        val pts = ArrayList<Pair<Int, Int>>(fgCount)
        for (y in 0 until sampleSize) {
            for (x in 0 until sampleSize) {
                if (fg[y][x]) {
                    pts += x to y
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX - minX < 2 && maxY - minY < 2) return null

        // Flood-fill outside background on faint mask to detect closed rings (roundabout / pin)
        val outside = Array(sampleSize) { BooleanArray(sampleSize) }
        val stack = ArrayDeque<Int>()
        for (x in 0 until sampleSize) {
            stack += x
            stack += (sampleSize - 1) * sampleSize + x
        }
        for (y in 0 until sampleSize) {
            stack += y * sampleSize
            stack += y * sampleSize + (sampleSize - 1)
        }
        while (stack.isNotEmpty()) {
            val idx = stack.removeLast()
            val x = idx % sampleSize
            val y = idx / sampleSize
            if (outside[y][x] || faint[y][x]) continue
            outside[y][x] = true
            if (x > 0) stack += idx - 1
            if (x < sampleSize - 1) stack += idx + 1
            if (y > 0) stack += idx - sampleSize
            if (y < sampleSize - 1) stack += idx + sampleSize
        }

        var holeCells = 0
        for (y in 0 until sampleSize) {
            for (x in 0 until sampleSize) {
                if (!faint[y][x] && !outside[y][x]) holeCells++
            }
        }
        if (holeCells >= 4) {
            var hasFloatingIsland = false
            val seen = Array(sampleSize) { BooleanArray(sampleSize) }
            for (sy in 0 until sampleSize) {
                for (sx in 0 until sampleSize) {
                    if (!fg[sy][sx] || seen[sy][sx]) continue
                    var compSize = 0
                    var touchesOutside = false
                    var touchesHole = false
                    stack.clear()
                    stack += sy * sampleSize + sx
                    while (stack.isNotEmpty()) {
                        val idx = stack.removeLast()
                        val x = idx % sampleSize
                        val y = idx / sampleSize
                        if (!fg[y][x]) {
                            if (outside[y][x]) touchesOutside = true else touchesHole = true
                            continue
                        }
                        if (seen[y][x]) continue
                        seen[y][x] = true
                        compSize++
                        if (x > 0) stack += idx - 1
                        if (x < sampleSize - 1) stack += idx + 1
                        if (y > 0) stack += idx - sampleSize
                        if (y < sampleSize - 1) stack += idx + sampleSize
                    }
                    if (touchesHole && !touchesOutside && compSize < fgCount / 4) {
                        hasFloatingIsland = true
                    }
                }
            }
            return if (hasFloatingIsland) ManeuverResolver.ARRIVED else ManeuverResolver.ROUNDABOUT_STRAIGHT
        }

        // Open-ring roundabout fallback: some Maps SVGs leave a tiny exit gap in the ring,
        // letting outside flood-fill enter the center. Detect ring topology via 4-quadrant
        // enclosure around the bounding-box core while keeping that inner core empty.
        val boxW = maxX - minX + 1
        val boxH = maxY - minY + 1
        if (fgCount >= 24 && boxW >= 10 && boxH >= 10 && kotlin.math.abs(boxW - boxH) <= max(3, max(boxW, boxH) / 3)) {
            val midX = (minX + maxX) / 2
            val midY = (minY + maxY) / 2
            var coreTotal = 0
            var coreOn = 0
            for (y in (midY - 1)..(midY + 1)) {
                for (x in (midX - 1)..(midX + 1)) {
                    if (y in 0 until sampleSize && x in 0 until sampleSize) {
                        coreTotal++
                        if (fg[y][x]) coreOn++
                    }
                }
            }
            val topOn = (minY until midY).any { y -> ((midX - 2)..(midX + 2)).any { x -> x in minX..maxX && fg[y][x] } }
            val botOn = ((midY + 1)..maxY).any { y -> ((midX - 2)..(midX + 2)).any { x -> x in minX..maxX && fg[y][x] } }
            val leftOn = (minX until midX).any { x -> ((midY - 2)..(midY + 2)).any { y -> y in minY..maxY && fg[y][x] } }
            val rightOn = ((midX + 1)..maxX).any { x -> ((midY - 2)..(midY + 2)).any { y -> y in minY..maxY && fg[y][x] } }
            val coreHollow = coreTotal > 0 && coreOn <= 1
            if (coreHollow && topOn && botOn && leftOn && rightOn) {
                return ManeuverResolver.ROUNDABOUT_STRAIGHT
            }
        }

        // Check two distinct bottom stems -> U-turn vs straight/merge
        val thirdH = max(1, (maxY - minY) / 3)
        var bottomLegs = 0
        var prevLeg = false
        for (x in minX..maxX) {
            var anyOn = false
            for (y in (maxY - thirdH / 2)..maxY) {
                if (fg[y][x]) {
                    anyOn = true
                    break
                }
            }
            if (anyOn && !prevLeg) bottomLegs++
            prevLeg = anyOn
        }

        // Centroid-of-head vs centroid-of-tail direction angle (TVSRideCompanion/ArrowGridClassifier logic)
        val colCount = IntArray(sampleSize)
        val rowCount = IntArray(sampleSize)
        for ((x, y) in pts) {
            colCount[x]++
            rowCount[y]++
        }
        val colRun = longestThinRun(colCount, minX, maxX)
        val rowRun = longestThinRun(rowCount, minY, maxY)
        val vertical = rowRun > colRun || (rowRun == colRun && (maxY - minY) >= (maxX - minX))

        val (head, tail) = if (vertical) {
            val top = pts.filter { it.second * 3 <= minY * 2 + maxY }
            val bottom = pts.filter { it.second * 3 >= maxY * 2 + minY }
            if (top.size >= bottom.size) top to bottom else bottom to top
        } else {
            val left = pts.filter { it.first * 3 <= minX * 2 + maxX }
            val right = pts.filter { it.first * 3 >= maxX * 2 + minX }
            if (right.size >= left.size) right to left else left to right
        }

        if (head.isEmpty() || tail.isEmpty()) return ManeuverResolver.STRAIGHT

        val dx = (head.sumOf { it.first }.toDouble() / head.size) -
            (tail.sumOf { it.first }.toDouble() / tail.size)
        val dy = (head.sumOf { it.second }.toDouble() / head.size) -
            (tail.sumOf { it.second }.toDouble() / tail.size)

        val bw = max(1, maxX - minX + 1).toDouble()
        val bh = max(1, maxY - minY + 1).toDouble()

        fun avgX(yFrom: Int, yTo: Int): Double? {
            var sx = 0.0
            var c = 0
            for (y in yFrom.coerceIn(minY, maxY)..yTo.coerceIn(minY, maxY)) {
                for (x in minX..maxX) {
                    if (fg[y][x]) {
                        sx += x
                        c++
                    }
                }
            }
            return if (c == 0) null else sx / c
        }

        val stemX = avgX(maxY - max(1, bh.toInt() / 4), maxY) ?: (minX + maxX) / 2.0
        val lowerMidX = avgX(minY + bh.toInt() / 2, maxY - max(1, bh.toInt() / 4)) ?: stemX
        val upperCentroidX = avgX(minY, minY + max(1, bh.toInt() / 3)) ?: stemX

        if (bottomLegs >= 2 && abs(dx) >= 1.5) {
            return if (dx > 0) ManeuverResolver.U_TURN_RIGHT else ManeuverResolver.U_TURN_LEFT
        }

        // Check straight before turn checks
        val stemShift = (upperCentroidX - stemX) / bw
        val midShift = (lowerMidX - stemX) / bw
        if (abs(stemShift) < 0.10 && abs(midShift) < 0.10 && abs(dx) < 1.5) {
            return ManeuverResolver.STRAIGHT
        }

        // Measure maximum contiguous horizontal arm width in upper 60% vs diagonal shaft width.
        val upperEndY = minY + ((maxY - minY) * 0.60).toInt().coerceAtLeast(1)
        var maxUpperRowSpan = 0
        for (y in minY..upperEndY) {
            var rx0 = sampleSize
            var rx1 = -1
            for (x in minX..maxX) {
                if (fg[y][x]) {
                    if (x < rx0) rx0 = x
                    if (x > rx1) rx1 = x
                }
            }
            if (rx1 >= rx0) maxUpperRowSpan = max(maxUpperRowSpan, rx1 - rx0 + 1)
        }

        // Measure extreme horizontal reach relative to stem (`-` left, `+` right)
        val leftReach = (stemX - minX) / bw
        val rightReach = (maxX - stemX) / bw
        val turnRight = when {
            abs(upperCentroidX - stemX) >= 0.8 -> upperCentroidX > stemX
            abs(dx) >= 0.5 -> dx > 0
            else -> rightReach >= leftReach
        }

        // Sharp hook test: pixels far out on the turn side drop down below the upper half while vertically separated from stem.
        val turnSideExtremePoints = pts.filter { (x, _) ->
            if (turnRight) (x - stemX) >= bw * 0.35 else (stemX - x) >= bw * 0.35
        }
        val extremeAvgY = if (turnSideExtremePoints.isNotEmpty()) {
            turnSideExtremePoints.sumOf { it.second }.toDouble() / turnSideExtremePoints.size
        } else {
            minY.toDouble()
        }
        val isSharpHook = turnSideExtremePoints.size >= 4 &&
            ((extremeAvgY - minY) / bh) >= 0.45 &&
            maxUpperRowSpan < bw * 0.65

        if (isSharpHook) {
            return if (turnRight) ManeuverResolver.SHARP_RIGHT else ManeuverResolver.SHARP_LEFT
        }

        // 90-degree L-turn test: either wide horizontal arm (`>= 0.55 * bw`) OR vertical lower stem (`|midShift| < 0.14`)
        // combined with full side reach (`>= 0.45 * bw`). Diagonal slight turns have neither!
        val activeSideReach = if (turnRight) rightReach else leftReach
        val isFull90Turn = (maxUpperRowSpan / bw >= 0.55 && activeSideReach >= 0.45) ||
            (abs(midShift) < 0.14 && activeSideReach >= 0.50)

        if (isFull90Turn) {
            return if (turnRight) ManeuverResolver.RIGHT else ManeuverResolver.LEFT
        }

        // atan2(dx, -dy) fallback for slight diagonals / shallow angles
        val angleDeg = atan2(dx, -dy) / PI * 180.0
        val mag = abs(angleDeg)
        return when {
            mag <= 20.0 -> ManeuverResolver.STRAIGHT
            mag <= 62.0 -> if (turnRight) ManeuverResolver.SLIGHT_RIGHT else ManeuverResolver.SLIGHT_LEFT
            mag <= 118.0 -> if (turnRight) ManeuverResolver.RIGHT else ManeuverResolver.LEFT
            mag <= 158.0 -> if (turnRight) ManeuverResolver.SHARP_RIGHT else ManeuverResolver.SHARP_LEFT
            else -> if (turnRight) ManeuverResolver.U_TURN_RIGHT else ManeuverResolver.U_TURN_LEFT
        }
    }

    private fun longestThinRun(counts: IntArray, from: Int, to: Int): Int {
        var best = 0
        var run = 0
        for (i in from..to) {
            if (counts[i] in 1..4) {
                run++
                if (run > best) best = run
            } else {
                run = 0
            }
        }
        return best
    }

    fun pictogramForDrawableName(name: String): Int {
        val left = name.endsWith("left")
        val right = name.endsWith("right")
        return when {
            "roundabout" in name -> when {
                "u_turn" in name -> ManeuverResolver.ROUNDABOUT_U_TURN
                "sharp_left" in name -> ManeuverResolver.ROUNDABOUT_SHARP_LEFT
                "slight_left" in name -> ManeuverResolver.ROUNDABOUT_SLIGHT_LEFT
                "normal_left" in name || "_left" in name -> ManeuverResolver.ROUNDABOUT_SLIGHT_LEFT
                "sharp_right" in name -> ManeuverResolver.ROUNDABOUT_SHARP_RIGHT
                "slight_right" in name -> ManeuverResolver.ROUNDABOUT_SLIGHT_RIGHT
                "normal_right" in name || "_right" in name -> ManeuverResolver.ROUNDABOUT_RIGHT
                else -> ManeuverResolver.ROUNDABOUT_STRAIGHT
            }
            "destination" in name -> ManeuverResolver.ARRIVED
            "u_turn" in name -> if (right) ManeuverResolver.U_TURN_RIGHT else ManeuverResolver.U_TURN_LEFT
            "fork" in name -> if (left) ManeuverResolver.FORK_LEFT else ManeuverResolver.FORK_RIGHT
            "keep" in name -> if (left) ManeuverResolver.SLIGHT_LEFT else ManeuverResolver.SLIGHT_RIGHT
            "off_ramp" in name -> if (left) ManeuverResolver.EXIT_LEFT else ManeuverResolver.EXIT_RIGHT
            "on_ramp" in name -> if (left) ManeuverResolver.MERGE_LEFT else ManeuverResolver.MERGE_RIGHT
            "merge" in name -> if (left) ManeuverResolver.MERGE_LEFT else ManeuverResolver.MERGE_RIGHT
            "sharp" in name -> if (left) ManeuverResolver.SHARP_LEFT else ManeuverResolver.SHARP_RIGHT
            "slight" in name -> if (left) ManeuverResolver.SLIGHT_LEFT else ManeuverResolver.SLIGHT_RIGHT
            "normal" in name -> if (left) ManeuverResolver.LEFT else ManeuverResolver.RIGHT
            else -> ManeuverResolver.STRAIGHT
        }
    }

    val MAPS_DRAWABLES: List<String> = buildList {
        addAll(
            listOf(
                "depart", "destination", "destination_left", "destination_right", "destination_straight",
                "fork_left", "fork_right", "keep_left", "keep_right", "merge", "merge_left", "merge_right",
                "name_change", "straight", "u_turn_left", "u_turn_right",
                "roundabout_enter_ccw", "roundabout_enter_cw", "roundabout_exit_ccw", "roundabout_exit_cw",
            ),
        )
        for (kind in listOf("normal", "sharp", "slight")) {
            listOf("left", "right").forEach { add("turn_${kind}_$it") }
        }
        for (ramp in listOf("on_ramp", "off_ramp")) {
            for (kind in listOf("keep", "normal", "sharp", "slight", "u_turn")) {
                listOf("left", "right").forEach { add("${ramp}_${kind}_$it") }
            }
        }
        for (dir in listOf("ccw", "cw")) {
            add("roundabout_enter_and_exit_$dir")
            add("roundabout_enter_and_exit_${dir}_straight")
            add("roundabout_enter_and_exit_${dir}_u_turn")
            for (kind in listOf("normal", "sharp", "slight")) {
                listOf("left", "right").forEach { add("roundabout_enter_and_exit_${dir}_${kind}_$it") }
            }
        }
    }.map { "maneuver_$it" }

    private val SUFFIX_REGEX =
        Regex("""(_(\d+(dp|px)?|black|white|dark|light|night|day|vd|v\d+|rtl|ltr|filled|outline))+$""")

    fun canonicalDrawableName(entry: String): String? {
        val at = entry.indexOf("maneuver_").takeIf { it >= 0 } ?: return null
        return entry.substring(at).replace(SUFFIX_REGEX, "").takeIf { it.length > "maneuver_".length }
    }

    private fun ch(p: Int, shift: Int): Int = (p ushr shift) and 0xFF
}

/**
 * Android Notification Icon reader & cache for Google Maps (`com.google.android.apps.maps`) and
 * other turn-by-turn navigation apps.
 */
class MapsTurnIconReader(private val context: Context) {

    @Volatile
    private var templates: List<NavIconClassifier.Template> = emptyList()

    @Volatile
    private var templateLoadAttempts: Int = 0

    private var lastPixels: IntArray? = null
    private var lastWidth: Int = 0
    private var lastHeight: Int = 0
    private var lastResult: IconClassification? = null

    val templateCount: Int
        get() = templates.size

    @Synchronized
    fun warmUp(smallIcon: Icon? = null) {
        if (templates.isEmpty() && templateLoadAttempts < 3) {
            templateLoadAttempts++
            val loaded = loadMapsTemplates(smallIcon)
            if (loaded.isNotEmpty()) {
                templates = loaded
            }
        }
    }

    @Synchronized
    fun classify(
        packageName: String,
        largeIcon: Icon?,
        legacyLargeBitmap: Bitmap? = null,
        smallIcon: Icon? = null,
    ): IconClassification? {
        val bitmap = largeIcon?.let(::iconToBitmap) ?: legacyLargeBitmap?.let(::ensureArgbSoftware) ?: return null
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null

        val argb = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(argb, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        if (lastWidth == bitmap.width && lastHeight == bitmap.height && lastPixels?.contentEquals(argb) == true) {
            return lastResult
        }

        var result: IconClassification? = null
        if (packageName == MAPS_PACKAGE) {
            if (templates.isEmpty() && templateLoadAttempts < 3) {
                warmUp(smallIcon)
            }
            if (templates.isNotEmpty()) {
                val grid = NavIconClassifier.extractInkGrid(argb, bitmap.width, bitmap.height)
                val match = grid?.let { NavIconClassifier.matchTemplates(it, templates) }
                if (match != null) {
                    result = IconClassification(
                        pictogramId = match.pictogramId,
                        source = "maps_icon:%.2f".format(match.score),
                        detail = match.name.removePrefix("maneuver_"),
                    )
                }
            }
        }

        if (result == null) {
            val shapePicto = NavIconClassifier.classifyShapeFromArgb(argb, bitmap.width, bitmap.height)
            if (shapePicto != null) {
                result = IconClassification(
                    pictogramId = shapePicto,
                    source = "shape_grid",
                    detail = ManeuverResolver.labelFor(shapePicto),
                )
            }
        }

        lastPixels = argb
        lastWidth = bitmap.width
        lastHeight = bitmap.height
        lastResult = result
        return result
    }

    @Suppress("DiscouragedApi")
    private fun loadMapsTemplates(smallIcon: Icon?): List<NavIconClassifier.Template> {
        val res = runCatching { context.packageManager.getResourcesForApplication(MAPS_PACKAGE) }
            .getOrNull() ?: return emptyList()
        val named = NavIconClassifier.MAPS_DRAWABLES.mapNotNull { name ->
            val id = res.getIdentifier(name, "drawable", MAPS_PACKAGE)
            buildTemplate(res, name, id)
        }
        if (named.size >= NavIconClassifier.MAPS_DRAWABLES.size / 2) {
            return named
        }
        val scanned = scanBySmallIconHint(res, smallIcon)
        return if (scanned.size > named.size) scanned else named
    }

    private fun scanBySmallIconHint(res: Resources, smallIcon: Icon?): List<NavIconClassifier.Template> {
        val hint = smallIcon?.takeIf { it.type == Icon.TYPE_RESOURCE && it.resPackage == MAPS_PACKAGE }?.resId
            ?: return emptyList()
        if (runCatching { res.getResourceTypeName(hint) }.getOrNull() != "drawable") return emptyList()
        val base = hint and 0xFFFF0000.toInt()
        val found = LinkedHashMap<String, Int>()
        var misses = 0
        var entry = 0
        while (entry <= 0xFFFF && misses < 256) {
            val id = base or entry++
            val name = runCatching { res.getResourceEntryName(id) }.getOrNull()
            if (name == null) {
                misses++
                continue
            }
            misses = 0
            NavIconClassifier.canonicalDrawableName(name)?.let { found.putIfAbsent(it, id) }
        }
        return found.mapNotNull { (name, id) -> buildTemplate(res, name, id) }
    }

    private fun buildTemplate(res: Resources, name: String, id: Int): NavIconClassifier.Template? {
        if (id == 0) return null
        val drawable = runCatching { res.getDrawable(id, null) }.getOrNull() ?: return null
        val bmp = drawDrawable(drawable, 96, 96)
        val px = IntArray(96 * 96)
        bmp.getPixels(px, 0, 96, 0, 0, 96, 96)
        bmp.recycle()
        val grid = NavIconClassifier.extractInkGrid(px, 96, 96) ?: return null
        return NavIconClassifier.Template(
            name = name,
            pictogramId = NavIconClassifier.pictogramForDrawableName(name),
            grid = grid,
        )
    }

    private fun iconToBitmap(icon: Icon): Bitmap? {
        val drawable = runCatching { icon.loadDrawable(context) }.getOrNull() ?: return null
        val existing = (drawable as? BitmapDrawable)?.bitmap
        if (existing != null) return ensureArgbSoftware(existing)
        val w = drawable.intrinsicWidth.coerceIn(1, 256)
        val h = drawable.intrinsicHeight.coerceIn(1, 256)
        return drawDrawable(drawable, w, h)
    }

    private fun ensureArgbSoftware(bitmap: Bitmap): Bitmap? {
        if (bitmap.isRecycled) return null
        return if (bitmap.config == Bitmap.Config.HARDWARE || bitmap.config != Bitmap.Config.ARGB_8888) {
            runCatching { bitmap.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
        } else {
            bitmap
        }
    }

    private fun drawDrawable(drawable: Drawable, width: Int, height: Int): Bitmap =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bmp ->
            drawable.setBounds(0, 0, width, height)
            drawable.draw(Canvas(bmp))
        }

    private companion object {
        const val MAPS_PACKAGE = "com.google.android.apps.maps"
    }
}
