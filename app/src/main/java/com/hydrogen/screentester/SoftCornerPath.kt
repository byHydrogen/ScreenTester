package com.hydrogen.screentester

import android.graphics.Matrix
import android.graphics.Path as AndroidPath
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.kyant.shapes.UnevenRoundedRectangle

// 柔弧：调用 kyant0/Shapes 的连续曲率轮廓（UnevenRoundedRectangle，默认 Continuous）。
// 四角各自 x/y 半径相等时一次调用库形状；不等时（校准车间 X/Y 修正）把库生成的单角轮廓
// 按 rx/ry 缩放后用路径并集拼成整圈。
internal fun buildSoftBorderPath(
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    rx: FloatArray,
    ry: FloatArray
): Path {
    val out = Path()
    val w = right - left
    val h = bottom - top
    if (w <= 0f || h <= 0f) return out
    val maxR = minOf(w, h) / 2f
    val density = Density(1f)

    fun libraryOutline(radii: FloatArray, size: Size): Outline =
        UnevenRoundedRectangle(
            topStart = radii[0].dp,
            topEnd = radii[1].dp,
            bottomEnd = radii[2].dp,
            bottomStart = radii[3].dp
        ).createOutline(size, LayoutDirection.Ltr, density)

    fun outlineToPath(outline: Outline, localW: Float, localH: Float): Path? = when (outline) {
        is Outline.Generic -> outline.path
        is Outline.Rounded -> Path().apply { addRoundRect(outline.roundRect) }
        is Outline.Rectangle -> Path().apply { addRect(Rect(0f, 0f, localW, localH)) }
    }

    val radiiX = FloatArray(4) { rx[it].coerceIn(0f, maxR) }
    val radiiY = FloatArray(4) { ry[it].coerceIn(0f, maxR) }
    val isotropic = (0 until 4).all { kotlin.math.abs(radiiX[it] - radiiY[it]) < 0.01f }

    if (isotropic) {
        if (radiiX.all { it <= 0f }) {
            out.addRect(Rect(left, top, right, bottom))
            return out
        }
        val local = outlineToPath(libraryOutline(radiiX, Size(w, h)), w, h) ?: return out
        out.addPath(local, Offset(left, top))
        return out
    }

    // 各角 x/y 半径不同：单角生成 + 缩放 + 并集（缩放后仍是库的连续曲率角）
    val perCornerMax = minOf(w, h) / 4f
    var result: AndroidPath? = null
    for (i in 0 until 4) {
        val rxI = radiiX[i].coerceAtMost(perCornerMax)
        val ryI = radiiY[i].coerceAtMost(perCornerMax)
        val r0 = minOf(rxI, ryI)
        if (r0 <= 0f) continue
        val sx = rxI / r0
        val sy = ryI / r0
        val localW = w / sx
        val localH = h / sy
        val radii = FloatArray(4)
        radii[i] = r0
        val local = outlineToPath(libraryOutline(radii, Size(localW, localH)), localW, localH) ?: continue
        val cornerPath = AndroidPath(local.asAndroidPath()).apply {
            transform(
                Matrix().apply {
                    setScale(sx, sy)
                    postTranslate(left, top)
                }
            )
        }
        val acc = result
        if (acc == null) {
            result = cornerPath
        } else {
            // 每个单角形状在其它角是直角（完整矩形），取交集才会削掉四个角
            acc.op(cornerPath, AndroidPath.Op.INTERSECT)
        }
    }
    val acc = result
    if (acc == null) {
        out.addRect(Rect(left, top, right, bottom))
    } else {
        out.asAndroidPath().set(acc)
    }
    return out
}
