@file:OptIn(ExperimentalHazeMaterialsApi::class)

package com.hydrogen.screentester

import dev.chrisbanes.haze.materials.ExperimentalHazeMaterialsApi
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import dev.chrisbanes.haze.HazeProgressive
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.materials.HazeMaterials
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// 主页卡片数据模型：originalIndex 为全量列表中的稳定下标，作为 LazyVerticalGrid 的 key（animateItem 依赖稳定 key）
private class HomeCard(
    val originalIndex: Int,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val activityClass: Class<*>
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
@Suppress("DEPRECATION")
fun HomePage(
    pageVisible: Boolean = true,
    whipState: WhipTailState? = null,
    topBarHazeState: HazeState? = null
) {
    val context = LocalContext.current
    val view = LocalView.current
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    var searchQuery by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    var animJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var isNewCharFirstFrame by remember { mutableStateOf(false) }

    var isFocused by remember { mutableStateOf(false) }
    var textFieldValue by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue("")) }
    var previousText by remember { mutableStateOf("") }
    var animStartIndex by remember { mutableIntStateOf(-1) }
    val textAlpha = remember { Animatable(1f) }
    val textBaselineShift = remember { Animatable(0f) }

    // 提示文字（Placeholder）的淡出动画
    val placeholderAlpha by animateFloatAsState(
        targetValue = if (isFocused || textFieldValue.text.isNotEmpty()) 0f else 0.6f,
        animationSpec = tween(durationMillis = 250),
        label = "placeholderAlpha"
    )

    // 精准计算当前帧新文字的实际透明度和上浮偏移
    val currentAlpha = if (isNewCharFirstFrame) 0f else textAlpha.value
    val currentShift = if (isNewCharFirstFrame) -0.3f else textBaselineShift.value
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val displayTextFieldValue = remember(textFieldValue, animStartIndex, currentAlpha, currentShift, onSurfaceColor) {
        val text = textFieldValue.text
        val annotatedString = buildAnnotatedString {
            if (animStartIndex in 0..text.length) {
                withStyle(SpanStyle(color = onSurfaceColor)) {
                    append(text.substring(0, animStartIndex))
                }
                withStyle(SpanStyle(color = onSurfaceColor.copy(alpha = currentAlpha), baselineShift = androidx.compose.ui.text.style.BaselineShift(currentShift))) {
                    append(text.substring(animStartIndex))
                }
            } else {
                withStyle(SpanStyle(color = onSurfaceColor)) {
                    append(text)
                }
            }
        }
        textFieldValue.copy(annotatedString = annotatedString)
    }

    // 动画状态核心管理
    var animationTrigger by remember { mutableIntStateOf(0) }
    val latestPageVisible by rememberUpdatedState(pageVisible)
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && latestPageVisible) {
                animationTrigger++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 清空搜索框的函数
    val clearSearch = {
        searchQuery = ""
        textFieldValue = androidx.compose.ui.text.input.TextFieldValue("")
        previousText = ""
        animStartIndex = -1
        isNewCharFirstFrame = false
        animJob?.cancel()
    }
    val searchBoxG2Shape = G2Shapes.searchBox
    val isDark = isSystemInDarkTheme()
    val density = LocalDensity.current

    // 屏幕宽度检测（用于判断页面是否可见）
    val configuration = LocalConfiguration.current
    val screenHeightPx = with(density) { configuration.screenHeightDp.dp.toPx() }.coerceAtLeast(1f)

    // 测试项数据列表
    val testItems = listOf(
        Triple("屏幕黑边遮挡测试", "适配 Android 12+ 物理圆角", Icons.Default.ScreenshotMonitor) to TestActivity::class.java,
        Triple("屏幕色彩与坏点测试", "纯色背景检测坏点与漏光", Icons.Default.FormatColorFill) to ColorTestActivity::class.java,
        Triple("屏幕灰阶测试", "检测屏幕色彩过渡与暗部细节", Icons.Default.Gradient) to GrayscaleTestActivity::class.java,
        Triple("屏幕白平衡测试", "多级离散灰阶检测各亮度下的色偏情况", Icons.Default.Tonality) to WhiteBalanceTestActivity::class.java,
        Triple("屏幕彩条测试", "显示 EBU/SMPTE 标准电视信号测试图", Icons.Default.ViewColumn) to ColorBarTestActivity::class.java,
        Triple("屏幕 HDR 检测", "检测是否支持显示 HDR", Icons.Default.WbSunny) to HDRTestActivity::class.java,
        Triple("屏幕触控测试", "通过网格填充检测屏幕断触与死角", Icons.Default.Gesture) to TouchTestActivity::class.java,
        Triple("多指触控检测", "检测屏幕支持的最大同时触控点数", Icons.Default.TouchApp) to MultiTouchActivity::class.java,
        Triple("触控采样率测试", "实时检测屏幕触控响应频率 (Hz)", Icons.Default.Speed) to TouchSamplingActivity::class.java,
        Triple("屏幕直尺", "手机当直尺，临时量个小东西", Icons.Default.Straighten) to RulerTestActivity::class.java
    )

    // 搜索关键词映射
    val searchKeywords = listOf(
        listOf("屏幕黑边遮挡测试"),
        listOf("屏幕色彩与坏点测试", "坏点"),
        listOf("屏幕灰阶测试", "灰阶"),
        listOf("屏幕白平衡测试", "平衡"),
        listOf("屏幕彩条测试", "彩条"),
        listOf("屏幕HDR检测", "屏幕 HDR 检测"),
        listOf("屏幕触控测试", "断触"),
        listOf("多指触控检测", "多点"),
        listOf("触控采样率测试", "采样率", "Hz"),
        listOf("屏幕直尺", "直尺", "尺子", "测量", "ruler")
    )

    val gridState = rememberLazyGridState()
    val fallbackHazeState = remember { HazeState() }
    val hazeState = topBarHazeState ?: fallbackHazeState

    // 标题飞跃动画状态
    val titleState = remember { CollapsingTitleState() }
    val headerScrollPx = if (gridState.firstVisibleItemIndex > 0) Float.MAX_VALUE
    else gridState.firstVisibleItemScrollOffset.toFloat()
    val collapseThresholdPx = 120f
    val isTopBarCollapsed = headerScrollPx > collapseThresholdPx
    var lastTopBarCollapsed by remember { mutableStateOf(isTopBarCollapsed) }
    if (isTopBarCollapsed && !lastTopBarCollapsed && titleState.hasHeader) {
        titleState.flightStartCenter = titleState.headerCenter
    }
    lastTopBarCollapsed = isTopBarCollapsed

    // 半跟手：过阈前跟着手指预备位移缩小(0→0.42)，过阈自动飞完；未过阈松手则轻柔回位
    val titleTargetProgress = when {
        isTopBarCollapsed -> 1f
        gridState.isScrollInProgress -> (headerScrollPx / collapseThresholdPx).coerceIn(0f, 1f) * 0.42f
        else -> 0f
    }
    val rawTitleProgress by animateFloatAsState(
        targetValue = titleTargetProgress,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = 380f,
            visibilityThreshold = 0.0002f
        ),
        label = "homeTitleFlyProgress"
    )
    val titleFlyActive = ThemeSettings.isAnimationEnabled && titleState.hasHeader && titleState.hasTopBar

    // 卡片模型与过滤结果：搜索时驱动网格重排（key 为稳定原始下标）
    val allCards = testItems.mapIndexed { index, item ->
        HomeCard(index, item.first.first, item.first.second, item.first.third, item.second)
    }
    val visibleCards = allCards.filter { card ->
        searchKeywords[card.originalIndex].any { it.contains(searchQuery, true) }
    }

    val isLarge = DeviceUtils.isLargeScreen()
    val topBarAlpha by animateFloatAsState(
        targetValue = if (isTopBarCollapsed) 1f else 0f,
        animationSpec = tween(450),
        label = "topBarAlpha"
    )
    val statusBarTopDp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    Box(
        modifier = Modifier
            .fillMaxSize()
            // Tab 可见性检测放在满宽 Box 上
            .onGloballyPositioned { coords ->
                titleState.rootCoords = coords
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (!ThemeSettings.topBarGradientBlur) Modifier.fadeOutAtTop(
                        fadeEnd = statusBarTopDp + 88.dp,
                        strength = { topBarAlpha }
                    ) else Modifier
                )
        ) {
        LazyVerticalGrid(
            state = gridState,
            // 自适应列数，最小列宽按屏幕分档：
            // 手机（sw<600dp）用 150dp —— 360dp 宽的 720p 机型也能排 2 列（168dp 会算出 1 列），
            //   横屏/较宽竖屏自动加列；大屏（sw≥600dp）用 168dp，平板 3~4 列
            columns = if (ThemeSettings.isGridView) {
                if (isLarge) GridCells.Adaptive(168.dp) else GridCells.Adaptive(150.dp)
            } else GridCells.Fixed(1),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(horizontal = 24.dp),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxHeight()
                // 大屏适配：内容限宽居中
                .widthIn(max = DeviceUtils.ContentMaxWidth)
                .hazeSource(hazeState, zIndex = 1f)
        ) {
            item(key = "header", span = { GridItemSpan(maxLineSpan) }) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Spacer(Modifier.statusBarsPadding())
                    Spacer(modifier = Modifier.height(80.dp))
                    Text(
                        text = "ScreenTester",
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .onGloballyPositioned { titleState.recordHeader(it) }
                            .graphicsLayer {
                                this.alpha = if (!titleFlyActive || rawTitleProgress <= 0.0005f) 1f else 0f
                            }
                    )
                    Spacer(modifier = Modifier.height(20.dp))
                    // 使用 Box 包裹，实现搜索框变长动画（按屏幕 Y 连续计算甩尾）
                    val searchBarY = remember { FloatArray(1) }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .trackScreenYCenter(searchBarY)
                            .graphicsLayer {
                                translationX = whipState?.offsetPxAtYFraction(searchBarY[0] / screenHeightPx, this.density) ?: 0f
                            }
                    ) {
                        // 搜索框宽度动画
                        val windowInfo = LocalWindowInfo.current
                        val screenWidthPx = windowInfo.containerSize.width
                        val density = LocalDensity.current
                        // 跟随内容限宽收敛
                        // 否则按窗口宽度算出来的搜索框会远超内容区，盖住旁边的视图切换按钮
                        val contentWidthDp = with(density) {
                            minOf(screenWidthPx.toDp(), DeviceUtils.ContentMaxWidth)
                        }
                        val searchBoxWidth by animateDpAsState(
                            targetValue = if (isFocused) {
                                // 聚焦时：占据整个内容宽度
                                contentWidthDp - 48.dp // 减去左右 padding
                            } else {
                                // 未聚焦时：占据部分宽度（留出按钮空间）
                                contentWidthDp - 48.dp - 56.dp - 12.dp // 减去 padding、按钮宽度、间距
                            },
                            animationSpec = spring(
                                dampingRatio = 0.8f,
                                stiffness = 300f
                            ),
                            label = "searchBoxWidth"
                        )

                        Surface(
                            modifier = Modifier
                                .width(searchBoxWidth)
                                .height(56.dp),
                            shape = searchBoxG2Shape,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(0.7f)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 18.dp)
                            ) {
                                Icon(Icons.Default.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.width(10.dp))
                                Box(
                                    modifier = Modifier.weight(1f),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    Text(
                                        text = "搜索测试项",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.alpha(placeholderAlpha)
                                    )

                                    BasicTextField(
                                        value = displayTextFieldValue,
                                        onValueChange = { newValue ->
                                            val currentText = newValue.text

                                            if (currentText.length > previousText.length && currentText.startsWith(previousText)) {
                                                animStartIndex = previousText.length
                                                isNewCharFirstFrame = true

                                                animJob?.cancel()
                                                if (ThemeSettings.isAnimationEnabled) {
                                                    animJob = scope.launch {
                                                        textAlpha.snapTo(0f)
                                                        textBaselineShift.snapTo(-0.3f)
                                                        isNewCharFirstFrame = false
                                                        launch { textAlpha.animateTo(1f, tween(250)) }
                                                        textBaselineShift.animateTo(0f, tween(200, easing = FastOutSlowInEasing))
                                                    }
                                                } else {
                                                    isNewCharFirstFrame = false
                                                }
                                            } else {
                                                animStartIndex = -1
                                                isNewCharFirstFrame = false
                                                animJob?.cancel()
                                            }

                                            textFieldValue = androidx.compose.ui.text.input.TextFieldValue(
                                                text = newValue.text,
                                                selection = newValue.selection,
                                                composition = newValue.composition
                                            )
                                            previousText = currentText
                                            searchQuery = currentText
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .onFocusChanged { isFocused = it.isFocused },
                                        singleLine = true,
                                        textStyle = TextStyle(
                                            color = Color.Unspecified,
                                            fontSize = MaterialTheme.typography.bodyLarge.fontSize
                                        ),
                                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary)
                                    )
                                }

                                // 清除按钮
                                androidx.compose.animation.AnimatedVisibility(
                                    visible = searchQuery.isNotEmpty(),
                                    enter = fadeIn(tween(200)),
                                    exit = fadeOut(tween(200))
                                ) {
                                    IconButton(
                                        onClick = {
                                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                            clearSearch()
                                        },
                                        modifier = Modifier.size(24.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Clear,
                                            contentDescription = "清除搜索",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }

                        // 视图切换按钮（搜索框聚焦时隐藏）
                        androidx.compose.animation.AnimatedVisibility(
                            visible = !isFocused,
                            enter = fadeIn(tween(250)),
                            exit = fadeOut(tween(200)),
                            modifier = Modifier.align(Alignment.CenterEnd)
                        ) {
                            Surface(
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(CircleShape)  // 裁切阴影到按钮形状
                                    .clickable {
                                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        ThemeSettings.saveGridViewConfig(context, !ThemeSettings.isGridView)
                                    },
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(0.7f)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center
                                ) {
                                    AnimatedContent(
                                        targetState = ThemeSettings.isGridView,
                                        transitionSpec = {
                                            fadeIn(tween(300)) togetherWith fadeOut(tween(300))
                                        },
                                        label = "viewModeIcon"
                                    ) { isGrid ->
                                        Icon(
                                            imageVector = if (isGrid) Icons.AutoMirrored.Filled.ViewList else Icons.Default.GridView,
                                            contentDescription = if (isGrid) "切换到列表视图" else "切换到网格视图",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))

                    // 更新提示横幅
                    val updateBannerY = remember { FloatArray(1) }
                    androidx.compose.animation.AnimatedVisibility(
                        visible = GlobalUpdateState.hasNewVersion,
                        modifier = Modifier
                            .trackScreenYCenter(updateBannerY)
                            .graphicsLayer {
                                translationX = whipState?.offsetPxAtYFraction(updateBannerY[0] / screenHeightPx, this.density) ?: 0f
                            },
                        enter = expandVertically(animationSpec = tween(300, easing = FastOutSlowInEasing)) + fadeIn(tween(300)),
                        exit = shrinkVertically(animationSpec = tween(300, easing = FastOutSlowInEasing)) + fadeOut(tween(300))
                    ) {
                        var showUpdateDialog by remember { mutableStateOf(false) }
                        var showLinkDialog by remember { mutableStateOf<String?>(null) }
                        val bannerG2Shape = G2Shapes.card

                        // 更新横幅
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(bannerG2Shape)
                                .clickable {
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    showUpdateDialog = true
                                },
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                            shape = bannerG2Shape
                        ) {
                            Row(
                                modifier = Modifier.padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.SystemUpdate,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(24.dp)
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "发现新版本：${GlobalUpdateState.latestVersionName}",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                    Text(
                                        text = "点击查看详情",
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f)
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Default.ChevronRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.5f)
                                )
                            }
                        }

                        val systemCornerRadius = getSystemCornerRadius()

                        // 更新弹窗
                        if (showUpdateDialog) {
                            UpdateSheetDialog(onDismiss = { showUpdateDialog = false })
                        }
                    }

                    // QQ加群横幅（首次进入主页显示，仅一次，30秒未点击自动消失）
                    val qqPrefs = context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
                    var showQQBanner by remember { mutableStateOf(!qqPrefs.getBoolean("qq_group_dialog_shown", false)) }
                    var showQQDialog by remember { mutableStateOf(false) }

                    val markQQShown = {
                        showQQBanner = false
                        qqPrefs.edit().putBoolean("qq_group_dialog_shown", true).apply()
                    }

                    LaunchedEffect(showQQBanner) {
                        if (showQQBanner) {
                            delay(30_000)
                            markQQShown()
                        }
                    }

                    val qqBannerY = remember { FloatArray(1) }
                    androidx.compose.animation.AnimatedVisibility(
                        visible = showQQBanner,
                        modifier = Modifier
                            .trackScreenYCenter(qqBannerY)
                            .graphicsLayer {
                                translationX = whipState?.offsetPxAtYFraction(qqBannerY[0] / screenHeightPx, this.density) ?: 0f
                            },
                        enter = expandVertically(animationSpec = tween(300, easing = FastOutSlowInEasing)) + fadeIn(tween(300)),
                        exit = shrinkVertically(animationSpec = tween(300, easing = FastOutSlowInEasing)) + fadeOut(tween(300))
                    ) {
                        Column {
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 8.dp)
                                    .clip(G2Shapes.card)
                                    .clickable {
                                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        showQQDialog = true
                                    },
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                                shape = G2Shapes.card
                            ) {
                                Row(
                                    modifier = Modifier.padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.QuestionAnswer,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(24.dp)
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "加入QQ交流群",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 14.sp,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                        Text(
                                            text = "群号：1035224343",
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f)
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.Default.ChevronRight,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.5f)
                                    )
                                }
                            }
                        }
                    }

                    if (showQQDialog) {
                        QQGroupDialog(onDismiss = { showQQDialog = false; markQQShown() })
                    }

                    // 旧版曲线提示横幅：升级上来的老用户（非全新安装）且仍在新版曲线时显示一次
                    val curvePrefs = context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
                    val currentVersionName = try {
                        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
                    } catch (e: Exception) {
                        ""
                    }
                    // 3.0 起 fresh_install 不分新装/升级都会写：只有「本版本全新安装」才不需要横幅，
                    // 旧版本升上来的都算升级
                    val lastVersionName = curvePrefs.getString("last_version_name", null)
                    val freshInstallVersion = curvePrefs.getString("fresh_install_version", null)
                    val isFreshInstallOfCurrent = curvePrefs.getBoolean("fresh_install", false) && (
                            if (freshInstallVersion != null) {
                                freshInstallVersion == currentVersionName
                            } else {
                                lastVersionName == null || lastVersionName == currentVersionName
                            }
                            )
                    var showCurveBanner by remember {
                        mutableStateOf(
                            !isFreshInstallOfCurrent &&
                                    !curvePrefs.getBoolean("soft_curve_banner_shown", false) &&
                                    !ThemeSettings.useCustomRadius && !ThemeSettings.useG1CurveEnabled
                        )
                    }
                    LaunchedEffect(Unit) {
                        curvePrefs.edit().putString("last_version_name", currentVersionName).apply()
                    }
                    // 记录本次版本名，之后的版本升级判断用（本次首发场景靠 fresh_install 区分）
                    LaunchedEffect(Unit) {
                        curvePrefs.edit().putString("last_version_name", currentVersionName).apply()
                    }
                    val markCurveBannerShown = {
                        showCurveBanner = false
                        curvePrefs.edit().putBoolean("soft_curve_banner_shown", true).apply()
                    }
                    LaunchedEffect(showCurveBanner) {
                        if (showCurveBanner) {
                            delay(30_000)
                            markCurveBannerShown()
                        }
                    }

                    val curveBannerY = remember { FloatArray(1) }
                    androidx.compose.animation.AnimatedVisibility(
                        visible = showCurveBanner,
                        modifier = Modifier
                            .trackScreenYCenter(curveBannerY)
                            .graphicsLayer {
                                translationX = whipState?.offsetPxAtYFraction(curveBannerY[0] / screenHeightPx, this.density) ?: 0f
                            },
                        enter = expandVertically(animationSpec = tween(300, easing = FastOutSlowInEasing)) + fadeIn(tween(300)),
                        exit = shrinkVertically(animationSpec = tween(300, easing = FastOutSlowInEasing)) + fadeOut(tween(300))
                    ) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp)
                                .clip(G2Shapes.card)
                                .clickable {
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    SettingsNavRequests.skipEnterAnimation = true
                                    SettingsNavRequests.targetPage = 1
                                    SettingsNavRequests.pageRequestId++
                                    markCurveBannerShown()
                                },
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                            shape = G2Shapes.card
                        ) {
                            Row(
                                modifier = Modifier.padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AutoFixHigh,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(24.dp)
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "圆角曲线已升级为「柔弧」",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                    Text(
                                        text = "点击前往设置，可切换 G1 / 旧版曲线",
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f)
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "关闭",
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.5f),
                                    modifier = Modifier
                                        .size(26.dp)
                                        .clip(CircleShape)
                                        .clickable {
                                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                            markCurveBannerShown()
                                        }
                                        .padding(4.dp)
                                )
                            }
                        }
                    }
                }
            }


            // 测试卡片：animateItem 管平滑归位与淡出，手写瀑布管入场，按屏幕 Y 连续计算甩尾
            itemsIndexed(
                items = visibleCards,
                key = { _, card -> "card_${card.originalIndex}" },
                span = { _, _ -> if (ThemeSettings.isGridView) GridItemSpan(1) else GridItemSpan(maxLineSpan) }
            ) { visibleIndex, card ->
                if (!ThemeSettings.isAnimationEnabled) {
                    // 动画关闭：直接渲染
                    Box(modifier = Modifier.fillMaxWidth()) {
                        HomeCardItem(card) {
                            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                            context.startActivity(Intent(context, card.activityClass))
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateItem(
                                fadeInSpec = null,
                                placementSpec = spring(
                                    dampingRatio = 0.8f,
                                    stiffness = 350f,
                                    visibilityThreshold = IntOffset.VisibilityThreshold
                                ),
                                fadeOutSpec = tween(200, easing = FastOutSlowInEasing) // 被搜索过滤时淡出
                            )
                    ) {
                        val alpha = remember { Animatable(0f) }
                        val offsetY = remember { Animatable(30f) }

                        LaunchedEffect(animationTrigger) {
                            if (alpha.value > 0.1f) {
                                launch { alpha.animateTo(0f, tween(150)) }
                                offsetY.animateTo(30f, tween(150, easing = FastOutSlowInEasing))
                            } else {
                                offsetY.snapTo(30f)
                            }

                            // 用过滤后的序号做瀑布延迟，避免搜索结果出现空拍
                            delay(visibleIndex * 40L)
                            launch { alpha.animateTo(1f, tween(300)) }
                            offsetY.animateTo(0f, tween(300, easing = FastOutSlowInEasing))
                        }
                        val cardY = remember { FloatArray(1) }
                        Box(
                            modifier = Modifier
                                .trackScreenYCenter(cardY)
                                .graphicsLayer {
                                    this.alpha = alpha.value
                                    this.translationY = offsetY.value
                                    this.translationX = whipState?.offsetPxAtYFraction(cardY[0] / screenHeightPx, this.density) ?: 0f
                                }
                        ) {
                            HomeCardItem(card) {
                                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                context.startActivity(Intent(context, card.activityClass))
                            }
                        }
                    }
                }
            }

            // 搜索无结果提示
            if (searchQuery.isNotEmpty()) {
                item(key = "no_result", span = { GridItemSpan(maxLineSpan) }) {
                    val isNoResult = visibleCards.isEmpty()

                    // 使用动画状态来控制显示
                    val showNoResult = remember { mutableStateOf(false) }
                    LaunchedEffect(isNoResult, searchQuery) {
                        if (isNoResult) {
                            if (ThemeSettings.isAnimationEnabled) {
                                // 动画开启：延迟一小段时间再显示，确保动画能播放
                                delay(50)
                            }
                            showNoResult.value = true
                        } else {
                            showNoResult.value = false
                        }
                    }

                    // 根据动效开关决定是否使用动画
                    if (ThemeSettings.isAnimationEnabled) {
                        AnimatedVisibility(
                            visible = showNoResult.value,
                            enter = fadeIn(tween(300)) + slideInVertically(
                                initialOffsetY = { it / 2 },
                                animationSpec = tween(300, easing = FastOutSlowInEasing)
                            ),
                            exit = fadeOut(tween(200)) + slideOutVertically(
                                targetOffsetY = { it / 2 },
                                animationSpec = tween(200, easing = FastOutSlowInEasing)
                            )
                        ) {
                            NoResultContent(searchQuery)
                        }
                    } else {
                        // 动画关闭：直接显示，无动画
                        if (showNoResult.value) {
                            NoResultContent(searchQuery)
                        }
                    }
                }
            }

            item(key = "footer", span = { GridItemSpan(maxLineSpan) }) { Spacer(modifier = Modifier.height(200.dp)) }
        }
        }

        // 顶栏：模糊/渐变底带独立淡入，标题由飞跃层与落地小标题无缝接力
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
        ) {
            if (ThemeSettings.topBarGradientBlur) {
                TopBarHazeBand(
                    hazeState = hazeState,
                    modifier = Modifier
                        .matchParentSize()
                        .graphicsLayer { this.alpha = topBarAlpha }
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (ThemeSettings.topBarGradientBlur) Modifier else Modifier.padding(bottom = 32.dp))
                    .statusBarsPadding()
                    .heightIn(min = 56.dp)
                    .padding(start = 24.dp, end = 24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "ScreenTester",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .onGloballyPositioned { titleState.recordTopBar(it) }
                        .graphicsLayer {
                            this.alpha = if (!titleFlyActive) topBarAlpha
                            else if (rawTitleProgress >= 0.9995f) 1f else 0f
                        }
                )
            }
        }

        FlyingTitleOverlay(
            text = "ScreenTester",
            state = titleState,
            rawProgress = rawTitleProgress,
            isCollapsed = isTopBarCollapsed,
            active = titleFlyActive
        )
    }
}

// 按视图模式渲染卡片（动效开=变形卡连续过渡；关=直接切换）
@Composable
private fun HomeCardItem(card: HomeCard, onClick: () -> Unit) {
    if (!ThemeSettings.isAnimationEnabled) {
        // 动效关闭：直接切换
        if (ThemeSettings.isGridView) {
            TestItemGrid(card.title, card.subtitle, card.icon, onClick)
        } else {
            TestItemRow(card.title, card.subtitle, card.icon, onClick)
        }
    } else {
        MorphingHomeCard(card, onClick)
    }
}

// 网格/列表共用的变形卡
@Composable
private fun MorphingHomeCard(card: HomeCard, onClick: () -> Unit) {
    val isGrid = ThemeSettings.isGridView
    val density = LocalDensity.current
    var textBlockHeightDp by remember { mutableStateOf(24.dp) } // 文字块实测高度（首帧用估算值）

    val floatSpec = tween<Float>(250, easing = FastOutSlowInEasing)
    val fontSpec = tween<Float>(250, easing = FastOutSlowInEasing) // 字号随形态连续缩放
    val dpSpec = tween<Dp>(250, easing = FastOutSlowInEasing)
    val heightSpec = spring<Dp>(dampingRatio = 0.75f, stiffness = 400f) // 弹性高度，提供 Q 弹手感
    val widthSpec = tween<Dp>(250, easing = FastOutSlowInEasing)

    val cardHeight by animateDpAsState(if (isGrid) 150.dp else 84.dp, heightSpec, label = "cardHeight")
    val cardBg by animateColorAsState(
        if (isGrid) lerp(MaterialTheme.colorScheme.background, MaterialTheme.colorScheme.surfaceVariant, 0.5f)
        else MaterialTheme.colorScheme.background,
        tween(250, easing = FastOutSlowInEasing),
        label = "cardBg"
    )
    val iconBoxSize by animateDpAsState(if (isGrid) 48.dp else 52.dp, dpSpec, label = "iconBox")
    val iconSize by animateDpAsState(if (isGrid) 24.dp else 28.dp, dpSpec, label = "icon")
    val titleSize by animateFloatAsState(if (isGrid) 13f else 16f, fontSpec, label = "titleSize")
    val subtitleSize by animateFloatAsState(if (isGrid) 11f else 13f, fontSpec, label = "subtitleSize")
    val textStart by animateDpAsState(if (isGrid) 16.dp else 84.dp, dpSpec, label = "textStart")
    val textEnd by animateDpAsState(if (isGrid) 16.dp else 56.dp, dpSpec, label = "textEnd")
    val textOffsetY by animateDpAsState(if (isGrid) 59.dp - textBlockHeightDp / 2 else 0.dp, dpSpec, label = "textOffsetY")
    val spacerHeight by animateDpAsState(if (isGrid) 4.dp else 0.dp, dpSpec, label = "spacerH")
    val chevronAlpha by animateFloatAsState(if (isGrid) 0f else 1f, floatSpec, label = "chevron")

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        // 卡片宽度连续过渡
        val cardWidth by animateDpAsState(maxWidth, widthSpec, label = "cardWidth")

        Box(
            modifier = Modifier
                .wrapContentSize(Alignment.TopStart, unbounded = true) // 超宽时靠左放置而非居中，避免图标被挤出屏幕左侧
                .width(cardWidth)
                .height(cardHeight)
                .clip(G2Shapes.gridCard)
                .drawBehind { drawRect(cardBg) }
                .clickable { onClick() }
        ) {
            // 文字块
            Column(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxWidth()
                    .padding(start = textStart, end = textEnd)
                    .onSizeChanged { with(density) { textBlockHeightDp = it.height.toDp() } }
                    .offset { IntOffset(0, textOffsetY.roundToPx()) }
            ) {
                Text(
                    text = card.title,
                    fontWeight = FontWeight.Bold,
                    fontSize = titleSize.sp,
                    maxLines = 2
                )
                Spacer(modifier = Modifier.height(spacerHeight))
                Text(
                    text = card.subtitle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = subtitleSize.sp,
                    lineHeight = 14.sp,
                    maxLines = 2
                )
            }
            // 图标
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset(x = 16.dp, y = 16.dp)

                    .size(iconBoxSize)
                    .background(MaterialTheme.colorScheme.primaryContainer, G2Shapes.icon),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = card.icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(iconSize)
                )
            }
            // 列表态右箭头
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f * chevronAlpha),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 16.dp)
                    .graphicsLayer { this.alpha = chevronAlpha }
            )
        }
    }
}

@Composable
fun TestItemRow(title: String, subtitle: String, icon: ImageVector, onClick: () -> Unit, cardModifier: Modifier = Modifier, titleModifier: Modifier = Modifier, subtitleModifier: Modifier = Modifier, iconBoxModifier: Modifier = Modifier, iconModifier: Modifier = Modifier) {
    Surface(modifier = cardModifier.fillMaxWidth().clip(G2Shapes.gridCard).clickable { onClick() }, color = Color.Transparent) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            val iconG2Shape = G2Shapes.icon

            Box(iconBoxModifier.size(52.dp).background(MaterialTheme.colorScheme.primaryContainer, iconG2Shape), contentAlignment = Alignment.Center) {
                Icon(imageVector = icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = iconModifier.size(28.dp))
            }
            Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                Text(text = title, fontWeight = FontWeight.Bold, modifier = titleModifier)
                Text(text = subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, modifier = subtitleModifier)
            }
            Icon(imageVector = Icons.Default.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(0.4f))
        }
    }
}

@Composable
fun TestItemGrid(title: String, subtitle: String, icon: ImageVector, onClick: () -> Unit, cardModifier: Modifier = Modifier, titleModifier: Modifier = Modifier, subtitleModifier: Modifier = Modifier, iconBoxModifier: Modifier = Modifier, iconModifier: Modifier = Modifier) {
    val iconG2Shape = G2Shapes.gridCard

    val iconShape = G2Shapes.icon

    Card(
        modifier = cardModifier
            .fillMaxWidth()
            .height(150.dp)  // 固定高度，确保所有卡片一致
            .clip(iconG2Shape)  // 裁切阴影到卡片形状
            .clickable { onClick() },
        shape = iconG2Shape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            horizontalAlignment = Alignment.Start,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                iconBoxModifier
                    .size(48.dp)
                    .background(MaterialTheme.colorScheme.primaryContainer, iconShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = iconModifier.size(24.dp)
                )
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.Start  // 左对齐
            ) {
                Text(
                    text = title,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Start,  // 左对齐
                    maxLines = 2,
                    modifier = titleModifier
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    textAlign = TextAlign.Start,  // 左对齐
                    maxLines = 2,
                    lineHeight = 14.sp,
                    modifier = subtitleModifier
                )
            }
        }
    }
}

// 搜索无结果提示内容组件
@Composable
fun NoResultContent(searchQuery: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = Icons.Default.SearchOff,
            contentDescription = null,
            modifier = Modifier.size(64.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "没有找到 \"$searchQuery\" 相关的测试项",
            fontSize = 16.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            textAlign = TextAlign.Center
        )
    }
}

@Composable
fun UpdateSheetDialog(
    onDismiss: () -> Unit
) {
    val view = LocalView.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val systemCornerRadius = getSystemCornerRadius()
    val downloadState = GlobalUpdateState.downloadState
    DownloadProgressPoller(downloadState)

    // Android 13+ 通知权限：开始下载前请求一次
    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    fun startDownloadWithPermission(url: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        downloadState.start(context, url, "ScreenTester_${GlobalUpdateState.latestVersionName}.apk")
    }
    // 数字上浮动画：拆分十位和个位
    val downloadPercent by animateFloatAsState(
        targetValue = downloadState.progress,
        animationSpec = tween(200),
        label = "dlProgressAnim"
    )
    var showLinkDialog by remember { mutableStateOf<String?>(null) }
    var showDownloadConfirm by remember { mutableStateOf(false) }
    var pendingDownloadUrl by remember { mutableStateOf("") }

    // 把手可拉长的上限：屏高 70% 减去日志区与其他固定高度；空间不足（小屏）时禁用
    val density = LocalDensity.current
    val screenH = LocalConfiguration.current.screenHeightDp.dp
    val expandCapDp = (screenH * 0.7f - 250.dp - 200.dp).coerceAtLeast(0.dp)
    val expandMaxPx = if (expandCapDp > 48.dp) with(density) { expandCapDp.toPx() } else 0f

    G2BottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = systemCornerRadius, topEnd = systemCornerRadius),
        scrimColor = Color.Black.copy(alpha = 0.5f),
        expandMaxPx = if (expandMaxPx > 0f) expandMaxPx else null,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(vertical = 12.dp).width(40.dp).height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
            )
        }
    ) { onClose ->
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp)
        ) {
            Text(
                text = "发现新版本 ${GlobalUpdateState.latestVersionName}",
                fontWeight = FontWeight.Bold, fontSize = 20.sp,
                modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(16.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f))
            Spacer(Modifier.height(16.dp))
            MarkdownText(
                text = GlobalUpdateState.latestChangelog,
                fontSize = 14.sp, lineHeight = 20.sp,
                textColor = MaterialTheme.colorScheme.onSurface.toArgb(),
                linkColor = MaterialTheme.colorScheme.primary.toArgb(),
                highlightColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f).toArgb(),
                onLinkClick = { showLinkDialog = it },
                // 滚动交给 TextView 自己（LinkOnlyMovementMethod）：选择手柄拖到边缘时才能自动滚动；
                // 把手拉长时日志区随之变高（heightIn(max) ⇒ 内容不足时自然矮，不留白）
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 250.dp + with(density) { LocalSheetExpandPx.current.toDp() })
            )
            // 浏览器下载
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier
                        .clip(G2Shapes.button)
                        .clickable {
                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(UpdateManager.releasePageUrl())))
                        }
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "浏览器下载",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                    )
                }
            }
            Spacer(Modifier.height(1.dp))
            // 稍后 + 忽略
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        onClose()
                    },
                    modifier = Modifier.weight(1f).height(48.dp), shape = G2Shapes.button,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                ) { Text("稍后", fontWeight = FontWeight.Bold) }
                Button(
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        onClose()
                        GlobalUpdateState.hasNewVersion = false
                        UpdateManager.ignoreVersion(context, GlobalUpdateState.latestVersionName)
                    },
                    modifier = Modifier.weight(1f).height(48.dp), shape = G2Shapes.button,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                ) { Text("忽略此版本", fontWeight = FontWeight.Bold) }
            }
            Spacer(Modifier.height(12.dp))
            // 下载按钮
            val isDownloading = downloadState.status == DownloadStatus.Downloading
            val isPaused = downloadState.status == DownloadStatus.Paused
            val isError = downloadState.status == DownloadStatus.Error
            val dlModifier = when {
                isPaused -> Modifier
                    .fillMaxWidth().height(48.dp).clip(G2Shapes.button)
                    .background(MaterialTheme.colorScheme.primary)
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                startDownloadWithPermission(GlobalUpdateState.latestDownloadUrl ?: UpdateManager.releasePageUrl())
                            },
                            onLongPress = {
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                downloadState.cancel(context)
                            }
                        )
                    }
                isDownloading -> Modifier
                    .fillMaxWidth().height(48.dp).clip(G2Shapes.button)
                    .background(MaterialTheme.colorScheme.primary)
                    .clickable {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        downloadState.pause()
                    }
                else -> Modifier
                    .fillMaxWidth().height(48.dp).clip(G2Shapes.button)
                    .background(MaterialTheme.colorScheme.primary)
                    .clickable {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        when (downloadState.status) {
                            DownloadStatus.Idle, DownloadStatus.Error -> {
                                val url = GlobalUpdateState.latestDownloadUrl ?: UpdateManager.releasePageUrl()
                                val cm = context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
                                if (cm?.isActiveNetworkMetered == true) {
                                    pendingDownloadUrl = url; showDownloadConfirm = true
                                } else {
                                    startDownloadWithPermission(url)
                                }
                            }
                            DownloadStatus.Done -> downloadState.install(context, "ScreenTester_${GlobalUpdateState.latestVersionName}.apk")
                            else -> { }
                        }
                    }
            }
            Box(modifier = dlModifier, contentAlignment = Alignment.Center) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    AnimatedContent(
                        targetState = when (downloadState.status) {
                            DownloadStatus.Downloading -> "downloading"
                            DownloadStatus.Done -> "done"
                            DownloadStatus.Paused -> "paused"
                            DownloadStatus.Error -> "error"
                            else -> "idle"
                        },
                        transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(200)) },
                        label = "downloadLabel"
                    ) { state ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            when (state) {
                                "idle" -> Text("下载", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimary)
                                "error" -> Text("下载失败", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimary)
                                "downloading" -> {
                                    Text("已下载 ", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimary)
                                    val pct = (downloadState.progress * 100).toInt()
                                    AnimatedContent(
                                        targetState = pct,
                                        transitionSpec = {
                                            if (targetState > initialState) {
                                                (slideInVertically { it / 4 } + fadeIn(tween(200))) togetherWith
                                                        (slideOutVertically { -it / 4 } + fadeOut(tween(200)))
                                            } else if (targetState < initialState) {
                                                (slideInVertically { -it / 4 } + fadeIn(tween(200))) togetherWith
                                                        (slideOutVertically { it / 4 } + fadeOut(tween(200)))
                                            } else {
                                                fadeIn(tween(200)) togetherWith fadeOut(tween(200))
                                            }
                                        },
                                        label = "pctDigit"
                                    ) { n ->
                                        Text("$n", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimary)
                                    }
                                    Text("%", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimary)
                                }
                                "done" -> Text("安装", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimary)
                                "paused" -> Text("已暂停", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimary)
                            }
                        }
                    }
                    if (isDownloading) {
                        Spacer(Modifier.width(10.dp))
                        CircularProgressIndicator(
                            progress = { downloadPercent },
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }

    // 流量下载确认弹窗
    if (showDownloadConfirm) {
        G2BottomSheet(
            onDismissRequest = { showDownloadConfirm = false },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = systemCornerRadius, topEnd = systemCornerRadius),
            scrimColor = Color.Black.copy(alpha = 0.5f),
            dragHandle = {
                Box(Modifier.padding(vertical = 12.dp).width(40.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)))
            }
        ) { onClose ->
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp)) {
                Text("流量提醒", fontWeight = FontWeight.Bold, fontSize = 20.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                Text("当前为移动网络，是否继续下载？", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                Spacer(Modifier.height(24.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        onClose()
                    }, modifier = Modifier.weight(1f).height(48.dp), shape = G2Shapes.button) { Text("取消") }
                    Button(onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        onClose()
                        startDownloadWithPermission(pendingDownloadUrl)
                    }, modifier = Modifier.weight(1f).height(48.dp), shape = G2Shapes.button) { Text("继续", fontWeight = FontWeight.Bold) }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    // 链接确认弹窗
    if (showLinkDialog != null) {
        LinkConfirmDialog(url = showLinkDialog ?: "", onDismiss = { showLinkDialog = null })
    }
}

class CollapsingTitleState {
    var rootCoords: LayoutCoordinates? = null
    var headerCenter by mutableStateOf(Offset.Zero)
    var headerSize = IntSize.Zero
    var topBarCenter by mutableStateOf(Offset.Zero)
    var topBarSize = IntSize.Zero
    var flightStartCenter = Offset.Zero
    var hasHeader = false
    var hasTopBar = false

    fun recordHeader(coords: LayoutCoordinates) {
        val root = rootCoords ?: return
        if (!root.isAttached || !coords.isAttached) return
        val topLeft = root.localPositionOf(coords, Offset.Zero)
        headerSize = coords.size
        headerCenter = Offset(topLeft.x + coords.size.width * 0.5f, topLeft.y + coords.size.height * 0.5f)
        hasHeader = true
    }

    fun recordTopBar(coords: LayoutCoordinates) {
        val root = rootCoords ?: return
        if (!root.isAttached || !coords.isAttached) return
        val topLeft = root.localPositionOf(coords, Offset.Zero)
        topBarSize = coords.size
        topBarCenter = Offset(topLeft.x + coords.size.width * 0.5f, topLeft.y + coords.size.height * 0.5f)
        hasTopBar = true
    }
}

// 标题层动态字重平滑形变
@Composable
fun FlyingTitleOverlay(
    text: String,
    state: CollapsingTitleState,
    rawProgress: Float,
    isCollapsed: Boolean,
    active: Boolean
) {
    val p = rawProgress
    val isFlying = active && p > 0.0005f && p < 0.9995f
    // 按 10 为步进改变字重(900→700)：HyperOS 可变字体逐帧顺滑变细，且只缓存少量字形
    val dynamicWeight = (900 - ((200f * p).toInt() / 10) * 10).coerceIn(700, 900)

    Text(
        text = text,
        style = MaterialTheme.typography.displaySmall,
        fontWeight = FontWeight(dynamicWeight),
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.graphicsLayer {
            alpha = if (isFlying) 1f else 0f
            if (isFlying) {
                val startC = if (isCollapsed) state.flightStartCenter else state.headerCenter
                val endC = state.topBarCenter
                val startW = state.headerSize.width.toFloat().coerceAtLeast(1f)
                val endW = state.topBarSize.width.toFloat().coerceAtLeast(1f)
                val curW = size.width.coerceAtLeast(1f)
                val curH = size.height.coerceAtLeast(1f)
                val targetW = startW + (endW - startW) * p
                val scale = (targetW / curW).coerceIn(0.4f, 1.2f)
                val cx = startC.x + (endC.x - startC.x) * p
                val cy = startC.y + (endC.y - startC.y) * p
                transformOrigin = TransformOrigin(0.5f, 0.5f)
                translationX = cx - curW * 0.5f
                translationY = cy - curH * 0.5f
                scaleX = scale
                scaleY = scale
            }
        }
    )
}