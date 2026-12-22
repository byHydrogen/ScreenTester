package com.hydrogen.screentester

import android.app.Activity
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.OrientationEventListener
import android.view.RoundedCorner
import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.hydrogen.screentester.ui.theme.ScreenTesterTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

private enum class RulerCalMode { CARD, RULER }

private val RULER_DECIMAL_REGEX = Regex("^\\d*\\.?\\d*$")

class RulerTestActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        if (savedInstanceState == null || !ThemeSettings.isLoaded) {
            ThemeSettings.loadConfig(this)
        }
        applyTestWindowSettings()

        setContent {
            ScreenTesterTheme {
                val view = LocalView.current
                val isDark = when (ThemeSettings.darkModeState) {
                    DarkModeConfig.FOLLOW_SYSTEM -> isSystemInDarkTheme()
                    DarkModeConfig.LIGHT -> false
                    DarkModeConfig.DARK -> true
                }
                if (!view.isInEditMode) {
                    SideEffect {
                        val window = (view.context as Activity).window
                        WindowInsetsControllerCompat(window, view).apply {
                            isAppearanceLightStatusBars = !isDark
                            isAppearanceLightNavigationBars = !isDark
                            window.isNavigationBarContrastEnforced = false
                            // 隐藏状态栏和底栏（边缘滑动可临时显示），控件与刻度仍通过 IgnoringVisibility 避让
                            hide(WindowInsetsCompat.Type.systemBars())
                            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                        }
                    }
                }

                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    RulerTestScreen(
                        isDark = isDark,
                        onBack = { finish() }
                    )
                }
            }
        }
    }
}

/**
 * 监听重力方向，只返回相对于当前窗口方向的旋转角度（用于旋转中央读数卡片、A/B 字母及刻度数字）。
 * 平放桌面(ORIENTATION_UNKNOWN)时保持当前角度不乱转；带防抖死区；走最短路径旋转。
 */
@Composable
private fun rememberGravityCardRotationDeg(): Float {
    val context = LocalContext.current
    val activity = context as? Activity
    val displayRotationDeg = when (activity?.display?.rotation) {
        Surface.ROTATION_90 -> 90
        Surface.ROTATION_180 -> 180
        Surface.ROTATION_270 -> 270
        else -> 0
    }
    val latestDisplayRot by rememberUpdatedState(displayRotationDeg)

    var snappedRelativeDeg by remember { mutableIntStateOf(0) }
    var continuousTargetDeg by remember { mutableFloatStateOf(0f) }

    DisposableEffect(context) {
        val listener = object : OrientationEventListener(context) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == ORIENTATION_UNKNOWN) return
                // 补偿窗口自身的旋转（平板横屏下同样保持正立）
                val rel = ((360 - orientation - latestDisplayRot) % 360 + 360) % 360
                val snapped = when {
                    rel <= 27 || rel >= 333 -> 0
                    rel in 63..117 -> 90
                    rel in 153..207 -> 180
                    rel in 243..297 -> 270
                    else -> snappedRelativeDeg
                }
                if (snapped != snappedRelativeDeg) {
                    snappedRelativeDeg = snapped
                    val delta = ((snapped - continuousTargetDeg) % 360f + 540f) % 360f - 180f
                    continuousTargetDeg += delta
                }
            }
        }
        if (listener.canDetectOrientation()) {
            listener.enable()
        }
        onDispose {
            listener.disable()
        }
    }

    val animatedDeg by animateFloatAsState(
        targetValue = continuousTargetDeg,
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "rulerReadoutGravityRot"
    )
    return animatedDeg
}

@Composable
private fun RulerTestScreen(
    isDark: Boolean,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val activity = context as? Activity

    // 取整屏物理边界像素（分屏模式下也能拿到真实屏幕分辨率）
    val metrics = context.resources.displayMetrics
    val fullBounds = activity?.windowManager?.maximumWindowMetrics?.bounds
    val shortPx = if (fullBounds != null) minOf(fullBounds.width(), fullBounds.height())
    else minOf(metrics.widthPixels, metrics.heightPixels)
    val longPx = if (fullBounds != null) maxOf(fullBounds.width(), fullBounds.height())
    else maxOf(metrics.widthPixels, metrics.heightPixels)

    val nativeMaxLongPx = remember(activity) {
        activity?.display?.supportedModes?.maxOfOrNull { maxOf(it.physicalWidth, it.physicalHeight) } ?: longPx
    }
    val isNonNativeRes = longPx != nativeMaxLongPx

    val baseYdpi = metrics.ydpi.takeIf { it.isFinite() && it > 80f } ?: metrics.densityDpi.toFloat()
    val basePxPerMm = baseYdpi / 25.4f

    // 分辨率变化自动换算：只要曾经手动校准过且屏幕长宽比一致，就按物理高度恒定自动缩放
    val savedCalPxPerMm = ThemeSettings.rulerCalPxPerMm
    val savedShortPx = ThemeSettings.rulerCalShortPx
    val savedLongPx = ThemeSettings.rulerCalLongPx
    val sameAspect = savedShortPx > 0 && savedLongPx > 0 &&
            abs((shortPx.toFloat() / longPx) - (savedShortPx.toFloat() / savedLongPx)) < 0.05f
    val isAspectMismatch = savedCalPxPerMm > 0f &&
            savedShortPx > 0 && savedLongPx > 0 &&
            !sameAspect
    LaunchedEffect(isAspectMismatch) {
        if (isAspectMismatch && ThemeSettings.rulerManualCalEnabled) {
            ThemeSettings.saveRulerManualCalEnabled(context, false)
        }
    }
    val isAutoScaledForRes = ThemeSettings.rulerManualCalEnabled &&
            savedCalPxPerMm > 0f &&
            sameAspect &&
            longPx != savedLongPx
    val effectiveSavedPxPerMm = when {
        savedCalPxPerMm <= 0f -> basePxPerMm
        isAutoScaledForRes -> savedCalPxPerMm * (longPx.toFloat() / savedLongPx.toFloat())
        else -> savedCalPxPerMm
    }

    val isManualCalActive = ThemeSettings.rulerManualCalEnabled && savedCalPxPerMm > 0f && !isAspectMismatch
    val pxPerMm = if (isManualCalActive) effectiveSavedPxPerMm else basePxPerMm
    val isInch = ThemeSettings.rulerUnitInch

    var isLocked by rememberSaveable { mutableStateOf(false) }
    var isCalibrating by rememberSaveable { mutableStateOf(false) }
    var activeCursor by rememberSaveable { mutableIntStateOf(1) } // 0 = 线 A, 1 = 线 B
    var calMode by rememberSaveable { mutableStateOf(RulerCalMode.CARD) }
    var calTargetCm by rememberSaveable { mutableIntStateOf(10) }

    // 即使状态栏/底栏已隐藏，仍读取它们原本的高度用于避让
    val statusBarTopPx = WindowInsets.statusBarsIgnoringVisibility.getTop(density).toFloat()
    val navBarBottomPx = WindowInsets.navigationBarsIgnoringVisibility.getBottom(density).toFloat()

    // 读取物理圆角半径（首帧未挂载时 post 再读一次，避免误落回默认值）
    var topCornerPx by remember(density) { mutableFloatStateOf(with(density) { 28.dp.toPx() }) }
    var bottomCornerPx by remember(density) { mutableFloatStateOf(with(density) { 28.dp.toPx() }) }
    LaunchedEffect(view, density) {
        val readCorners = {
            val insets = view.rootWindowInsets
            if (insets != null) {
                val tl = insets.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius ?: 0
                val tr = insets.getRoundedCorner(RoundedCorner.POSITION_TOP_RIGHT)?.radius ?: 0
                val bl = insets.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_LEFT)?.radius ?: 0
                val br = insets.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_RIGHT)?.radius ?: 0
                val maxTop = maxOf(tl, tr)
                val maxBot = maxOf(bl, br)
                if (maxTop > 0) topCornerPx = maxTop.toFloat()
                if (maxBot > 0) bottomCornerPx = maxBot.toFloat()
            }
        }
        readCorners()
        if (view.rootWindowInsets == null) {
            view.post { readCorners() }
        }
    }

    val rulerStartY = maxOf(statusBarTopPx, topCornerPx) + with(density) { 6.dp.toPx() }
    val rulerBottomSafePx = maxOf(navBarBottomPx, bottomCornerPx) + with(density) { 6.dp.toPx() }

    BackHandler(enabled = isCalibrating) {
        isCalibrating = false
    }

    AnimatedContent(
        targetState = isCalibrating,
        transitionSpec = {
            (fadeIn(tween(260, easing = FastOutSlowInEasing)) +
                    scaleIn(tween(260, easing = FastOutSlowInEasing), initialScale = 0.96f)) togetherWith
                    (fadeOut(tween(200, easing = FastOutSlowInEasing)) +
                            scaleOut(tween(200, easing = FastOutSlowInEasing), targetScale = 0.96f))
        },
        label = "rulerModeSwitch"
    ) { calibrating ->
        if (!calibrating) {
            RulerMainView(
                isDark = isDark,
                pxPerMm = pxPerMm,
                rulerStartY = rulerStartY,
                bottomSafePx = rulerBottomSafePx,
                isInch = isInch,
                isLocked = isLocked,
                showResWarning = !isManualCalActive && isNonNativeRes,
                activeCursor = activeCursor,
                onActiveCursorChange = { activeCursor = it },
                onToggleUnit = {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    ThemeSettings.saveRulerUnitInch(context, !isInch)
                },
                onToggleLock = {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    isLocked = !isLocked
                },
                onOpenCalibrate = {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    isCalibrating = true
                },
                onBack = {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onBack()
                }
            )
        } else {
            RulerCalibrationView(
                isDark = isDark,
                calMode = calMode,
                calTargetCm = calTargetCm,
                basePxPerMm = basePxPerMm,
                initialManualEnabled = ThemeSettings.rulerManualCalEnabled && !isAspectMismatch,
                savedCalPxPerMm = if (isAspectMismatch) basePxPerMm else effectiveSavedPxPerMm,
                isAutoScaledForRes = isAutoScaledForRes,
                rulerStartY = rulerStartY,
                statusBarTopPx = statusBarTopPx,
                bottomSafePx = navBarBottomPx,
                onModeChange = {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    calMode = it
                },
                onTargetCmChange = {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    calTargetCm = it
                },
                onCancel = {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    isCalibrating = false
                },
                onSave = { manualEnabled, pxVal, resetPending ->
                    view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                    if (resetPending) {
                        ThemeSettings.clearRulerCalibration(context)
                    } else {
                        ThemeSettings.saveRulerManualCalEnabled(context, manualEnabled)
                        if (manualEnabled) {
                            ThemeSettings.saveRulerCalibration(context, pxVal, shortPx, longPx)
                        }
                    }
                    isCalibrating = false
                }
            )
        }
    }
}

/**
 * 通用按住连发图标按钮：点按单步、按住 420ms 后长按震动并高速连续加减
 */
@Composable
private fun HoldRepeatIconButton(
    icon: ImageVector,
    contentDescription: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = MaterialTheme.colorScheme.primary,
    onStep: () -> Unit
) {
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val latestEnabled by rememberUpdatedState(enabled)
    val latestOnStep by rememberUpdatedState(onStep)

    Box(
        modifier = modifier
            .clip(CircleShape)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!latestEnabled) return@awaitEachGesture
                    down.consume()

                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    latestOnStep()

                    val repeatJob = scope.launch {
                        delay(420L)
                        if (!latestEnabled) return@launch
                        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        while (latestEnabled) {
                            latestOnStep()
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            delay(55L)
                        }
                    }

                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            change.consume()
                        }
                    } finally {
                        repeatJob.cancel()
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(18.dp),
            tint = if (enabled) tint else tint.copy(alpha = 0.35f)
        )
    }
}

@Composable
private fun RulerMainView(
    isDark: Boolean,
    pxPerMm: Float,
    rulerStartY: Float,
    bottomSafePx: Float,
    isInch: Boolean,
    isLocked: Boolean,
    showResWarning: Boolean,
    activeCursor: Int,
    onActiveCursorChange: (Int) -> Unit,
    onToggleUnit: () -> Unit,
    onToggleLock: () -> Unit,
    onOpenCalibrate: () -> Unit,
    onBack: () -> Unit
) {
    val view = LocalView.current
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val cardRotationDeg = rememberGravityCardRotationDeg()

    val tickMajorColor = MaterialTheme.colorScheme.onBackground
    val tickMidColor = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.78f)
    val tickMinorColor = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.45f)
    val primaryColor = MaterialTheme.colorScheme.primary
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
    val primaryContainerColor = MaterialTheme.colorScheme.primaryContainer
    val onPrimaryContainerColor = MaterialTheme.colorScheme.onPrimaryContainer
    val bandColor = primaryColor.copy(alpha = if (isDark) 0.14f else 0.10f)

    // cm ↔ in：先缩回边缘再拉长出来，两套刻度完全不重叠打架
    val inchProgress by animateFloatAsState(
        targetValue = if (isInch) 1f else 0f,
        animationSpec = tween(durationMillis = 460, easing = FastOutSlowInEasing),
        label = "rulerUnitProgress"
    )
    val metricScale = (1f - inchProgress * 2f).coerceIn(0f, 1f)
    val inchScale = (inchProgress * 2f - 1f).coerceIn(0f, 1f)

    val labelStyle = remember(tickMajorColor) {
        TextStyle(color = tickMajorColor, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
    // 预测量到 39 cm，大尺寸平板也能完整标注刻度
    val measuredNumbers = remember(labelStyle) {
        Array(40) { textMeasurer.measure("$it", labelStyle) }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val heightPx = with(density) { maxHeight.toPx() }
        val widthPx = with(density) { maxWidth.toPx() }
        val rulerEndY = (heightPx - bottomSafePx).coerceAtLeast(rulerStartY + 100f)

        val handleSize = 26.dp
        val handleSizePx = with(density) { handleSize.toPx() }
        val handleLaneOffsetPx = with(density) { 58.dp.toPx() }

        var cursorInitialized by remember { mutableStateOf(false) }
        var cursorAY by remember { mutableFloatStateOf(rulerStartY) }
        var cursorBY by remember { mutableFloatStateOf(rulerStartY + 100f) }
        var targetAY by remember { mutableFloatStateOf(rulerStartY) }
        var targetBY by remember { mutableFloatStateOf(rulerStartY + 100f) }
        var directLockA by remember { mutableStateOf(true) }
        var directLockB by remember { mutableStateOf(true) }

        LaunchedEffect(rulerStartY, rulerEndY, pxPerMm) {
            if (!cursorInitialized) {
                val initA = (rulerStartY + 10f * pxPerMm).coerceIn(rulerStartY, rulerEndY)
                val initB = (rulerStartY + 40f * pxPerMm).coerceIn(rulerStartY, rulerEndY)
                cursorAY = initA; targetAY = initA; directLockA = true
                cursorBY = initB; targetBY = initB; directLockB = true
                cursorInitialized = true
            } else {
                targetAY = targetAY.coerceIn(rulerStartY, rulerEndY)
                targetBY = targetBY.coerceIn(rulerStartY, rulerEndY)
                cursorAY = cursorAY.coerceIn(rulerStartY, rulerEndY)
                cursorBY = cursorBY.coerceIn(rulerStartY, rulerEndY)
            }
        }

        // 单协程指数追逐引擎（先快后慢，途中手指移动/反向实时追随绝不卡顿重启）
        LaunchedEffect(Unit) {
            val tauSeconds = 0.056f
            while (true) {
                snapshotFlow {
                    (!directLockA && abs(targetAY - cursorAY) > 0.01f) ||
                            (!directLockB && abs(targetBY - cursorBY) > 0.01f)
                }.first { it }

                var lastFrameNanos = 0L
                while (true) {
                    val done = withFrameNanos { now ->
                        val rawDt = if (lastFrameNanos == 0L) 1f / 60f
                        else (now - lastFrameNanos) / 1_000_000_000f
                        lastFrameNanos = now
                        val dt = rawDt.coerceIn(0.001f, 0.032f)
                        val alpha = (1.0 - kotlin.math.exp((-dt / tauSeconds).toDouble())).toFloat()

                        var allDone = true
                        if (!directLockA) {
                            val diff = targetAY - cursorAY
                            if (abs(diff) <= 0.75f) {
                                cursorAY = targetAY
                                directLockA = true
                            } else {
                                cursorAY += diff * alpha
                                allDone = false
                            }
                        }
                        if (!directLockB) {
                            val diff = targetBY - cursorBY
                            if (abs(diff) <= 0.75f) {
                                cursorBY = targetBY
                                directLockB = true
                            } else {
                                cursorBY += diff * alpha
                                allDone = false
                            }
                        }
                        allDone
                    }
                    if (done) break
                }
            }
        }

        val latestLocked by rememberUpdatedState(isLocked)
        val latestStartY by rememberUpdatedState(rulerStartY)
        val latestEndY by rememberUpdatedState(rulerEndY)
        val latestWidthPx by rememberUpdatedState(widthPx)
        val stepPxForHaptic = if (isInch) (pxPerMm * 25.4f) / 16f else pxPerMm
        val latestHapticStep by rememberUpdatedState(stepPxForHaptic)

        // 多点触控：两只手可同时分别拖动 A 线和 B 线，互不干扰
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        // key = pointerId.value, value = (target: 0=A / 1=B, grabOffsetPx)
                        val activePointers = mutableMapOf<Long, Pair<Int, Float>>()
                        var lastTick = floor(abs(cursorBY - cursorAY) / latestHapticStep).toInt()

                        while (true) {
                            val event = awaitPointerEvent()
                            if (latestLocked) {
                                activePointers.clear()
                                continue
                            }

                            var anyLockedMoved = false
                            for (change in event.changes) {
                                val pid = change.id.value
                                val existing = activePointers[pid]

                                if (!change.pressed) {
                                    activePointers.remove(pid)
                                    if (existing != null) change.consume()
                                    continue
                                }

                                if (existing == null) {
                                    val busyA = activePointers.values.any { it.first == 0 }
                                    val busyB = activePointers.values.any { it.first == 1 }
                                    if (busyA && busyB) continue

                                    val curA = cursorAY
                                    val curB = cursorBY
                                    val handleHitR = 30.dp.toPx()
                                    val distHandleA = (change.position - Offset(handleLaneOffsetPx, curA)).getDistance()
                                    val distHandleB = (change.position - Offset(latestWidthPx - handleLaneOffsetPx, curB)).getDistance()
                                    val distLineA = abs(change.position.y - curA)
                                    val distLineB = abs(change.position.y - curB)
                                    val directGrabThreshold = 36.dp.toPx()

                                    val target = when {
                                        busyA -> 1
                                        busyB -> 0
                                        distHandleA <= handleHitR && distHandleA <= distHandleB -> 0
                                        distHandleB <= handleHitR -> 1
                                        distLineA <= directGrabThreshold && distLineA <= distLineB -> 0
                                        distLineB <= directGrabThreshold -> 1
                                        change.position.x < latestWidthPx / 2f -> 0
                                        else -> 1
                                    }
                                    val isDirectGrab = if (target == 0) {
                                        distHandleA <= handleHitR || distLineA <= directGrabThreshold
                                    } else {
                                        distHandleB <= handleHitR || distLineB <= directGrabThreshold
                                    }

                                    val grabOffset = if (isDirectGrab) {
                                        (if (target == 0) curA else curB) - change.position.y
                                    } else {
                                        0f
                                    }
                                    val clampedDownY = (change.position.y + grabOffset).coerceIn(latestStartY, latestEndY)

                                    activePointers[pid] = target to grabOffset
                                    onActiveCursorChange(target)
                                    change.consume()

                                    if (target == 0) {
                                        targetAY = clampedDownY
                                        if (isDirectGrab) {
                                            cursorAY = clampedDownY
                                            directLockA = true
                                        } else {
                                            directLockA = false
                                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        }
                                    } else {
                                        targetBY = clampedDownY
                                        if (isDirectGrab) {
                                            cursorBY = clampedDownY
                                            directLockB = true
                                        } else {
                                            directLockB = false
                                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        }
                                    }
                                } else {
                                    val (target, grabOffset) = existing
                                    val nextY = (change.position.y + grabOffset).coerceIn(latestStartY, latestEndY)
                                    change.consume()

                                    if (target == 0) {
                                        targetAY = nextY
                                        if (directLockA) {
                                            cursorAY = nextY
                                            anyLockedMoved = true
                                        }
                                    } else {
                                        targetBY = nextY
                                        if (directLockB) {
                                            cursorBY = nextY
                                            anyLockedMoved = true
                                        }
                                    }
                                }
                            }

                            // 清理未出现在本帧事件里的异常指针，防止卡死
                            val presentIds = event.changes.mapTo(HashSet(event.changes.size)) { it.id.value }
                            activePointers.keys.retainAll(presentIds)

                            if (anyLockedMoved) {
                                val curTick = floor(abs(cursorBY - cursorAY) / latestHapticStep).toInt()
                                if (curTick != lastTick) {
                                    lastTick = curTick
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                }
                            }
                        }
                    }
                }
        ) {
            val w = size.width
            val h = size.height
            val majorLen = 22.dp.toPx()
            val midLen = 14.dp.toPx()
            val minorLen = 8.5.dp.toPx()
            val tinyLen = 6.dp.toPx()
            val majorStroke = 1.6.dp.toPx()
            val midStroke = 1.2.dp.toPx()
            val minorStroke = 0.9.dp.toPx()
            val labelGap = 4.5.dp.toPx()

            val rotRad = Math.toRadians(cardRotationDeg.toDouble())
            val absCos = abs(cos(rotRad)).toFloat()
            val absSin = abs(sin(rotRad)).toFloat()

            val ay = cursorAY
            val by = cursorBY

            // 1. 两条游标线之间的半透明测量带
            val topLine = minOf(ay, by)
            val botLine = maxOf(ay, by)
            drawRect(
                color = bandColor,
                topLeft = Offset(0f, topLine),
                size = Size(w, (botLine - topLine).coerceAtLeast(0f))
            )

            // 2a. 公制刻度：从屏幕边缘缩回 / 拉长（数字跟随重力绕自身中心旋转）
            if (metricScale > 0.001f) {
                val maxMm = floor((rulerEndY - rulerStartY) / pxPerMm).toInt().coerceAtLeast(0)
                for (mm in 0..maxMm) {
                    val y = rulerStartY + mm * pxPerMm
                    val isCm = mm % 10 == 0
                    val isHalfCm = !isCm && mm % 5 == 0
                    val len = (if (isCm) majorLen else if (isHalfCm) midLen else minorLen) * metricScale
                    val color = if (isCm) tickMajorColor else if (isHalfCm) tickMidColor else tickMinorColor
                    val stroke = if (isCm) majorStroke else if (isHalfCm) midStroke else minorStroke
                    drawLine(color, Offset(0f, y), Offset(len, y), strokeWidth = stroke)
                    drawLine(color, Offset(w - len, y), Offset(w, y), strokeWidth = stroke)

                    if (isCm) {
                        val cm = mm / 10
                        if (cm in measuredNumbers.indices) {
                            val t = measuredNumbers[cm]
                            val halfW = t.size.width / 2f
                            val halfH = t.size.height / 2f
                            val rotHalfW = absCos * halfW + absSin * halfH
                            val rotHalfH = absSin * halfW + absCos * halfH
                            if (y - rotHalfH >= 0f && y + rotHalfH <= h) {
                                val leftCx = majorLen * metricScale + labelGap + rotHalfW
                                val rightCx = w - majorLen * metricScale - labelGap - rotHalfW
                                rotate(degrees = cardRotationDeg, pivot = Offset(leftCx, y)) {
                                    drawText(t, topLeft = Offset(leftCx - halfW, y - halfH), alpha = metricScale)
                                }
                                rotate(degrees = cardRotationDeg, pivot = Offset(rightCx, y)) {
                                    drawText(t, topLeft = Offset(rightCx - halfW, y - halfH), alpha = metricScale)
                                }
                            }
                        }
                    }
                }
            }

            // 2b. 英制刻度：从屏幕边缘拉长 / 缩回（数字跟随重力绕自身中心旋转）
            if (inchScale > 0.001f) {
                val pxPerInch = pxPerMm * 25.4f
                val step = pxPerInch / 16f
                val maxSixteenths = floor((rulerEndY - rulerStartY) / step).toInt().coerceAtLeast(0)
                for (i in 0..maxSixteenths) {
                    val y = rulerStartY + i * step
                    val isWhole = i % 16 == 0
                    val isHalf = !isWhole && i % 8 == 0
                    val isQuarter = !isWhole && !isHalf && i % 4 == 0
                    val isEighth = !isWhole && !isHalf && !isQuarter && i % 2 == 0
                    val baseLen = when {
                        isWhole -> majorLen
                        isHalf -> 17.dp.toPx()
                        isQuarter -> midLen
                        isEighth -> minorLen
                        else -> tinyLen
                    }
                    val len = baseLen * inchScale
                    val color = when {
                        isWhole || isHalf -> tickMajorColor
                        isQuarter -> tickMidColor
                        else -> tickMinorColor
                    }
                    val stroke = if (isWhole) majorStroke else if (isHalf || isQuarter) midStroke else minorStroke
                    drawLine(color, Offset(0f, y), Offset(len, y), strokeWidth = stroke)
                    drawLine(color, Offset(w - len, y), Offset(w, y), strokeWidth = stroke)

                    if (isWhole) {
                        val inchVal = i / 16
                        if (inchVal in measuredNumbers.indices) {
                            val t = measuredNumbers[inchVal]
                            val halfW = t.size.width / 2f
                            val halfH = t.size.height / 2f
                            val rotHalfW = absCos * halfW + absSin * halfH
                            val rotHalfH = absSin * halfW + absCos * halfH
                            if (y - rotHalfH >= 0f && y + rotHalfH <= h) {
                                val leftCx = majorLen * inchScale + labelGap + rotHalfW
                                val rightCx = w - majorLen * inchScale - labelGap - rotHalfW
                                rotate(degrees = cardRotationDeg, pivot = Offset(leftCx, y)) {
                                    drawText(t, topLeft = Offset(leftCx - halfW, y - halfH), alpha = inchScale)
                                }
                                rotate(degrees = cardRotationDeg, pivot = Offset(rightCx, y)) {
                                    drawText(t, topLeft = Offset(rightCx - halfW, y - halfH), alpha = inchScale)
                                }
                            }
                        }
                    }
                }
            }

            // 3. 游标水平参考线 A / B
            val lineStroke = 1.6.dp.toPx()
            drawLine(
                color = primaryColor,
                start = Offset(0f, ay),
                end = Offset(w, ay),
                strokeWidth = if (activeCursor == 0) lineStroke * 1.25f else lineStroke
            )
            drawLine(
                color = primaryColor,
                start = Offset(0f, by),
                end = Offset(w, by),
                strokeWidth = if (activeCursor == 1) lineStroke * 1.25f else lineStroke
            )
        }

        // A / B 纯视觉圆点（字母同样跟随重力方向旋转，触摸直接穿透到底层 Canvas）
        Box(
            modifier = Modifier
                .offset {
                    IntOffset(
                        (handleLaneOffsetPx - handleSizePx / 2f).roundToInt(),
                        (cursorAY - handleSizePx / 2f).roundToInt()
                    )
                }
                .size(handleSize)
                .clip(CircleShape)
                .background(if (activeCursor == 0) primaryColor else primaryContainerColor),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "A",
                fontSize = 12.sp,
                fontWeight = FontWeight.Black,
                color = if (activeCursor == 0) onPrimaryColor else onPrimaryContainerColor,
                modifier = Modifier.graphicsLayer { rotationZ = cardRotationDeg }
            )
        }

        Box(
            modifier = Modifier
                .offset {
                    IntOffset(
                        (widthPx - handleLaneOffsetPx - handleSizePx / 2f).roundToInt(),
                        (cursorBY - handleSizePx / 2f).roundToInt()
                    )
                }
                .size(handleSize)
                .clip(CircleShape)
                .background(if (activeCursor == 1) primaryColor else primaryContainerColor),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "B",
                fontSize = 12.sp,
                fontWeight = FontWeight.Black,
                color = if (activeCursor == 1) onPrimaryColor else onPrimaryContainerColor,
                modifier = Modifier.graphicsLayer { rotationZ = cardRotationDeg }
            )
        }

        // 中央读数与控制面板（跟随重力方向平滑旋转）
        val distanceMm = abs(cursorBY - cursorAY) / pxPerMm
        val fineStepPx = if (!isInch) 0.1f * pxPerMm else (pxPerMm * 25.4f) / 32f

        Surface(
            modifier = Modifier
                .align(Alignment.Center)
                .width(196.dp)
                .graphicsLayer { rotationZ = cardRotationDeg },
            shape = G2Shapes.card,
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (isDark) 0.90f else 0.94f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.16f)),
            shadowElevation = 0.dp
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                AnimatedContent(
                    targetState = isInch,
                    transitionSpec = {
                        (fadeIn(tween(220)) + scaleIn(tween(220), initialScale = 0.92f)) togetherWith
                                (fadeOut(tween(160)) + scaleOut(tween(160), targetScale = 0.92f))
                    },
                    label = "rulerReadoutAnim"
                ) { inchMode ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = if (!inchMode) {
                                String.format(Locale.US, "%.1f mm", distanceMm)
                            } else {
                                String.format(Locale.US, "%.2f in", distanceMm / 25.4f)
                            },
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Black,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                        Text(
                            text = if (!inchMode) {
                                String.format(Locale.US, "%.2f cm", distanceMm / 10f)
                            } else {
                                String.format(Locale.US, "%.1f mm", distanceMm)
                            },
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                // 精细微调：按住快速加减 − / 当前游标 / +
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HoldRepeatIconButton(
                        icon = Icons.Default.Remove,
                        contentDescription = "微调减小",
                        enabled = !isLocked,
                        modifier = Modifier
                            .size(32.dp)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f), CircleShape),
                        onStep = {
                            if (activeCursor == 0) {
                                directLockA = true
                                val next = (cursorAY - fineStepPx).coerceIn(rulerStartY, rulerEndY)
                                targetAY = next; cursorAY = next
                            } else {
                                directLockB = true
                                val next = (cursorBY - fineStepPx).coerceIn(rulerStartY, rulerEndY)
                                targetBY = next; cursorBY = next
                            }
                        }
                    )

                    AnimatedContent(
                        targetState = isInch,
                        transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(150)) },
                        label = "nudgeLabelAnim"
                    ) { inchMode ->
                        Text(
                            text = "${if (activeCursor == 0) "线 A" else "线 B"} · ${if (!inchMode) "0.1" else "1/32"}",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = !isLocked) {
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    onActiveCursorChange(if (activeCursor == 0) 1 else 0)
                                }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                    }

                    HoldRepeatIconButton(
                        icon = Icons.Default.Add,
                        contentDescription = "微调增大",
                        enabled = !isLocked,
                        modifier = Modifier
                            .size(32.dp)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f), CircleShape),
                        onStep = {
                            if (activeCursor == 0) {
                                directLockA = true
                                val next = (cursorAY + fineStepPx).coerceIn(rulerStartY, rulerEndY)
                                targetAY = next; cursorAY = next
                            } else {
                                directLockB = true
                                val next = (cursorBY + fineStepPx).coerceIn(rulerStartY, rulerEndY)
                                targetBY = next; cursorBY = next
                            }
                        }
                    )
                }

                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                Spacer(Modifier.height(8.dp))

                // 功能按钮行：返回 / 单位 / 手动校准 / 锁定
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回",
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    Surface(
                        modifier = Modifier
                            .height(30.dp)
                            .clip(G2Shapes.gridCard)
                            .clickable(enabled = !isLocked, onClick = onToggleUnit),
                        shape = G2Shapes.gridCard,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            AnimatedContent(
                                targetState = isInch,
                                transitionSpec = {
                                    (fadeIn(tween(200)) + scaleIn(tween(200), initialScale = 0.8f)) togetherWith
                                            (fadeOut(tween(140)) + scaleOut(tween(140), targetScale = 0.8f))
                                },
                                label = "unitToggleText"
                            ) { inchMode ->
                                Text(
                                    text = if (inchMode) "in" else "cm",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Black,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                    IconButton(
                        onClick = onOpenCalibrate,
                        enabled = !isLocked,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = "校准",
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    IconButton(onClick = onToggleLock, modifier = Modifier.size(36.dp)) {
                        Icon(
                            imageVector = if (isLocked) Icons.Default.Lock else Icons.Default.LockOpen,
                            contentDescription = if (isLocked) "解锁" else "锁定",
                            modifier = Modifier.size(19.dp),
                            tint = if (isLocked) MaterialTheme.colorScheme.primary else LocalContentColor.current
                        )
                    }
                }

                // 仅在检测到非原生分辨率且未开启手动校准时纯文字提示
                AnimatedVisibility(visible = showResWarning) {
                    Text(
                        text = "检测到分辨率变化，可能不准确",
                        fontSize = 10.5.sp,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun RulerCalibrationView(
    isDark: Boolean,
    calMode: RulerCalMode,
    calTargetCm: Int,
    basePxPerMm: Float,
    initialManualEnabled: Boolean,
    savedCalPxPerMm: Float,
    isAutoScaledForRes: Boolean,
    rulerStartY: Float,
    statusBarTopPx: Float,
    bottomSafePx: Float,
    onModeChange: (RulerCalMode) -> Unit,
    onTargetCmChange: (Int) -> Unit,
    onCancel: () -> Unit,
    onSave: (Boolean, Float, Boolean) -> Unit
) {
    val view = LocalView.current
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val calScrollState = rememberScrollState()
    val textMeasurer = rememberTextMeasurer()

    val primaryColor = MaterialTheme.colorScheme.primary
    val primaryFill = primaryColor.copy(alpha = if (isDark) 0.14f else 0.10f)
    val onBg = MaterialTheme.colorScheme.onBackground
    val cardTextStyle = remember(primaryColor) {
        TextStyle(color = primaryColor, fontSize = 13.sp, fontWeight = FontWeight.Black)
    }
    val subTextStyle = remember(onBg) {
        TextStyle(color = onBg.copy(alpha = 0.7f), fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
    val tickLabelStyle = remember(onBg) {
        TextStyle(color = onBg, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
    val measuredTickNumbers = remember(tickLabelStyle) {
        Array(16) { textMeasurer.measure("$it", tickLabelStyle) }
    }

    val minPxPerMm = basePxPerMm * 0.70f
    val maxPxPerMm = basePxPerMm * 1.40f
    val sliderAnimSpec = remember { tween<Float>(durationMillis = 800, easing = FastOutSlowInEasing) }

    var tempManualEnabled by rememberSaveable { mutableStateOf(initialManualEnabled) }
    var resetPending by rememberSaveable { mutableStateOf(false) }
    val startPxPerMm = if (initialManualEnabled) savedCalPxPerMm.coerceIn(minPxPerMm, maxPxPerMm) else basePxPerMm
    var tempPxPerMm by rememberSaveable { mutableFloatStateOf(startPxPerMm) }
    val calPxPerMmAnim = remember { Animatable(tempPxPerMm) }
    val clampedTemp = calPxPerMmAnim.value.coerceIn(minPxPerMm, maxPxPerMm)
    val currentPct = (clampedTemp / basePxPerMm) * 100f

    // 5 cm ↔ 10 cm 平滑伸缩动画
    val animatedTargetMm by animateFloatAsState(
        targetValue = calTargetCm * 10f,
        animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
        label = "calTargetMmAnim"
    )

    // Material 3 新版 SliderState（无过时警告）
    val sliderState = rememberSliderState(
        value = clampedTemp,
        trackRange = minPxPerMm..maxPxPerMm
    )
    LaunchedEffect(calPxPerMmAnim.value) {
        val v = calPxPerMmAnim.value.coerceIn(minPxPerMm, maxPxPerMm)
        tempPxPerMm = v
        if (sliderState.value != v) {
            sliderState.value = v
        }
    }
    var lastSliderTick by remember { mutableIntStateOf((clampedTemp * 25f).roundToInt()) }

    // Compose 新版 TextFieldState 版 BasicTextField
    val pctTextState = rememberTextFieldState(String.format(Locale.US, "%.1f", currentPct))
    var isPctFocused by remember { mutableStateOf(false) }

    LaunchedEffect(currentPct, isPctFocused) {
        if (!isPctFocused) {
            val formatted = String.format(Locale.US, "%.1f", currentPct)
            if (pctTextState.text.toString() != formatted) {
                pctTextState.setTextAndPlaceCursorAtEnd(formatted)
            }
        }
    }
    LaunchedEffect(isPctFocused) {
        if (!isPctFocused) return@LaunchedEffect
        snapshotFlow { pctTextState.text.toString() }
            .drop(1)
            .collectLatest { text ->
                val num = text.toFloatOrNull()
                if (num != null) {
                    resetPending = false
                    val next = (basePxPerMm * (num / 100f)).coerceIn(minPxPerMm, maxPxPerMm)
                    calPxPerMmAnim.animateTo(next, sliderAnimSpec)
                }
            }
    }

    // 重置图标旋转动画
    var resetIconRotation by remember { mutableFloatStateOf(0f) }
    val resetIconRotationAnimated by animateFloatAsState(
        targetValue = resetIconRotation,
        animationSpec = tween(700, easing = FastOutSlowInEasing),
        label = "rulerResetIconRotation"
    )

    val isLandscape = configuration.screenWidthDp > configuration.screenHeightDp
    val statusBarTopDp = with(density) { statusBarTopPx.toDp() }
    val bottomSafeDp = with(density) { bottomSafePx.toDp() }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .verticalScroll(calScrollState)
                .pointerInput(Unit) { detectTapGestures(onTap = { focusManager.clearFocus() }) },
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            AnimatedContent(
                targetState = calMode,
                modifier = Modifier.fillMaxWidth(),
                transitionSpec = {
                    val forward = targetState == RulerCalMode.RULER
                    val enter = slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) {
                        if (forward) it / 3 else -it / 3
                    } + fadeIn(tween(220))
                    val exit = slideOutHorizontally(tween(220, easing = FastOutSlowInEasing)) {
                        if (forward) -it / 3 else it / 3
                    } + fadeOut(tween(180))
                    (enter togetherWith exit).using(
                        SizeTransform(clip = true) { _, _ -> tween(280, easing = FastOutSlowInEasing) }
                    )
                },
                label = "rulerCalCanvasSwitch"
            ) { mode ->
                if (mode == RulerCalMode.CARD) {
                    val cardWmm = if (isLandscape) 85.60f else 53.98f
                    val cardHmm = if (isLandscape) 53.98f else 85.60f
                    val cardAreaHeight = with(density) { (cardHmm * clampedTemp).toDp() } + statusBarTopDp + 44.dp

                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(cardAreaHeight)
                    ) {
                        val cardW = cardWmm * clampedTemp
                        val cardH = cardHmm * clampedTemp
                        val cornerR = 3.18f * clampedTemp
                        val cx = size.width / 2f
                        val cy = (statusBarTopPx + size.height) / 2f
                        val left = cx - cardW / 2f
                        val top = cy - cardH / 2f

                        drawRoundRect(
                            color = primaryFill,
                            topLeft = Offset(left, top),
                            size = Size(cardW, cardH),
                            cornerRadius = CornerRadius(cornerR, cornerR)
                        )
                        drawRoundRect(
                            color = primaryColor.copy(alpha = if (tempManualEnabled) 1f else 0.5f),
                            topLeft = Offset(left, top),
                            size = Size(cardW, cardH),
                            cornerRadius = CornerRadius(cornerR, cornerR),
                            style = Stroke(width = 2.dp.toPx())
                        )

                        val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
                        drawLine(primaryColor.copy(alpha = 0.4f), Offset(left, cy), Offset(left + cardW, cy), 1.dp.toPx(), pathEffect = dash)
                        drawLine(primaryColor.copy(alpha = 0.4f), Offset(cx, top), Offset(cx, top + cardH), 1.dp.toPx(), pathEffect = dash)

                        val dimText = textMeasurer.measure(
                            String.format(Locale.US, "%.2f × %.2f mm", cardWmm, cardHmm),
                            cardTextStyle
                        )
                        drawText(
                            dimText,
                            topLeft = Offset(cx - dimText.size.width / 2f, cy - dimText.size.height - 6.dp.toPx())
                        )
                        val tipText = textMeasurer.measure(
                            if (!tempManualEnabled) "请打开下方「手动校准」"
                            else if (isLandscape) "横放银行卡 / 身份证对齐边框"
                            else "竖放银行卡 / 身份证对齐边框",
                            subTextStyle
                        )
                        drawText(
                            tipText,
                            topLeft = Offset(cx - tipText.size.width / 2f, cy + 8.dp.toPx())
                        )
                    }
                } else {
                    // 实体尺子对照区：目标线随 5 cm ↔ 10 cm 平滑上下移动
                    val rulerAreaHeight = with(density) { (rulerStartY + animatedTargetMm * clampedTemp).toDp() } + 28.dp

                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(rulerAreaHeight)
                    ) {
                        val w = size.width
                        val h = size.height
                        val majorLen = 24.dp.toPx()
                        val midLen = 15.dp.toPx()
                        val minorLen = 9.dp.toPx()
                        val targetY = rulerStartY + animatedTargetMm * clampedTemp
                        val maxMm = floor((h - rulerStartY) / clampedTemp).toInt().coerceAtMost(110)

                        for (mm in 0..maxMm) {
                            val y = rulerStartY + mm * clampedTemp
                            val mmFade = ((animatedTargetMm + 1f - mm) / 4f).coerceIn(0f, 1f)
                            if (mmFade <= 0.01f) continue

                            val isCm = mm % 10 == 0
                            val isHalf = !isCm && mm % 5 == 0
                            val len = (if (isCm) majorLen else if (isHalf) midLen else minorLen) * mmFade
                            val color = onBg.copy(
                                alpha = (if (isCm) 0.9f else if (isHalf) 0.7f else 0.4f) * mmFade
                            )
                            val stroke = if (isCm) 1.4.dp.toPx() else 0.9.dp.toPx()

                            if (mm == 0) {
                                drawLine(
                                    color = primaryColor.copy(alpha = 0.9f),
                                    start = Offset(0f, y),
                                    end = Offset(w, y),
                                    strokeWidth = 2.dp.toPx()
                                )
                            } else {
                                drawLine(color, Offset(0f, y), Offset(len, y), strokeWidth = stroke)
                                drawLine(color, Offset(w - len, y), Offset(w, y), strokeWidth = stroke)
                            }

                            if (isCm) {
                                val cm = mm / 10
                                if (cm in measuredTickNumbers.indices) {
                                    val t = measuredTickNumbers[cm]
                                    val ty = y - t.size.height / 2f
                                    if (ty >= 0f && ty + t.size.height <= h) {
                                        drawText(t, topLeft = Offset(majorLen + 4.dp.toPx(), ty), alpha = mmFade)
                                        drawText(t, topLeft = Offset(w - majorLen - 4.dp.toPx() - t.size.width, ty), alpha = mmFade)
                                    }
                                }
                            }
                        }

                        val dash = PathEffect.dashPathEffect(floatArrayOf(12f, 8f))
                        drawLine(
                            color = primaryColor.copy(alpha = if (tempManualEnabled) 0.9f else 0.45f),
                            start = Offset(0f, targetY),
                            end = Offset(w, targetY),
                            strokeWidth = 2.dp.toPx(),
                            pathEffect = dash
                        )
                    }
                }
            }

            // 下方控制区
            Column(
                modifier = Modifier
                    .padding(horizontal = 24.dp)
                    .widthIn(max = 420.dp)
                    .fillMaxWidth()
                    .padding(top = 8.dp)
            ) {
                // 选择器仅在开启「手动校准」时展开
                AnimatedVisibility(
                    visible = tempManualEnabled,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    Column {
                        SegmentedSlideSelector(
                            items = listOf(
                                RulerCalMode.CARD to "银行卡 / 身份证",
                                RulerCalMode.RULER to "实体尺子对照"
                            ),
                            selected = calMode,
                            onSelect = onModeChange
                        )

                        AnimatedVisibility(
                            visible = calMode == RulerCalMode.RULER,
                            enter = fadeIn() + expandVertically(),
                            exit = fadeOut() + shrinkVertically()
                        ) {
                            Column {
                                Spacer(Modifier.height(12.dp))
                                SegmentedSlideSelector(
                                    items = listOf(
                                        5 to "对齐 5 cm",
                                        10 to "对齐 10 cm"
                                    ),
                                    selected = calTargetCm,
                                    onSelect = onTargetCmChange
                                )
                            }
                        }

                        Spacer(Modifier.height(12.dp))
                    }
                }

                // 参数卡片
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = G2Shapes.card,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (isDark) 0.65f else 0.52f),
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp
                ) {
                    Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "手动校准",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = when {
                                        !tempManualEnabled -> "使用系统默认屏幕参数"
                                        isAutoScaledForRes -> "分辨率已变化，已自动按比例修正"
                                        else -> "保存后切分辨率也会自动换算"
                                    },
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = tempManualEnabled,
                                onCheckedChange = { enabled ->
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    focusManager.clearFocus()
                                    tempManualEnabled = enabled
                                    resetPending = false
                                    val target = if (enabled) savedCalPxPerMm.coerceIn(minPxPerMm, maxPxPerMm) else basePxPerMm
                                    scope.launch { calPxPerMmAnim.animateTo(target, sliderAnimSpec) }
                                }
                            )
                        }

                        AnimatedVisibility(
                            visible = tempManualEnabled,
                            enter = fadeIn() + expandVertically(),
                            exit = fadeOut() + shrinkVertically()
                        ) {
                            Column {
                                HorizontalDivider(
                                    modifier = Modifier.padding(vertical = 12.dp),
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                text = "校准比例",
                                                fontSize = 14.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
                                            )
                                            IconButton(
                                                onClick = {
                                                    focusManager.clearFocus()
                                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                                    resetIconRotation += 360f
                                                    resetPending = true
                                                    scope.launch { calPxPerMmAnim.animateTo(basePxPerMm, sliderAnimSpec) }
                                                },
                                                modifier = Modifier.size(30.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Refresh,
                                                    contentDescription = "恢复默认",
                                                    modifier = Modifier
                                                        .size(16.dp)
                                                        .graphicsLayer { rotationZ = resetIconRotationAnimated },
                                                    tint = primaryColor
                                                )
                                            }
                                        }
                                        Text(
                                            text = String.format(Locale.US, "1 mm = %.2f px", clampedTemp),
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                                        )
                                    }

                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        HoldRepeatIconButton(
                                            icon = Icons.Default.Remove,
                                            contentDescription = "缩小",
                                            modifier = Modifier.size(32.dp),
                                            onStep = {
                                                focusManager.clearFocus()
                                                resetPending = false
                                                scope.launch {
                                                    calPxPerMmAnim.snapTo((calPxPerMmAnim.value - 0.02f).coerceIn(minPxPerMm, maxPxPerMm))
                                                }
                                            }
                                        )
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier
                                                .background(primaryColor.copy(alpha = 0.08f), RoundedCornerShape(10.dp))
                                                .padding(horizontal = 10.dp, vertical = 4.dp)
                                        ) {
                                            BasicTextField(
                                                state = pctTextState,
                                                inputTransformation = InputTransformation {
                                                    val s = asCharSequence()
                                                    if (s.length > 5 || (s.isNotEmpty() && !RULER_DECIMAL_REGEX.matches(s))) {
                                                        revertAllChanges()
                                                    }
                                                },
                                                modifier = Modifier
                                                    .width(56.dp)
                                                    .onFocusChanged { isPctFocused = it.isFocused },
                                                textStyle = TextStyle(
                                                    fontSize = 17.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    color = primaryColor,
                                                    textAlign = TextAlign.Center
                                                ),
                                                keyboardOptions = KeyboardOptions(
                                                    keyboardType = KeyboardType.Decimal,
                                                    imeAction = ImeAction.Done
                                                ),
                                                onKeyboardAction = { focusManager.clearFocus() },
                                                lineLimits = TextFieldLineLimits.SingleLine,
                                                cursorBrush = SolidColor(primaryColor)
                                            )
                                            Text(
                                                text = "%",
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = primaryColor,
                                                modifier = Modifier.padding(start = 2.dp)
                                            )
                                        }
                                        HoldRepeatIconButton(
                                            icon = Icons.Default.Add,
                                            contentDescription = "放大",
                                            modifier = Modifier.size(32.dp),
                                            onStep = {
                                                focusManager.clearFocus()
                                                resetPending = false
                                                scope.launch {
                                                    calPxPerMmAnim.snapTo((calPxPerMmAnim.value + 0.02f).coerceIn(minPxPerMm, maxPxPerMm))
                                                }
                                            }
                                        )
                                    }
                                }

                                Spacer(Modifier.height(4.dp))

                                Slider(
                                    state = sliderState,
                                    onValueChange = { newValue ->
                                        focusManager.clearFocus()
                                        resetPending = false
                                        sliderState.value = newValue
                                        scope.launch { calPxPerMmAnim.snapTo(newValue) }
                                        val tickBucket = (newValue * 25f).roundToInt()
                                        if (tickBucket != lastSliderTick) {
                                            lastSliderTick = tickBucket
                                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                        }
                                    },
                                    colors = SliderDefaults.colors(
                                        thumbColor = primaryColor,
                                        activeTrackColor = primaryColor
                                    )
                                )
                            }
                        }
                    }
                }
            }

            // 预留底部空间，确保滚动到底部时不会被悬浮的 × / ✓ 按钮挡住
            Spacer(modifier = Modifier.height(bottomSafeDp + 96.dp))
        }

        // 悬浮的取消(×)与保存(✓)圆形按钮
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = bottomSafeDp + 20.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                onClick = onCancel,
                modifier = Modifier.size(52.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f)),
                shadowElevation = 0.dp
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "取消",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Surface(
                onClick = { onSave(tempManualEnabled, calPxPerMmAnim.value.coerceIn(minPxPerMm, maxPxPerMm), resetPending) },
                modifier = Modifier.size(52.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary,
                shadowElevation = 0.dp
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = "保存",
                        tint = MaterialTheme.colorScheme.onPrimary
                    )
                }
            }
        }
    }
}