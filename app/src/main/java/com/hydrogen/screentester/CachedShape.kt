package com.hydrogen.screentester

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

// 按尺寸缓存 Outline 的 Shape 包装（kyant Capsule 每次 createOutline 都会重建 Path）
class CachedShape(private val delegate: Shape) : Shape {
    private var cachedSize: Size? = null
    private var cachedOutline: Outline? = null

    override fun createOutline(
        size: Size, layoutDirection: LayoutDirection, density: Density
    ): Outline {
        if (cachedSize == size && cachedOutline != null) return cachedOutline!!
        val outline = delegate.createOutline(size, layoutDirection, density)
        cachedSize = size
        cachedOutline = outline
        return outline
    }
}
