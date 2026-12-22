package com.hydrogen.screentester

import android.content.Context
import android.graphics.Path
import android.graphics.RectF
import android.view.RoundedCorner
import android.view.WindowInsets
import androidx.compose.ui.graphics.asAndroidPath

/**
 * 屏幕边框路径的统一构建：测试页真实渲染与预览裁切共用。
 *
 * @param scale 半径与圆心数据的缩放系数：1f = 真机原尺寸；预览按比例传入。
 *              ⚠️ 自定义半径的存储单位是 px，必须一起乘 scale。
 * @param forClip true = 生成线条外缘的路径（供预览裁切）：矩形不外缩、半径多半线宽，整条线才不被切一半。
 */
internal fun buildScreenBorderPath(
    widthPx: Float,
    heightPx: Float,
    insets: WindowInsets?,
    thickness: Float,
    context: Context,
    scale: Float = 1f,
    forClip: Boolean = false
): Path {
    val path = Path()
    if (widthPx <= 0f || heightPx <= 0f) return path

    val adj = thickness / 2f
    val inset = if (forClip) 0f else adj
    val rect = RectF(inset, inset, widthPx - inset, heightPx - inset)

    if (ThemeSettings.useCustomRadius) {
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val isG2Enabled = ThemeSettings.isG2Enabled(prefs)
        val g2Curvature = ThemeSettings.normalizeG2Curvature(prefs.getFloat("g2_curvature", 0.45f))
        val g2CurveKind = ThemeSettings.loadG2CurveKind(prefs)

        fun r(base: Float, fix: Float) =
            ((base + fix).coerceAtLeast(0f)) * scale + (if (forClip) adj else 0f)

        val tlX = r(ThemeSettings.radiusTL, ThemeSettings.radiusTLX)
        val tlY = r(ThemeSettings.radiusTL, ThemeSettings.radiusTLY)
        val trX = r(ThemeSettings.radiusTR, ThemeSettings.radiusTRX)
        val trY = r(ThemeSettings.radiusTR, ThemeSettings.radiusTRY)
        val brX = r(ThemeSettings.radiusBR, ThemeSettings.radiusBRX)
        val brY = r(ThemeSettings.radiusBR, ThemeSettings.radiusBRY)
        val blX = r(ThemeSettings.radiusBL, ThemeSettings.radiusBLX)
        val blY = r(ThemeSettings.radiusBL, ThemeSettings.radiusBLY)

        if (isG2Enabled) {
            if (g2CurveKind == ThemeSettings.G2_CURVE_SOFT) {
                return buildSoftBorderPath(
                    rect.left, rect.top, rect.right, rect.bottom,
                    floatArrayOf(tlX, trX, brX, blX),
                    floatArrayOf(tlY, trY, brY, blY)
                ).asAndroidPath()
            }
            // G2 平滑：三次贝塞尔
            val p = 1.4f
            val c = g2Curvature
            path.moveTo(rect.left + p * tlX, rect.top)
            path.lineTo(rect.right - p * trX, rect.top)
            path.cubicTo(rect.right - c * trX, rect.top, rect.right, rect.top + c * trY, rect.right, rect.top + p * trY)
            path.lineTo(rect.right, rect.bottom - p * brY)
            path.cubicTo(rect.right, rect.bottom - c * brY, rect.right - c * brX, rect.bottom, rect.right - p * brX, rect.bottom)
            path.lineTo(rect.left + p * blX, rect.bottom)
            path.cubicTo(rect.left + c * blX, rect.bottom, rect.left, rect.bottom - c * blY, rect.left, rect.bottom - p * blY)
            path.lineTo(rect.left, rect.top + p * tlY)
            path.cubicTo(rect.left, rect.top + c * tlY, rect.left + c * tlX, rect.top, rect.left + p * tlX, rect.top)
            path.close()
        } else {
            // 普通圆角：四角半径 + X/Y 修正（椭圆角）
            path.addRoundRect(
                rect,
                floatArrayOf(tlX, tlY, trX, trY, brX, brY, blX, blY),
                Path.Direction.CW
            )
        }
    } else {
        when (ThemeSettings.autoBorderCurve) {
            AutoBorderCurve.SOFT -> {
                if (insets != null) {
                    val corners = intArrayOf(
                        RoundedCorner.POSITION_TOP_LEFT,
                        RoundedCorner.POSITION_TOP_RIGHT,
                        RoundedCorner.POSITION_BOTTOM_RIGHT,
                        RoundedCorner.POSITION_BOTTOM_LEFT
                    )
                    val radii = FloatArray(4) { i ->
                        val rc = insets.getRoundedCorner(corners[i])
                        (((rc?.radius?.toFloat() ?: 0f) * scale) - (if (forClip) 0f else adj)).coerceAtLeast(0f)
                    }
                    if (radii.any { it > 0f }) {
                        return buildSoftBorderPath(
                            rect.left, rect.top, rect.right, rect.bottom,
                            floatArrayOf(radii[0], radii[1], radii[2], radii[3]),
                            floatArrayOf(radii[0], radii[1], radii[2], radii[3])
                        ).asAndroidPath()
                    }
                }
                // 拿不到圆角半径时按旧版普通圆角兜底
                var systemR = (insets?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius?.toFloat() ?: 100f) * scale
                if (forClip) systemR += adj
                path.addRoundRect(rect, systemR, systemR, Path.Direction.CW)
            }
            AutoBorderCurve.G1 -> {
                if (insets != null) {
                    // G1：按系统各角圆心 + 半径画弧
                    val tl = insets.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)
                    val tr = insets.getRoundedCorner(RoundedCorner.POSITION_TOP_RIGHT)
                    val br = insets.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_RIGHT)
                    val bl = insets.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_LEFT)

                    val L = rect.left
                    val T = rect.top
                    val R = rect.right
                    val B = rect.bottom
                    val edgeAdj = rect.left // = thickness / 2f

                    fun cx(rc: RoundedCorner?, fallback: Float) = (rc?.center?.x?.toFloat() ?: fallback) * scale
                    fun cy(rc: RoundedCorner?, fallback: Float) = (rc?.center?.y?.toFloat() ?: fallback) * scale
                    fun rx(rc: RoundedCorner?) =
                        (((rc?.radius?.toFloat() ?: 100f) * scale) - (if (forClip) 0f else edgeAdj)).coerceAtLeast(0f)

                    val tlCX = cx(tl, L + 100f); val tlCY = cy(tl, T + 100f); val tlR = rx(tl)
                    val trCX = cx(tr, R - 100f); val trCY = cy(tr, T + 100f); val trR = rx(tr)
                    val brCX = cx(br, R - 100f); val brCY = cy(br, B - 100f); val brR = rx(br)
                    val blCX = cx(bl, L + 100f); val blCY = cy(bl, B - 100f); val blR = rx(bl)

                    path.moveTo(tlCX, T)
                    path.lineTo(trCX, T)
                    path.arcTo(trCX - trR, trCY - trR, trCX + trR, trCY + trR, 270f, 90f, false)
                    path.lineTo(R, brCY)
                    path.arcTo(brCX - brR, brCY - brR, brCX + brR, brCY + brR, 0f, 90f, false)
                    path.lineTo(blCX, B)
                    path.arcTo(blCX - blR, blCY - blR, blCX + blR, blCY + blR, 90f, 90f, false)
                    path.lineTo(L, tlCY)
                    path.arcTo(tlCX - tlR, tlCY - tlR, tlCX + tlR, tlCY + tlR, 180f, 90f, false)
                    path.close()
                } else {
                    var systemR = (insets?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius?.toFloat() ?: 100f) * scale
                    if (forClip) systemR += adj
                    path.addRoundRect(rect, systemR, systemR, Path.Direction.CW)
                }
            }
            AutoBorderCurve.LEGACY -> {
                // 旧版曲线，或拿不到 insets：普通圆角矩形
                var systemR = (insets?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius?.toFloat() ?: 100f) * scale
                if (forClip) systemR += adj
                path.addRoundRect(rect, systemR, systemR, Path.Direction.CW)
            }
        }
    }

    return path
}
