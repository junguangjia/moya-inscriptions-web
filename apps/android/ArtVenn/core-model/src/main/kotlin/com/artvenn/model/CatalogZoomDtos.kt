package com.artvenn.model

import java.net.URI
import kotlinx.serialization.Serializable

/** One opaque URL per row-major cell. URLs are never constructed from the grid coordinates. */
public data class CatalogZoomBlocks(
    public val width: Int,
    public val height: Int,
    public val edge: Int,
    public val overlap: Int,
    public val srcs: List<String>,
) {
    public val columns: Int get() = (width + edge - 1) / edge
    public val rows: Int get() = (height + edge - 1) / edge

    init {
        require(width in 1..8192 && height in 1..8192 && edge == 1024 && overlap == 2)
        require(srcs.size in 2..100 && srcs.size == columns * rows)
        srcs.forEach {
            it.requireHttpUri()
            require(URI(it).rawUserInfo == null)
        }
    }

    override fun toString(): String =
        "CatalogZoomBlocks(width=$width,height=$height,edge=$edge,overlap=$overlap,blocks=${srcs.size})"
}

/** OpenAPI uses number literals for the fixed edge and overlap. */
@Serializable
internal data class CatalogZoomBlocksWire(
    val width: Int,
    val height: Int,
    val edge: Double,
    val overlap: Double,
    val srcs: List<String>,
) {
    fun toBlocks(): CatalogZoomBlocks {
        require(edge == 1024.0 && overlap == 2.0)
        return CatalogZoomBlocks(width, height, edge.toInt(), overlap.toInt(), srcs)
    }
}
