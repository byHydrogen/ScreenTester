// 锚定菜单：窄按钮录制层展开成面板、收起时缩回按钮并交还绘制。
// 展开/收起动画参考了 Cirro 的交互设计，感谢作者分享。
package com.hydrogen.screentester

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// 以时长 + 回弹量描述弹簧
private fun menuSpring(durationMillis: Int, bounce: Double): SpringSpec<Float> {
    val seconds = durationMillis / 1000.0
    val stiffness = ((2.0 * PI) / seconds).let { (it * it).toFloat() }
    val damping = (1.0 - bounce.coerceIn(0.0, 0.99)).toFloat()
    return spring(dampingRatio = damping, stiffness = stiffness, visibilityThreshold = 0.0001f)
}

// 面板最终落点的 root Y，供触发按钮把手指位置换算成菜单行号
class AnchoredMenuGeometry {
    var panelTopInRoot by mutableStateOf<Float?>(null)
    // 面板最终矩形（窗口坐标），供教程高亮把弹出菜单一起框进去
    var panelBoundsInWindow by mutableStateOf<Rect?>(null)
    // 拖动选档时手指的纵向位移（px），菜单整体轻微跟手，松手回 0
    var dragY by mutableFloatStateOf(0f)
}

class AnchoredMenuTriggerState internal constructor(internal val sourceLayer: GraphicsLayer) {
    internal val anchor = mutableStateOf<LayoutCoordinates?>(null)
    internal var employed by mutableStateOf(false)
    internal var openRequests by mutableStateOf(0)
    internal var handoffDraw: (DrawScope.() -> Unit)? by mutableStateOf(null)

    fun requestOpen() {
        openRequests++
    }
}

@Composable
fun rememberAnchoredMenuTrigger(): AnchoredMenuTriggerState {
    val sourceLayer = rememberGraphicsLayer()
    return remember(sourceLayer) { AnchoredMenuTriggerState(sourceLayer) }
}

// 挂在触发按钮上：每帧录制自身内容；菜单展开期间停画自身，改由弹层绘制放大中的录制层
fun Modifier.anchoredMenuTrigger(trigger: AnchoredMenuTriggerState): Modifier =
    this.onGloballyPositioned { trigger.anchor.value = it }
        .drawWithContent {
            trigger.sourceLayer.record { this@drawWithContent.drawContent() }
            if (trigger.employed) {
                trigger.handoffDraw?.invoke(this)
            } else {
                drawLayer(trigger.sourceLayer)
            }
        }

/**
 * 全屏菜单宿主（放在页面最外层 Box）：点外部/返回键收起。
 * 面板层自带位移/缩放/透明度三条弹簧；按钮录制层等比装入揭示框淡出，面板录制层等比铺满淡入；
 * 收起末段把剩余形态交还给按钮画布。
 */
@Composable
fun AnchoredMenuLayer(
    trigger: AnchoredMenuTriggerState,
    onDismissed: () -> Unit,
    geometry: AnchoredMenuGeometry? = null,
    closeSignal: Int = 0,
    // 收尾把剩余形变交还触发按钮绘制；按钮所在层被其他层压住时（如 OOBE 拖拽模式）可关掉，全程留在弹层里
    handoffEnabled: Boolean = true,
    modifier: Modifier = Modifier,
    menu: @Composable (dismiss: () -> Unit) -> Unit
) {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val travel = remember { Animatable(0f) }
    val expand = remember { Animatable(0f) }
    val fade = remember { Animatable(0f) }
    val menuLayer = rememberGraphicsLayer()
    val buttonLayer = rememberGraphicsLayer()
    var menuSize by remember { mutableStateOf(IntSize.Zero) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var hostCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var anchorRect by remember { mutableStateOf(Rect.Zero) }
    var closeOrigin by remember { mutableStateOf(Offset.Zero) }
    var showing by remember { mutableStateOf(true) }
    var handedOff by remember { mutableStateOf(false) }
    var handoffOrigin by remember { mutableStateOf(Offset.Zero) }
    var handoffMatrix by remember { mutableStateOf<Matrix?>(null) }
    val latestDismissed by rememberUpdatedState(onDismissed)
    val edgeMarginPx = with(density) { 12.dp.toPx() }

    // 拖动选档时整块菜单（卡片/文字/阴影）作为一个整体跟着手指轻微让位
    val followTarget = geometry?.let {
        val drag = it.dragY
        val maxPx = with(density) { 6.dp.toPx() }
        val softPx = with(density) { 24.dp.toPx() }
        maxPx * (drag / (kotlin.math.abs(drag) + softPx))
    } ?: 0f
    val followY by animateFloatAsState(
        targetValue = followTarget,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = 600f),
        label = "g2MenuFollowY"
    )

    fun panelTopLeft(panel: Size): Offset =
        placeAnchoredPanel(anchorRect, panel, Size(viewportSize.width.toFloat(), viewportSize.height.toFloat()), edgeMarginPx, direction)

    fun panelCenter(panel: Size): Offset {
        val topLeft = panelTopLeft(panel)
        return topLeft + Offset(panel.width / 2f, panel.height / 2f)
    }

    fun triggerCenter(): Offset? {
        val host = hostCoords?.takeIf { it.isAttached } ?: return null
        val node = trigger.anchor.value?.takeIf { it.isAttached } ?: return null
        return host.localBoundingBoxOf(node, clipBounds = false).center
    }

    val dismiss: () -> Unit = remember {
        {
            if (showing) {
                closeOrigin = triggerCenter() ?: anchorRect.center
                showing = false
            }
        }
    }

    // 外部收起信号（长按滑动松手选中）：仅数值变化才触发
    var seenCloseSignal by remember { mutableStateOf(closeSignal) }
    LaunchedEffect(closeSignal) {
        if (closeSignal != seenCloseSignal) {
            seenCloseSignal = closeSignal
            dismiss()
        }
    }

    // 面板最终顶部在 root 坐标的 y，给按钮手势做行号换算；同时记录窗口矩形给教程高亮
    LaunchedEffect(hostCoords, anchorRect, menuSize, viewportSize) {
        val host = hostCoords?.takeIf { it.isAttached } ?: return@LaunchedEffect
        if (menuSize == IntSize.Zero || anchorRect.width < 1f) return@LaunchedEffect
        val topLeft = panelTopLeft(Size(menuSize.width.toFloat(), menuSize.height.toFloat()))
        geometry?.panelTopInRoot = host.positionInRoot().y + topLeft.y
        val hostPos = host.positionInWindow()
        geometry?.panelBoundsInWindow = Rect(
            hostPos.x + topLeft.x,
            hostPos.y + topLeft.y,
            hostPos.x + topLeft.x + menuSize.width,
            hostPos.y + topLeft.y + menuSize.height
        )
    }

    // 宿主与按钮的坐标都就绪后再量按钮矩形
    val hostNode = hostCoords
    val anchorNode = trigger.anchor.value
    LaunchedEffect(hostNode, anchorNode, trigger.openRequests) {
        if (hostNode != null && hostNode.isAttached && anchorNode != null && anchorNode.isAttached) {
            val rect = hostNode.localBoundingBoxOf(anchorNode, clipBounds = false)
            anchorRect = rect
            if (closeOrigin == Offset.Zero) closeOrigin = rect.center
            handedOff = false
            handoffMatrix = null
            trigger.handoffDraw = null
            showing = true
            geometry?.dragY = 0f
        }
    }

    // 按钮矩形与面板尺寸都齐了才接管按钮绘制，避免首帧按钮先消失闪一下
    val canTakeOver = anchorRect.width >= 1f && menuSize != IntSize.Zero

    val paintReveal: DrawScope.() -> Unit = {
        paintMenuReveal(
            trigger = trigger,
            anchorRect = anchorRect,
            buttonLayer = buttonLayer,
            menuLayer = menuLayer,
            menuSize = menuSize,
            expand = expand.value,
            fade = fade.value
        )
    }

    SideEffect {
        if (canTakeOver) trigger.employed = true
        if (canTakeOver) {
            // 每次组合都挂上：收起交接时只靠 handoffMatrix 变非空来触发按钮重绘
            trigger.handoffDraw = {
                val matrix = handoffMatrix
                if (matrix != null && menuSize != IntSize.Zero) {
                    val panel = Size(menuSize.width.toFloat(), menuSize.height.toFloat())
                    val targetCenter = panelCenter(panel)
                    val offset = handoffOrigin +
                        (targetCenter - closeOrigin) * travel.value -
                        Offset(panel.width / 2f, panel.height / 2f)
                    withTransform({
                        transform(matrix)
                        translate(offset.x, offset.y)
                    }) {
                        // 按钮画布尺寸比面板小，这里换成面板尺寸坐标系再画
                        inset(0f, 0f, size.width - panel.width, size.height - panel.height) {
                            paintReveal()
                        }
                    }
                }
            }
        }
    }
    DisposableEffect(trigger) {
        onDispose {
            trigger.employed = false
            trigger.handoffDraw = null
            geometry?.panelBoundsInWindow = null
        }
    }

    LaunchedEffect(showing, menuSize != IntSize.Zero) {
        if (menuSize == IntSize.Zero) {
            if (!showing) latestDismissed()
            return@LaunchedEffect
        }
        coroutineScope {
            launch {
                travel.animateTo(
                    targetValue = if (showing) 1f else 0f,
                    animationSpec = menuSpring(if (showing) 300 else 450, if (showing) 0.1 else 0.15)
                )
            }
            launch {
                expand.animateTo(
                    targetValue = if (showing) 1f else 0f,
                    animationSpec = menuSpring(if (showing) 400 else 250, if (showing) 0.2 else 0.0)
                )
            }
            launch {
                fade.animateTo(
                    targetValue = if (showing) 1f else 0f,
                    animationSpec = if (showing) menuSpring(200, 0.0) else tween(200)
                )
            }
        }
        if (!showing) latestDismissed()
    }

    // 收起末段：面板离按钮够近时，剩余动画交还按钮自己的画布（矩阵只算一次）
    LaunchedEffect(showing) {
        if (showing || !handoffEnabled) return@LaunchedEffect
        snapshotFlow {
            val host = hostCoords?.takeIf { it.isAttached } ?: return@snapshotFlow false
            val node = trigger.anchor.value?.takeIf { it.isAttached } ?: return@snapshotFlow false
            if (menuSize == IntSize.Zero) return@snapshotFlow false
            val panel = Size(menuSize.width.toFloat(), menuSize.height.toFloat())
            val origin = host.localBoundingBoxOf(node, clipBounds = false).center
            val remaining = (panelCenter(panel) - origin) * travel.value
            remaining.getDistance() <= min(anchorRect.width, anchorRect.height)
        }.first { it }
        val host = hostCoords?.takeIf { it.isAttached } ?: return@LaunchedEffect
        val node = trigger.anchor.value?.takeIf { it.isAttached } ?: return@LaunchedEffect
        handoffOrigin = host.localBoundingBoxOf(node, clipBounds = false).center
        handoffMatrix = Matrix().also {
            host.transformFrom(node, it)
            it.invert()
        }
        handedOff = true
    }

    BackHandler(enabled = showing) { dismiss() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { viewportSize = it }
            .onGloballyPositioned { hostCoords = it }
    ) {
        if (showing) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) { detectTapGestures { dismiss() } }
            )
        }

        Layout(
            modifier = Modifier
                .align(Alignment.TopStart)
                .onSizeChanged { if (showing) menuSize = it }
                .graphicsLayer {
                    if (menuSize != IntSize.Zero && anchorRect.width >= 1f) {
                        val panel = Size(menuSize.width.toFloat(), menuSize.height.toFloat())
                        val targetCenter = panelCenter(panel)
                        // 位移弹簧：面板中心从按钮中心滑到最终落点
                        val centerNow = targetCenter +
                            (anchorRect.center - targetCenter) * (1f - travel.value)
                        translationX = centerNow.x - size.width / 2f
                        translationY = centerNow.y - size.height / 2f + followY
                    }
                }
                .drawWithContent {
                    if (showing) drawContent()
                    if (canTakeOver && !handedOff) paintReveal()
                },
            content = {
                Box(
                    modifier = Modifier.drawWithContent {
                        if (showing) menuLayer.record { this@drawWithContent.drawContent() }
                    }
                ) {
                    menu(dismiss)
                }
            }
        ) { measurables, constraints ->
            val panel = measurables.single().measure(constraints.copy(minHeight = 0))
            // 收起时只按快照占位、不放置子内容，隐藏的菜单不再接触摸
            val snapshot = menuLayer.size
            val useSnapshot = !showing && snapshot.width > 0
            layout(
                width = if (useSnapshot) snapshot.width else panel.width,
                height = if (useSnapshot) snapshot.height else panel.height
            ) {
                if (showing) panel.place(0, 0)
            }
        }
    }
}

private fun DrawScope.paintMenuReveal(
    trigger: AnchoredMenuTriggerState,
    anchorRect: Rect,
    buttonLayer: GraphicsLayer,
    menuLayer: GraphicsLayer,
    menuSize: IntSize,
    expand: Float,
    fade: Float
) {
    if (anchorRect.width < 1f || anchorRect.height < 1f || menuSize == IntSize.Zero) return
    // 揭示框：以面板中心为轴，从按钮尺寸插值到面板尺寸
    val bounds = menuMorphRect(anchorRect.size, size, expand)
    val alpha = fade.coerceIn(0f, 1f)

    val outline = G2Shapes.gridCard.createOutline(Size(bounds.width, bounds.height), layoutDirection, this)
    val clip = Path().apply {
        when (outline) {
            is Outline.Generic -> addPath(outline.path, Offset(bounds.left, bounds.top))
            is Outline.Rounded -> addRoundRect(RoundRect(bounds, CornerRadius(16.dp.toPx())))
            is Outline.Rectangle -> addRect(bounds)
        }
    }

    paintMenuShadow(bounds, 16.dp.toPx(), alpha)

    clipPath(clip) {
        // 按钮层：等比 contain 完整装入揭示框，随展开淡出
        if (trigger.sourceLayer.size.width > 0) {
            val sourceSize = trigger.sourceLayer.size
            buttonLayer.record(sourceSize) { drawLayer(trigger.sourceLayer) }
            val scale = min(bounds.width / anchorRect.width, bounds.height / anchorRect.height)
            buttonLayer.pivotOffset = Offset(sourceSize.width / 2f, sourceSize.height / 2f)
            buttonLayer.scaleX = scale
            buttonLayer.scaleY = scale
            buttonLayer.alpha = 1f - alpha
            translate(
                (size.width - anchorRect.width) / 2f,
                (size.height - anchorRect.height) / 2f
            ) {
                drawLayer(buttonLayer)
            }
        }
        // 菜单层：等比 cover 铺满揭示框（宽度贴框，多出的高度由圆角裁剪对称吃掉），随展开淡入
        if (menuLayer.size.width > 0) {
            val scale = max(bounds.width / size.width, bounds.height / size.height)
            menuLayer.pivotOffset = center
            menuLayer.scaleX = scale
            menuLayer.scaleY = scale
            menuLayer.alpha = alpha
            drawLayer(menuLayer)
        }
    }
}

private fun DrawScope.paintMenuShadow(bounds: Rect, radiusPx: Float, alpha: Float) {
    if (bounds.width <= 0f || bounds.height <= 0f || alpha <= 0f) return
    val dropY = 6.dp.toPx()
    val path = Path().apply {
        addRoundRect(
            RoundRect(
                Rect(bounds.left, bounds.top + dropY, bounds.right, bounds.bottom + dropY),
                CornerRadius(radiusPx)
            )
        )
    }
    drawIntoCanvas { canvas ->
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.BLACK
            this.alpha = (0.22f * alpha * 255f).roundToInt()
            maskFilter = android.graphics.BlurMaskFilter(18.dp.toPx(), android.graphics.BlurMaskFilter.Blur.NORMAL)
        }
        canvas.nativeCanvas.drawPath(path.asAndroidPath(), paint)
    }
}

// 揭示框尺寸：按钮尺寸 ↔ 面板尺寸（只在面板中心展开，允许弹簧过冲）
private fun menuMorphRect(fromSize: Size, toSize: Size, progress: Float): Rect {
    val t = progress.coerceAtLeast(0f)
    val width = lerp(fromSize.width, toSize.width, t)
    val height = lerp(fromSize.height, toSize.height, t)
    return Rect(
        (toSize.width - width) / 2f,
        (toSize.height - height) / 2f,
        (toSize.width + width) / 2f,
        (toSize.height + height) / 2f
    )
}

// 菜单最终落点：顶边贴按钮顶边；按钮在屏幕哪半边就靠那侧对齐，并留出边距
private fun placeAnchoredPanel(
    anchorRect: Rect,
    panel: Size,
    viewport: Size,
    edgeMargin: Float,
    direction: LayoutDirection
): Offset {
    val maxX = (viewport.width - panel.width - edgeMargin).coerceAtLeast(edgeMargin)
    val maxY = (viewport.height - panel.height - edgeMargin).coerceAtLeast(edgeMargin)
    val ltr = direction == LayoutDirection.Ltr
    val anchorOnEndSide =
        if (ltr) anchorRect.center.x > viewport.width / 2f
        else anchorRect.center.x < viewport.width / 2f
    val x = when {
        ltr && anchorOnEndSide -> anchorRect.right - panel.width
        ltr -> anchorRect.left
        anchorOnEndSide -> anchorRect.left
        else -> anchorRect.right - panel.width
    }.coerceIn(edgeMargin, maxX)
    val y = anchorRect.top.coerceIn(edgeMargin, maxY)
    return Offset(x, y)
}
