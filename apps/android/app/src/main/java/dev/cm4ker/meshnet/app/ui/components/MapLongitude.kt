package dev.cm4ker.meshnet.app.ui.components

internal fun wrapMapLongitude(lon: Double): Double = ((lon + 180.0) % 360.0 + 360.0) % 360.0 - 180.0

/** Shortest signed offset to the world copy closest to [center]. */
internal fun mapLongitudeDelta(center: Double, lon: Double): Double = wrapMapLongitude(lon - center)

internal data class MapLongitudeArc(val center: Double, val spanDegrees: Double)

/** The smallest arc enclosing the points is the complement of the largest empty arc. */
internal fun mapLongitudeArc(longitudes: List<Double>): MapLongitudeArc {
    require(longitudes.isNotEmpty())
    val sorted = longitudes.map(::wrapMapLongitude).sorted()
    var largestGap = -1.0
    var firstInside = sorted[0]
    for (index in sorted.indices) {
        val next = if (index == sorted.lastIndex) sorted[0] + 360.0 else sorted[index + 1]
        val gap = next - sorted[index]
        if (gap > largestGap) {
            largestGap = gap
            firstInside = next
        }
    }
    val span = (360.0 - largestGap).coerceIn(0.0, 360.0)
    return MapLongitudeArc(wrapMapLongitude(firstInside + span / 2.0), span)
}
