package com.jfdedit3.xnative.reader

/** Bounds post previews on tablets and landscape without cropping the original media.
 *  A single tall image uses its own width; a multi-media row keeps equal-width cells.
 *  ContentScale.Fit handles even unusually wide or tall originals inside these bounds.
 */
internal fun previewSize(availableWidth: Float, aspectRatio: Float, single: Boolean): Pair<Float, Float> {
    val available = availableWidth.takeIf { it.isFinite() && it > 0f } ?: 1f
    val ratio = aspectRatio.takeIf { it.isFinite() && it > 0f } ?: 16f / 9f
    val maxWidth = available.coerceAtMost(680f)
    val maxHeight = if (single) 460f else 300f
    val height = (maxWidth / ratio).coerceIn(1f, maxHeight)
    val width = if (single) (height * ratio).coerceIn(1f, maxWidth.coerceAtLeast(1f)) else maxWidth
    return width to height
}
