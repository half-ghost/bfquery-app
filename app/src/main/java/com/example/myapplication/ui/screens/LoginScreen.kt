package com.example.myapplication.ui.screens

import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Login
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import coil.compose.AsyncImage
import com.example.myapplication.BfApiClient
import com.example.myapplication.GameStats
import com.example.myapplication.R
import com.example.myapplication.SessionManager
import com.example.myapplication.UserAccountData
import com.example.myapplication.UserSession
import com.example.myapplication.WebLoginActivity

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoginScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    // 直接在 Composition 首次加载时同步获取 Session 与缓存数据，零闪烁瞬间渲染！
    var session by remember { mutableStateOf<UserSession?>(SessionManager.getSession(context)) }
    var accountData by remember { mutableStateOf<UserAccountData?>(SessionManager.getCachedAccountData(context)) }
    val isSessionExpired by SessionManager.sessionExpiredFlow.collectAsState()
    var isLoadingData by remember { mutableStateOf(false) }
    var isRefreshing by remember { mutableStateOf(false) }
    var selectedPlatformTab by remember { mutableIntStateOf(0) }

    val platformKeys = listOf("pc", "ps4", "xboxone")
    val pullToRefreshState = rememberPullToRefreshState()

    if (pullToRefreshState.isRefreshing) {
        LaunchedEffect(true) {
            if (session != null) {
                isRefreshing = true
                val freshData = BfApiClient.fetchUserAccountData(context)
                if (freshData != null) {
                    accountData = freshData
                    SessionManager.saveAccountData(context, freshData)
                }
                isRefreshing = false
            }
            pullToRefreshState.endRefresh()
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val currentSession = SessionManager.getSession(context)
                session = currentSession
                if (currentSession != null) {
                    val cached = SessionManager.getCachedAccountData(context)
                    if (cached != null) {
                        accountData = cached
                    }
                } else {
                    accountData = null
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(session) {
        if (session != null && accountData == null) {
            isLoadingData = true
            val freshData = BfApiClient.fetchUserAccountData(context)
            if (freshData != null) {
                accountData = freshData
                SessionManager.saveAccountData(context, freshData)
            }
            isLoadingData = false
        }
    }

    val scrollState = rememberScrollState()

    Box(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(pullToRefreshState.nestedScrollConnection)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val currentSession = session
            if (currentSession == null) {
                // ==================== 未登录状态 ====================
                Spacer(modifier = Modifier.height(32.dp))

                // 默认未登录头像
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.size(96.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.AccountCircle,
                            contentDescription = null,
                            modifier = Modifier.size(72.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = stringResource(R.string.status_not_logged_in),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(24.dp))

                // 点击登录按钮
                Button(
                    onClick = {
                        val intent = Intent(context, WebLoginActivity::class.java)
                        context.startActivity(intent)
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.padding(horizontal = 32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Login,
                        contentDescription = null
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(text = stringResource(R.string.btn_click_to_login))
                }
            } else {
                // ==================== 已登录状态 ====================
                val data = accountData
                val avatarUrl = data?.profile?.avatarUrl ?: ""
                val displayName = data?.profile?.displayName ?: "战地玩家"

                // 若启动验证 / 查询时检测到登录态失效且自动刷新失败，则常驻提示
                if (isSessionExpired) {
                    ElevatedCard(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.elevatedCardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "当前登录状态已失效",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                                Text(
                                    text = "自动刷新失败，请点击下方「重新登录」以恢复战绩查询",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                }

                // 个人头像与信息区域
                ElevatedCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.elevatedCardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        // 头像 (带向量图占位符与失败兜底)
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.size(80.dp)
                        ) {
                            if (avatarUrl.isNotEmpty()) {
                                AsyncImage(
                                    model = avatarUrl,
                                    contentDescription = displayName,
                                    contentScale = ContentScale.Crop,
                                    error = rememberVectorPainter(Icons.Rounded.AccountCircle),
                                    placeholder = rememberVectorPainter(Icons.Rounded.AccountCircle),
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(CircleShape)
                                )
                            } else {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.AccountCircle,
                                        contentDescription = null,
                                        modifier = Modifier.size(64.dp),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        Text(
                            text = displayName,
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )

                        Spacer(modifier = Modifier.height(16.dp))

                        // 操作按钮组：“重新登录” 和 “退出登录”
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center
                        ) {
                            FilledTonalButton(
                                onClick = {
                                    val intent = Intent(context, WebLoginActivity::class.java)
                                    context.startActivity(intent)
                                },
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(text = stringResource(R.string.btn_relogin))
                            }

                            Spacer(modifier = Modifier.width(12.dp))

                            OutlinedButton(
                                onClick = {
                                    SessionManager.clearSession(context)
                                    session = null
                                    accountData = null
                                },
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Logout,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(text = stringResource(R.string.btn_logout))
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // 平台与战绩整合父卡片区域
                ElevatedCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.elevatedCardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                    ) {
                        // 紧凑型平台分段选择器 (PC 使用电脑图标，PS / Xbox 使用手柄图标)
                        SingleChoiceSegmentedButtonRow(
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            val platforms = listOf(
                                "pc" to "PC",
                                "ps4" to "PlayStation",
                                "xboxone" to "Xbox"
                            )
                            platforms.forEachIndexed { index, (key, label) ->
                                SegmentedButton(
                                    selected = selectedPlatformTab == index,
                                    onClick = { selectedPlatformTab = index },
                                    shape = SegmentedButtonDefaults.itemShape(index = index, count = platforms.size),
                                    icon = {
                                        val iconVector = if (key == "pc") Icons.Rounded.Computer else Icons.Rounded.SportsEsports
                                        Icon(
                                            imageVector = iconVector,
                                            contentDescription = null,
                                            modifier = Modifier.size(SegmentedButtonDefaults.IconSize)
                                        )
                                    }
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        // 属于当前选定平台的游戏战绩卡片列表
                        if (isLoadingData && data == null) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(32.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator()
                            }
                        } else {
                            val currentPlatformKey = platformKeys[selectedPlatformTab]
                            val currentGames = data?.platformGames?.get(currentPlatformKey) ?: listOf(
                                GameStats("bf1", "战地1", isOwned = false),
                                GameStats("bf4", "战地4", isOwned = false),
                                GameStats("bfv", "战地5", isOwned = false)
                            )

                            currentGames.forEachIndexed { index, gameStats ->
                                GameOverviewCard(stats = gameStats)
                                if (index < currentGames.size - 1) {
                                    Spacer(modifier = Modifier.height(12.dp))
                                }
                            }
                        }
                    }
                }
            }
        }

        // 下拉刷新指示器 (全程参与手势交互与旋转跟随)
        PullToRefreshContainer(
            state = pullToRefreshState,
            modifier = Modifier.align(Alignment.TopCenter)
        )
    }
}

@Composable
fun GameOverviewCard(stats: GameStats) {
    val bgResId = when (stats.gameKey.lowercase()) {
        "bf1" -> R.drawable.bg_bf1
        "bf4" -> R.drawable.bg_bf4
        "bfv" -> R.drawable.bg_bfv
        else -> R.drawable.bg_bf1
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            // 背景壁纸 (居中裁切 ContentScale.Crop)
            Image(
                painter = painterResource(bgResId),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize()
            )

            // 黑色渐变遮罩 (保证图片可见的同时提供极佳的文字对比度)
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.60f),
                                Color.Black.copy(alpha = 0.85f)
                            )
                        )
                    )
            )

            // 卡片内容区域
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stats.gameTitle,
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = Color.White
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (stats.isOwned) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.9f)
                        } else {
                            Color.Black.copy(alpha = 0.5f)
                        }
                    ) {
                        Text(
                            text = if (stats.isOwned) "已拥有" else stringResource(R.string.status_not_owned),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (stats.isOwned) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                Color.White.copy(alpha = 0.75f)
                            },
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                if (stats.isOwned) {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 12.dp),
                        color = Color.White.copy(alpha = 0.35f)
                    )

                    Row(modifier = Modifier.fillMaxWidth()) {
                        StatItemDark(
                            label = stringResource(R.string.label_rank),
                            value = "${stats.rank} 级",
                            modifier = Modifier.weight(1f)
                        )
                        StatItemDark(
                            label = stringResource(R.string.label_play_time),
                            value = "${stats.timePlayedHours} 小时",
                            modifier = Modifier.weight(1f)
                        )
                        StatItemDark(
                            label = stringResource(R.string.label_kills),
                            value = stats.kills.toString(),
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(modifier = Modifier.fillMaxWidth()) {
                        StatItemDark(
                            label = stringResource(R.string.label_kd),
                            value = stats.kd,
                            modifier = Modifier.weight(1f)
                        )
                        StatItemDark(
                            label = stringResource(R.string.label_kpm),
                            value = stats.kpm,
                            modifier = Modifier.weight(1f)
                        )
                        StatItemDark(
                            label = stringResource(R.string.label_rounds),
                            value = stats.roundsPlayed.toString(),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun StatItemDark(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = Color.White.copy(alpha = 0.75f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
            color = Color.White
        )
    }
}
