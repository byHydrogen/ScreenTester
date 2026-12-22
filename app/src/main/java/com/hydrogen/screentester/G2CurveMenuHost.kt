package com.hydrogen.screentester

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex

// G2 曲线菜单的共用状态：触发按钮录制、菜单开关/悬停行/收起信号/面板几何
class G2CurveMenuState internal constructor(
    internal val trigger: AnchoredMenuTriggerState,
    internal val geometry: AnchoredMenuGeometry
) {
    var open by mutableStateOf(false)
    var hoverIndex by mutableStateOf<Int?>(null)
    var closeToken by mutableIntStateOf(0)

    fun openMenu() {
        hoverIndex = null
        trigger.requestOpen()
        open = true
    }

    fun closeMenu() {
        if (open) closeToken++
    }
}

@Composable
fun rememberG2CurveMenuState(): G2CurveMenuState {
    val trigger = rememberAnchoredMenuTrigger()
    val geometry = remember { AnchoredMenuGeometry() }
    return remember(trigger, geometry) { G2CurveMenuState(trigger, geometry) }
}

// 菜单宿主：与校准车间共用同一套 G2CurveMenuPanel / AnchoredMenuLayer 交互
@Composable
fun G2CurveMenuHost(
    state: G2CurveMenuState,
    isG2Enabled: Boolean,
    g2Curvature: Float,
    g2CurveKind: String,
    modifier: Modifier = Modifier,
    handoffEnabled: Boolean = true,
    zIndex: Float = 100f,
    onSelect: (enabled: Boolean, curveKind: String, curvature: Float) -> Unit
) {
    if (!state.open) return
    AnchoredMenuLayer(
        trigger = state.trigger,
        onDismissed = {
            state.open = false
            state.hoverIndex = null
        },
        geometry = state.geometry,
        closeSignal = state.closeToken,
        handoffEnabled = handoffEnabled,
        modifier = modifier.fillMaxSize().zIndex(zIndex)
    ) { dismiss ->
        G2CurveMenuPanel(
            isG2Enabled = isG2Enabled,
            g2Curvature = g2Curvature,
            g2CurveKind = g2CurveKind,
            hoveredIndex = state.hoverIndex,
            onHover = { index -> state.hoverIndex = index },
            onDragY = { y -> state.geometry.dragY = y },
            onSelect = { enabled, curveKind, curvature ->
                onSelect(enabled, curveKind, curvature)
                dismiss()
            }
        )
    }
}

// 底部参数等展示用：G2柔弧 / G2标准 / G2贴角 / 普通圆角（不带“默认”）
internal fun g2CurveDisplayLabel(isG2Enabled: Boolean, curveKind: String, curvature: Float): String = when {
    !isG2Enabled -> "普通圆角"
    curveKind == ThemeSettings.G2_CURVE_SOFT -> "G2柔弧"
    else -> "G2${nearestG2Preset(curvature).label}"
}

// G2 曲线按钮：短按打开菜单；按住不松展开后上下滑动选档，松手落定（校准车间与 OOBE 共用）
@Composable
fun G2CurveButton(
    modifier: Modifier = Modifier,
    isG2Enabled: Boolean,
    g2CurveKind: String,
    g2Curvature: Float,
    containerColor: Color,
    contentColor: Color,
    menuState: G2CurveMenuState,
    onOpenMenu: () -> Unit,
    onHoverMenu: (Int?) -> Unit,
    onReleaseMenu: (Int?) -> Unit,
    onPositioned: (LayoutCoordinates) -> Unit = {}
) {
    val view = LocalView.current
    var g2ButtonRootTop by remember { mutableFloatStateOf(0f) }
    val currentLabel = if (g2CurveKind == ThemeSettings.G2_CURVE_SOFT) {
        "柔弧"
    } else {
        nearestG2Preset(g2Curvature).label
    }
    Box(modifier = modifier.onGloballyPositioned(onPositioned)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .anchoredMenuTrigger(menuState.trigger)
                .clip(G2Shapes.gridCard)
                .background(containerColor)
                .onGloballyPositioned { coords -> g2ButtonRootTop = coords.positionInRoot().y }
                .pointerInput(Unit) {
                    val densityScale = density
                    val touchSlop = viewConfiguration.touchSlop
                    val geometry = menuState.geometry
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val longPress = awaitLongPressOrCancellation(down.id)
                        if (longPress == null) {
                            // 未到长按：抬起算短按（打开菜单）；滑走/被吃则忽略
                            if (currentEvent.changes.none { it.pressed }) {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                onOpenMenu()
                            }
                            return@awaitEachGesture
                        }
                        // 长按展开：手指不松继续滑动选档
                        onOpenMenu()
                        geometry.dragY = 0f
                        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        var currentHover: Int? = null
                        var shownHover: Int? = null
                        var moved = false
                        var change: androidx.compose.ui.input.pointer.PointerInputChange? = longPress
                        while (change != null) {
                            if (!change.pressed) {
                                geometry.dragY = 0f
                                onReleaseMenu(currentHover)
                                if (currentHover != null) {
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                }
                                break
                            }
                            if (!moved && (change.position - down.position).getDistance() > touchSlop) {
                                moved = true
                            }
                            geometry.dragY = if (moved) change.position.y - down.position.y else 0f
                            currentHover = if (moved) {
                                g2MenuRowIndexAt(
                                    pointerRootY = g2ButtonRootTop + change.position.y,
                                    panelTopRootY = geometry.panelTopInRoot,
                                    density = densityScale
                                )
                            } else {
                                null
                            }
                            // 经过分隔线/滑到面板外时保留上一个高亮行，避免框闪一下
                            val hoverNow = currentHover
                            if (hoverNow != null && hoverNow != shownHover) {
                                shownHover = hoverNow
                                onHoverMenu(hoverNow)
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                            change.consume()
                            val event = awaitPointerEvent()
                            change = event.changes.firstOrNull { it.id == longPress.id }
                            if (change == null) {
                                geometry.dragY = 0f
                                onReleaseMenu(currentHover)
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            // 字号过大时按比例缩小，保证单行
            var g2TextSize by remember { mutableStateOf(13f) }
            Text(
                text = if (isG2Enabled) "G2:$currentLabel" else "G2:关",
                fontWeight = FontWeight.Bold,
                fontSize = g2TextSize.sp,
                color = contentColor,
                maxLines = 1,
                softWrap = false,
                onTextLayout = { result ->
                    if (result.hasVisualOverflow && g2TextSize > 8f) g2TextSize *= 0.9f
                }
            )
        }
    }
}
