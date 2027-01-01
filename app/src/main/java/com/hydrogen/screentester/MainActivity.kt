@file:OptIn(ExperimentalHazeMaterialsApi::class)

package com.hydrogen.screentester

import dev.chrisbanes.haze.materials.ExperimentalHazeMaterialsApi
import android.os.Bundle
import android.view.HapticFeedbackConstants
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import dev.chrisbanes.haze.materials.HazeMaterials
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.horizontalScrollAxisRange
import androidx.compose.ui.semantics.pageLeft
import androidx.compose.ui.semantics.pageRight
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hydrogen.screentester.ui.theme.ScreenTesterTheme
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.graphicsLayer
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

// 可缓存的 G2 Shape 类
class CachedG2Shape(
    private val radiusDp: Float,
    private val curvatureFactor: Float = 0.45f
) : androidx.compose.ui.graphics.Shape {
    // 缓存上一次计算的尺寸和结果
    private var cachedSize: androidx.compose.ui.geometry.Size? = null
    private var cachedOutline: androidx.compose.ui.graphics.Outline? = null

    override fun createOutline(
        size: androidx.compose.ui.geometry.Size,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
        density: androidx.compose.ui.unit.Density
    ): androidx.compose.ui.graphics.Outline {
        // 检查是否可以使用缓存
        if (cachedSize == size && cachedOutline != null) {
            return cachedOutline!!
        }

        // 重新计算
        val path = Path()
        val w = size.width
        val h = size.height
        val radius = with(density) { radiusDp.dp.toPx() }
        val p = (1.4f * radius).coerceAtMost(h / 2f)
        val safeRadius = p / 1.4f
        val c = curvatureFactor * safeRadius

        path.moveTo(p, 0f)
        path.lineTo(w - p, 0f)
        path.cubicTo(w - c, 0f, w, c, w, p)
        path.lineTo(w, h - p)
        path.cubicTo(w, h - c, w - c, h, w - p, h)
        path.lineTo(p, h)
        path.cubicTo(c, h, 0f, h - c, 0f, h - p)
        path.lineTo(0f, p)
        path.cubicTo(0f, c, c, 0f, p, 0f)
        path.close()

        val outline = androidx.compose.ui.graphics.Outline.Generic(path)

        // 更新缓存
        cachedSize = size
        cachedOutline = outline

        return outline
    }
}

// 可缓存的 SmoothCorner Shape 类
class CachedSmoothCornerShape(
    private val radius: androidx.compose.ui.unit.Dp
) : androidx.compose.ui.graphics.Shape {
    private var cachedSize: androidx.compose.ui.geometry.Size? = null
    private var cachedOutline: androidx.compose.ui.graphics.Outline? = null

    override fun createOutline(
        size: androidx.compose.ui.geometry.Size,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
        density: androidx.compose.ui.unit.Density
    ): androidx.compose.ui.graphics.Outline {
        if (cachedSize == size && cachedOutline != null) {
            return cachedOutline!!
        }

        val r = with(density) { radius.toPx() }
        val w = size.width
        val h = size.height
        val maxR = minOf(w / 2f, h / 2f)
        val finalR = if (r > maxR) maxR else r

        val path = Path().apply {
            val factor = 1.52f
            val c = finalR * factor
            moveTo(c, 0f)
            lineTo(w - c, 0f)
            cubicTo(w - finalR * 0.55f, 0f, w, finalR * 0.55f, w, c)
            lineTo(w, h - c)
            cubicTo(w, h - finalR * 0.55f, w - finalR * 0.55f, h, w - c, h)
            lineTo(c, h)
            cubicTo(finalR * 0.55f, h, 0f, h - finalR * 0.55f, 0f, h - c)
            lineTo(0f, c)
            cubicTo(0f, finalR * 0.55f, finalR * 0.55f, 0f, c, 0f)
            close()
        }

        val outline = androidx.compose.ui.graphics.Outline.Generic(path)
        cachedSize = size
        cachedOutline = outline
        return outline
    }
}

// 预定义的常用 G2 Shape 实例
object G2Shapes {
    val navBar = CachedShape(Capsule())
    val indicator = CachedShape(Capsule())
    val searchBox = CachedShape(RoundedRectangle(40.dp))
    val card = CachedG2Shape(21f, 0.45f)
    val largeCard = CachedG2Shape(21f, 0.45f)
    val button = CachedG2Shape(13f, 0.45f)
    val icon = CachedG2Shape(12f, 0.45f)
    val gridCard = CachedG2Shape(16f, 0.45f)
    val aboutCard = CachedG2Shape(32f, 0.45f)
    val aboutButton = CachedG2Shape(13f, 0.45f)
    val newVersionCard = CachedG2Shape(20f, 0.45f)
    val logo = CachedG2Shape(24f, 0.45f)
    val hdrCard = CachedSmoothCornerShape(24.dp)
    val hdrInnerCard = CachedSmoothCornerShape(16.dp)
}

// 获取系统圆角半径
@Composable
fun getSystemCornerRadius(): androidx.compose.ui.unit.Dp {
    val density = LocalDensity.current
    val context = LocalContext.current

    return try {
        val view = (context as? android.app.Activity)?.window?.decorView
        val insets = view?.rootWindowInsets
        val cornerRadius = insets?.getRoundedCorner(android.view.RoundedCorner.POSITION_TOP_LEFT)
        if (cornerRadius != null) {
            with(density) { cornerRadius.radius.toDp() }
        } else {
            28.dp
        }
    } catch (e: Exception) {
        28.dp
    }
}

// 更新状态
object GlobalUpdateState {
    var hasNewVersion by mutableStateOf(false)
    var latestVersionName by mutableStateOf("")
    var latestChangelog by mutableStateOf("")
    var latestDownloadUrl by mutableStateOf<String?>(null)
    val downloadState = DownloadState()
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        ThemeSettings.loadConfig(this)

        // 应用启动时静默检查更新（可在设置里关闭）
        if (ThemeSettings.autoCheckUpdateEnabled) {
            UpdateManager.checkUpdate(
                context = this,
                onResult = { hasUpdate, version, changelog, downloadUrl ->
                    if (hasUpdate && version != null) {
                        // 确保远程版本确实更高
                        val pInfo = packageManager.getPackageInfo(packageName, 0)
                        val localVersion = pInfo.versionName ?: ""
                        if (UpdateManager.isVersionGreater(version, localVersion)) {
                            GlobalUpdateState.hasNewVersion = true
                            GlobalUpdateState.latestVersionName = version
                            GlobalUpdateState.latestChangelog = changelog ?: ""
                            GlobalUpdateState.latestDownloadUrl = downloadUrl
                        }
                    }
                }
            )
        }

        setContent {
            ScreenTesterTheme {
                // 状态栏图标颜色跟随应用内深色/浅色设置，而非系统
                val view = LocalView.current
                val isDark = when (ThemeSettings.darkModeState) {
                    DarkModeConfig.FOLLOW_SYSTEM -> isSystemInDarkTheme()
                    DarkModeConfig.LIGHT -> false
                    DarkModeConfig.DARK -> true
                }
                if (!view.isInEditMode) {
                    SideEffect {
                        val window = (view.context as android.app.Activity).window
                        androidx.core.view.WindowInsetsControllerCompat(window, view).apply {
                            isAppearanceLightStatusBars = !isDark
                            isAppearanceLightNavigationBars = !isDark
                            // 关闭三键导航栏的半透明对比遮罩
                            window.isNavigationBarContrastEnforced = false
                        }
                    }
                    // 启动时检测圆角数据可用性（每次启动重新检测，结果同时写入 SharedPreferences）
                    LaunchedEffect(Unit) {
                        ThemeSettings.checkCenterDataAvailability(view)
                    }
                }

                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    MainContainer()
                }
            }
        }
    }
}

@Composable
fun MainContainer() {
    val view = LocalView.current
    val threePageState = rememberSaveable(
        saver = Saver(
            save = { it.currentPage },
            restore = { ThreePageState(pageCount = 3, initialPage = it) }
        )
    ) { ThreePageState(pageCount = 3, initialPage = 0) }
    var containerWidthPx by remember { mutableFloatStateOf(0f) }
    val focusManager = LocalFocusManager.current
    val hazeState = remember { HazeState() }
    // 页面弹簧和甩尾级联在同一个 withFrameNanos 循环里同步步进（刚度 300f）
    val whipState = rememberWhipTailState(threePageState, pageStiffness = 300f)

    val isDark = when (ThemeSettings.darkModeState) {
        DarkModeConfig.FOLLOW_SYSTEM -> isSystemInDarkTheme()
        DarkModeConfig.LIGHT -> false
        DarkModeConfig.DARK -> true
    }
    val aboutBackgroundBrush = DeviceUtils.backgroundBrush(isDark)
    val pageBackgroundColor = MaterialTheme.colorScheme.background
    val aboutBgAlpha = { (threePageState.pagePos - 1f).coerceIn(0f, 1f) }
    val homeTopBarHazeState = remember { HazeState() }
    val settingsTopBarHazeState = remember { HazeState() }
    val aboutBgHazeState = remember { HazeState() }
    val aboutContentHazeState = remember { HazeState() }

    // 跨页面导航请求：滑动切页 → 切页完成后触发设置页引导
    LaunchedEffect(SettingsNavRequests.pageRequestId) {
        if (SettingsNavRequests.pageRequestId == 0) return@LaunchedEffect
        val target = SettingsNavRequests.targetPage ?: return@LaunchedEffect
        // 滑入期间先粗定位（此刻设置页不可见）
        if (target == 1) SettingsNavRequests.preScrollRequestId++
        threePageState.animateToPage(target)
        snapshotFlow { threePageState.isAnimatingPage }.first { !it }
        if (target == 1) SettingsNavRequests.guideRequestId++
        // 请求消费后清零，避免旋转重建时重放
        SettingsNavRequests.targetPage = null
        SettingsNavRequests.pageRequestId = 0
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            // 点击空白处清空焦点，收起键盘
            .pointerInput(Unit) {
                detectTapGestures(onTap = { focusManager.clearFocus() })
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                // 外层统一录进底栏模糊源：底栏可同时采样到渐变背景和三页内容
                .hazeSource(hazeState)
        ) {
            // 关于页全局背景：外层挂顶栏源、中层挂卡片源、内层控透明度，
            // 分开三层避免切换任一模糊开关时另一源节点链位变化而断链
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (ThemeSettings.topBarGradientBlur) Modifier.hazeSource(aboutContentHazeState) else Modifier)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clipToBounds()
                        .then(if (ThemeSettings.aboutCardBlurEnabled) Modifier.hazeSource(aboutBgHazeState) else Modifier)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(
                                if (ThemeSettings.topBarGradientBlur) {
                                    Modifier
                                        .hazeSource(homeTopBarHazeState, zIndex = 0f)
                                        .hazeSource(settingsTopBarHazeState, zIndex = 0f)
                                } else Modifier
                            )
                            .then(
                                // 源层必须不透明，否则 t=0 时模糊带缺口会透出底下清晰内容
                                if (ThemeSettings.aboutDynamicMixEnabled) {
                                    Modifier
                                        .drawBehind { drawRect(pageBackgroundColor) }
                                        .then(
                                            Modifier.dynamicMixBackground(
                                                isDark,
                                                running = threePageState.currentPage == 2,
                                                alpha = aboutBgAlpha
                                            )
                                        )
                                } else {
                                    Modifier.drawBehind {
                                        drawRect(pageBackgroundColor)
                                        drawRect(aboutBackgroundBrush, alpha = aboutBgAlpha())
                                    }
                                }
                            )
                    )
                }
            }

            // 轻量 3 页容器：切页动画期间不吞 down 事件，点卡片可立即响应且动画继续播完
            ThreePagePager(
                state = threePageState,
                modifier = Modifier
                    .fillMaxSize()
                    .onSizeChanged { containerWidthPx = it.width.toFloat() }
            ) { pageIndex ->
                when (pageIndex) {
                    0 -> HomePage(
                        pageVisible = threePageState.currentPage == 0,
                        whipState = whipState,
                        topBarHazeState = homeTopBarHazeState
                    )
                    1 -> SettingsPage(
                        pageVisible = threePageState.currentPage == 1,
                        whipState = whipState,
                        topBarHazeState = settingsTopBarHazeState
                    )
                    2 -> AboutPage(
                        pageVisible = threePageState.currentPage == 2,
                        whipState = whipState,
                        hazeState = aboutBgHazeState,
                        contentHazeState = aboutContentHazeState
                    )
                }
            }
        }

        val navBarInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        // thin 样式在组合期计算（HazeMaterials.thin 为 @Composable）；blurRadius 在块内读取状态，滑杆/输入/重置实时生效
        val thinStyle = HazeMaterials.thin(containerColor = MaterialTheme.colorScheme.background)
        // 底栏模糊开关的过渡进度：模糊层与不透明底色交叉淡入淡出，避免开关时背景「闪现」
        val navBarBlurProgress by animateFloatAsState(
            targetValue = if (ThemeSettings.navBarBlurEnabled) 1f else 0f,
            animationSpec = tween(320, easing = FastOutSlowInEasing),
            label = "navBarBlurProgress"
        )
        AnimatedScrubbingNavBar(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = maxOf(32.dp, navBarInset))
                .then(
                    if (navBarBlurProgress > 0f) {
                        Modifier
                            .clip(G2Shapes.navBar) // 先裁剪成底栏 G2 形状，模糊效果随之被裁进圆角内
                            .hazeEffect(hazeState) {
                                // blurRadius 在块内读取状态：滑杆/输入/重置的变化实时生效
                                style = thinStyle.copy(blurRadius = ThemeSettings.navBarBlurRadius.dp)
                            }
                    } else {
                        Modifier
                    }
                ),
            // 只让「底色」跟着过渡：模糊层画在底色之下，底色淡出的同时模糊自然露出来。
            // 注意不能把 alpha 加在整条底栏上——那会把图标文字一起淡掉。
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.98f * (1f - navBarBlurProgress)),
            currentPage = threePageState.currentPage,
            onDrag = { deltaX ->
                if (containerWidthPx > 0f) {
                    // 同步直写，零协程零延迟
                    val deltaPage = (deltaX * 3.5f) / containerWidthPx
                    val maxPage = (threePageState.pageCount - 1).toFloat()
                    threePageState.isDragging = true
                    threePageState.dragTo((threePageState.pagePos + deltaPage).coerceIn(0f, maxPage))
                }
            },
            onDragEnd = {
                threePageState.animateToPage(threePageState.currentPage)
            },
            onTabClick = { index ->
                focusManager.clearFocus()
                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                threePageState.animateToPage(index)
            }
        )
    }
}

@Composable
fun AnimatedScrubbingNavBar(
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surface.copy(alpha = 0.98f),
    currentPage: Int,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onTabClick: (Int) -> Unit
) {
    val items = listOf("主页" to Icons.Default.Home, "设置" to Icons.Default.Settings, "关于" to Icons.Default.Info)
    val configuration = LocalConfiguration.current
    // 大屏上限：不加限制的话在平板上会变成一条横跨整屏的超长条。
    val navBarWidth = minOf(configuration.screenWidthDp.dp * 0.85f, DeviceUtils.NavBarMaxWidth)
    val tabWidth = navBarWidth / items.size
    val density = LocalDensity.current.density

    val indicatorOffset by animateDpAsState(
        targetValue = tabWidth * currentPage,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = 400f),
        label = "nav_blob"
    )

    val navBarG2Shape = G2Shapes.navBar
    val indicatorG2Shape = G2Shapes.indicator

    Surface(
        modifier = modifier
            .width(navBarWidth)
            .height(74.dp)
            .clip(navBarG2Shape)
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        onDrag(dragAmount)
                    },
                    onDragEnd = { onDragEnd() },
                    onDragCancel = { onDragEnd() }
                )
            },
        shape = navBarG2Shape,
        color = containerColor,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f))
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .offset { IntOffset(indicatorOffset.roundToPx(), 0) }
                    .width(tabWidth)
                    .fillMaxHeight()
                    .padding(horizontal = 8.dp, vertical = 7.dp)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), indicatorG2Shape)
            )

            Row(modifier = Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                items.forEachIndexed { index, item ->
                    val isSelected = currentPage == index
                    val animProgress by animateFloatAsState(
                        targetValue = if (isSelected) 1f else 0f,
                        animationSpec = spring(dampingRatio = 0.75f, stiffness = 250f),
                        label = ""
                    )

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onTabClick(index) },
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier.graphicsLayer {
                                translationY = (10f * (1f - animProgress) + 2f * animProgress) * density
                            }
                        ) {
                            Icon(item.second, null, tint = if (isSelected) MaterialTheme.colorScheme.primary else Color.Gray.copy(0.6f), modifier = Modifier.size(24.dp))
                            Text(
                                text = item.first, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 1.dp).graphicsLayer { alpha = animProgress; scaleX = 0.85f + (0.15f * animProgress); scaleY = 0.85f + (0.15f * animProgress) }
                            )
                        }
                    }
                }
            }
        }
    }
}

// 轻量 3 页状态
class ThreePageState(
    val pageCount: Int = 3,
    initialPage: Int = 0
) {
    var pagePos by mutableFloatStateOf(initialPage.toFloat())
        private set
    var isDragging by mutableStateOf(false)
        internal set
    var currentPage by mutableIntStateOf(initialPage)
        internal set
    var isAnimatingPage by mutableStateOf(false)
        private set
    var targetPagePos by mutableFloatStateOf(initialPage.toFloat())
        private set
    var animWakeCounter by mutableIntStateOf(0)
        private set
    private var pageVelocity = 0f

    val isScrollInProgress: Boolean
        get() = isDragging || isAnimatingPage

    /** 拖动中同步更新位置（0 延迟，绝不排队丢帧） */
    fun dragTo(visualPos: Float) {
        isAnimatingPage = false
        pageVelocity = 0f
        pagePos = visualPos
        currentPage = visualPos.roundToInt().coerceIn(0, pageCount - 1)
    }

    /** 发起平滑切页（默认继承当前速度，连续狂点底栏也丝滑衔接） */
    fun animateToPage(page: Int, initialVelocity: Float = pageVelocity) {
        val clamped = page.coerceIn(0, pageCount - 1)
        currentPage = clamped
        isDragging = false
        targetPagePos = clamped.toFloat()
        pageVelocity = initialVelocity
        isAnimatingPage = true
        animWakeCounter++
    }

    /** 精确解析解临界阻尼弹簧：任意刷新率(60/90/120/144Hz)零误差、零过冲、零抖动 */
    internal fun stepPageSpring(dtSeconds: Float, stiffness: Float): Boolean {
        if (!isAnimatingPage) return true
        val omega = sqrt(stiffness)
        val x0 = pagePos - targetPagePos
        val c2 = pageVelocity + omega * x0
        val e = exp((-omega * dtSeconds).toDouble()).toFloat()
        val newX = targetPagePos + (x0 + c2 * dtSeconds) * e
        val newV = (c2 - omega * (x0 + c2 * dtSeconds)) * e

        return if (abs(newX - targetPagePos) < 0.0005f && abs(newV) < 0.005f) {
            pagePos = targetPagePos
            pageVelocity = 0f
            isAnimatingPage = false
            true
        } else {
            pagePos = newX
            pageVelocity = newV
            false
        }
    }
}

@Composable
private fun ThreePagePager(
    state: ThreePageState,
    modifier: Modifier = Modifier,
    pageContent: @Composable (Int) -> Unit
) {
    Box(
        modifier = modifier
            .clipToBounds()
            // TalkBack 无障碍翻页支持
            .semantics {
                horizontalScrollAxisRange = ScrollAxisRange(
                    value = { state.pagePos },
                    maxValue = { (state.pageCount - 1).toFloat() }
                )
                pageLeft {
                    if (state.currentPage > 0) {
                        state.animateToPage(state.currentPage - 1)
                        true
                    } else false
                }
                pageRight {
                    if (state.currentPage < state.pageCount - 1) {
                        state.animateToPage(state.currentPage + 1)
                        true
                    } else false
                }
            }
            // 在 Main 阶段接管未消费的横向拖动：
            // 1) 永不消费 down → 动画途中点击卡片立刻响应且不打断切页/甩尾
            // 2) 子控件（滑块/选择器/纵向列表）优先消费 move → 绝不冲突
            .pointerInput(state) {
                awaitPointerEventScope {
                    val velocityTracker = VelocityTracker()
                    val touchSlop = viewConfiguration.touchSlop
                    var activePointerId: Long? = null
                    var downPos = Offset.Zero
                    var rawDragPos = 0f
                    var claimed = false
                    var rejected = false

                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val w = size.width.toFloat()
                        if (w <= 0f) continue

                        val currentId = activePointerId
                        if (currentId == null) {
                            val down = event.changes.firstOrNull { it.pressed && !it.previousPressed }
                            if (down != null) {
                                activePointerId = down.id.value
                                downPos = down.position
                                rawDragPos = state.pagePos
                                claimed = false
                                rejected = false
                                velocityTracker.resetTracking()
                                velocityTracker.addPosition(down.uptimeMillis, down.position)
                            }
                            continue
                        }

                        val change = event.changes.firstOrNull { it.id.value == currentId }
                        if (change == null || !change.pressed) {
                            if (claimed) {
                                val vx = velocityTracker.calculateVelocity().x
                                val vPage = -vx / w
                                val curPos = state.pagePos
                                val targetPage = when {
                                    vPage > 0.55f -> (floor(curPos).toInt() + 1).coerceAtMost(state.pageCount - 1)
                                    vPage < -0.55f -> (ceil(curPos).toInt() - 1).coerceAtLeast(0)
                                    else -> curPos.roundToInt().coerceIn(0, state.pageCount - 1)
                                }
                                state.animateToPage(page = targetPage, initialVelocity = vPage)
                            }
                            activePointerId = null
                            claimed = false
                            rejected = false
                            continue
                        }

                        if (!claimed && !rejected) {
                            velocityTracker.addPosition(change.uptimeMillis, change.position)
                            // 子控件（滑块/选择器/纵向滚动）只要消费了移动事件，立刻放行绝不抢手势
                            if (change.isConsumed) {
                                rejected = true
                                continue
                            }
                            val totalDx = change.position.x - downPos.x
                            val totalDy = change.position.y - downPos.y
                            if (abs(totalDx) > touchSlop || abs(totalDy) > touchSlop) {
                                if (abs(totalDx) > abs(totalDy) * 1.15f) {
                                    claimed = true
                                    state.isDragging = true
                                    rawDragPos = state.pagePos
                                    change.consume()
                                } else {
                                    rejected = true
                                }
                            }
                        } else if (claimed) {
                            val dx = change.position.x - change.previousPosition.x
                            velocityTracker.addPosition(change.uptimeMillis, change.position)
                            change.consume()

                            rawDragPos -= dx / w
                            val maxPage = (state.pageCount - 1).toFloat()
                            // 两端柔和橡皮筋阻尼（只跟 0.22 倍位移）
                            val visualPos = when {
                                rawDragPos < 0f -> rawDragPos * 0.22f
                                rawDragPos > maxPage -> maxPage + (rawDragPos - maxPage) * 0.22f
                                else -> rawDragPos
                            }
                            state.dragTo(visualPos)
                        }
                    }
                }
            }
    ) {
        for (index in 0 until state.pageCount) {
            key(index) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            translationX = (index - state.pagePos) * size.width
                        }
                ) {
                    pageContent(index)
                }
            }
        }
    }
}

// 甩尾动画
class WhipTailState(
    private val maxLevels: Int = 9,
    // 每层平滑延迟时间（秒）
    private val tauSeconds: Float = 0.036f,
    // 位移放大系数
    private val gainDp: Float = 96f,
    // 非线性软上限（dp）
    private val maxShiftDp: Float = 64f
) {
    private val lagged = FloatArray(maxLevels)
    private val shiftDpStates = Array(maxLevels) { mutableFloatStateOf(0f) }

    fun syncInitial(scrollPos: Float) {
        for (i in 0 until maxLevels) {
            lagged[i] = scrollPos
            shiftDpStates[i].floatValue = 0f
        }
    }

    fun step(target: Float, dtSeconds: Float, isScrolling: Boolean): Boolean {
        val subSteps = 4
        val subDt = dtSeconds / subSteps
        // 帧率无关的指数平滑：60Hz / 90Hz / 120Hz 手感完全一致
        val alpha = (1.0 - exp((-subDt / tauSeconds).toDouble())).toFloat()

        // 第 0 层（标题）始终紧跟手指，作为波浪起点
        lagged[0] = target

        // 逐层串联跟随上一层
        repeat(subSteps) {
            for (i in 1 until maxLevels) {
                val x = lagged[i]
                lagged[i] = x + (lagged[i - 1] - x) * alpha
            }
        }

        var allSettled = true
        for (i in 1 until maxLevels) {
            val diff = target - lagged[i]
            // 页面停稳且误差 < 0.03dp（肉眼不可见）时安静归零
            if (!isScrolling && abs(diff) < 0.0003f) {
                lagged[i] = target
                shiftDpStates[i].floatValue = 0f
            } else {
                // 非线性 tanh 软饱和曲线：小幅顺滑、大幅柔和收住
                val rawDp = diff * gainDp
                shiftDpStates[i].floatValue =
                    maxShiftDp * kotlin.math.tanh((rawDp / maxShiftDp).toDouble()).toFloat()
                allSettled = false
            }
        }
        return allSettled
    }

    /** 在 graphicsLayer 里调用：仅影响绘制层，不触发重组 */
    fun offsetPx(level: Int, density: Float): Float {
        if (!ThemeSettings.isAnimationEnabled) return 0f
        val clamped = level.coerceIn(0, maxLevels - 1)
        if (clamped == 0) return 0f
        return shiftDpStates[clamped].floatValue * density
    }

    /** 按元素此刻在屏幕上的纵向比例(0f=顶, 1f=底)连续插值计算甩尾偏移；顶部留 0.8 档轻微甩尾 */
    fun offsetPxAtYFraction(yFraction: Float, density: Float): Float {
        if (!ThemeSettings.isAnimationEnabled) return 0f
        val clampedFrac = yFraction.coerceIn(0f, 1f)
        val level = (0.8f + clampedFrac * 5.4f).coerceIn(0f, (maxLevels - 1).toFloat())
        val low = floor(level).toInt()
        val high = (low + 1).coerceAtMost(maxLevels - 1)
        val frac = level - low
        val dp = shiftDpStates[low].floatValue +
                (shiftDpStates[high].floatValue - shiftDpStates[low].floatValue) * frac
        return dp * density
    }
}

/** 记录元素纵向中心在窗口中的 Y（写入普通数组，滚动时零重组） */
fun Modifier.trackScreenYCenter(yHolder: FloatArray): Modifier =
    this.onGloballyPositioned { coords ->
        yHolder[0] = coords.positionInWindow().y + coords.size.height * 0.5f
    }

@Composable
fun rememberWhipTailState(
    pageState: ThreePageState,
    pageStiffness: Float = 300f
): WhipTailState {
    val view = LocalView.current
    val state = remember(pageState) { WhipTailState() }
    LaunchedEffect(pageState, pageStiffness) {
        var lastTarget = pageState.pagePos
        var lastWakeCount = pageState.animWakeCounter
        state.syncInitial(lastTarget)

        while (true) {
            // 静止时 0% CPU 休眠；拖动/发起切页动画/位置变化时立刻唤醒
            snapshotFlow {
                pageState.isAnimatingPage ||
                        pageState.isDragging ||
                        abs(pageState.pagePos - lastTarget) > 0.0001f ||
                        pageState.animWakeCounter != lastWakeCount
            }.first { it }
            lastWakeCount = pageState.animWakeCounter

            // 按当前屏幕真实刷新率算首帧 dt，避免 120Hz 屏首帧跳两倍
            val refreshRate = view.display?.refreshRate?.coerceIn(30f, 240f) ?: 60f
            val defaultDt = 1f / refreshRate
            var lastFrameNanos = 0L
            var prevTarget = lastTarget

            while (true) {
                val done = withFrameNanos { now ->
                    val rawDt = if (lastFrameNanos == 0L) defaultDt
                    else (now - lastFrameNanos) / 1_000_000_000f
                    lastFrameNanos = now
                    val dt = rawDt.coerceIn(0.001f, 0.032f)

                    // 同一帧内先推进页面弹簧
                    val pageSettled = if (pageState.isDragging) {
                        false
                    } else {
                        pageState.stepPageSpring(dt, pageStiffness)
                    }

                    // 同一帧内立刻用最新 pagePos 推进甩尾
                    val target = pageState.pagePos
                    val whipSettled = state.step(target, dt, pageState.isScrollInProgress) &&
                            abs(target - prevTarget) < 0.0001f
                    prevTarget = target

                    val allDone = pageSettled && whipSettled && !pageState.isDragging
                    if (allDone) lastTarget = target
                    allDone
                }
                if (done) break
            }
        }
    }
    return state
}
