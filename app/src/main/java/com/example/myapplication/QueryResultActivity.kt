package com.example.myapplication

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.MilitaryTech
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.myapplication.ui.theme.AppTheme
import org.json.JSONObject
import java.util.Locale

class QueryResultActivity : ComponentActivity() {

    companion object {
        const val EXTRA_PLAYER_NAME = "extra_player_name"
        const val EXTRA_GAME = "extra_game"
        const val EXTRA_PLATFORM = "extra_platform"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val playerName = intent.getStringExtra(EXTRA_PLAYER_NAME) ?: ""
        val game = intent.getStringExtra(EXTRA_GAME) ?: "bf1"
        val platform = intent.getStringExtra(EXTRA_PLATFORM) ?: "pc"

        setContent {
            AppTheme {
                QueryResultScreen(
                    playerName = playerName,
                    game = game,
                    platform = platform,
                    onBackClick = { finish() }
                )
            }
        }
    }
}

data class DetailItem(val label: String, val value: String)

data class WeaponDetailItem(
    val guid: String,
    val name: String,
    val kills: Int,
    val kpm: String,
    val accuracy: String,
    val headshots: Int,
    val headshotRate: String,
    val category: String,
    val imageUrl: String
)

data class VehicleDetailItem(
    val guid: String,
    val name: String,
    val kills: Int,
    val kpm: String,
    val destroyed: Int,
    val category: String,
    val imageUrl: String
)

data class ParsedFullStats(
    val rank: Int,
    val timePlayedHours: Int,
    val general16Stats: List<DetailItem>,
    val weapons: List<WeaponDetailItem>,
    val vehicles: List<VehicleDetailItem>
)

fun expandAssetUrl(url: String?): String {
    if (url.isNullOrEmpty() || url.trim() == "null") return ""
    var trimmed = url.trim()
    if (trimmed == "null") return ""
    if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
        return trimmed
    }
    if (trimmed.startsWith("[BB_PREFIX]")) {
        trimmed = trimmed.replace("[BB_PREFIX]", "https://eaassets-a.akamaihd.net/battlelog/battlebinary")
    }
    return trimmed
}

fun extractRank(rawRank: Any?): Int {
    if (rawRank == null) return 0
    if (rawRank is Number) return rawRank.toInt()
    if (rawRank is JSONObject) {
        val num = rawRank.optInt("number", 0)
        if (num > 0) return num
        val r = rawRank.optInt("rank", 0)
        if (r > 0) return r
    }
    if (rawRank is String) {
        return rawRank.toIntOrNull() ?: rawRank.toDoubleOrNull()?.toInt() ?: 0
    }
    return 0
}

fun parseGameDetails(rawDataJson: String, gameKey: String): ParsedFullStats {
    val root = try {
        JSONObject(rawDataJson)
    } catch (e: Exception) {
        JSONObject()
    }
    val stats = root.optJSONObject("stats") ?: root
    val basic = stats.optJSONObject("basicStats") ?: root.optJSONObject("basicStats")

    val kills = basic?.optInt("kills", 0) ?: stats.optInt("kills", 0)
    val deaths = basic?.optInt("deaths", 0) ?: stats.optInt("deaths", 0)
    val wins = basic?.optInt("wins", 0) ?: stats.optInt("wins", 0)
    val losses = basic?.optInt("losses", 0) ?: stats.optInt("losses", 0)
    val timePlayed = basic?.optInt("timePlayed", 0) ?: stats.optInt("timePlayed", 0)
    val totalMatches = wins + losses

    // Rank extraction with fallback for BF1/BF4
    var rank = extractRank(basic?.opt("rank"))
    if (rank == 0) rank = extractRank(stats.opt("rank"))
    if (rank == 0) rank = extractRank(root.optJSONObject("basicStats")?.opt("rank"))
    if (rank == 0) rank = extractRank(root.optJSONObject("basicStats")?.optJSONObject("basicStats")?.opt("rank"))

    val rawKdr = stats.optDouble("kdr", -1.0)
    val kdDouble = if (rawKdr >= 0) rawKdr else (if (deaths > 0) kills.toDouble() / deaths else kills.toDouble())
    val kd = String.format(Locale.US, "%.2f", kdDouble)

    val rawKpm = basic?.optDouble("kpm", -1.0)
        ?.takeIf { !it.isNaN() && it >= 0.0 }
        ?: stats.optDouble("kpm", -1.0).takeIf { !it.isNaN() && it >= 0.0 }
    val kpmDouble = rawKpm ?: (if (timePlayed > 0) kills.toDouble() / (timePlayed / 60.0) else 0.0)
    val kpm = String.format(Locale.US, "%.2f", kpmDouble)

    // Prefer official SPM from basicStats/stats, fallback to score/time calculation
    val rawSpm = basic?.optDouble("spm", -1.0)
        ?.takeIf { !it.isNaN() && it >= 0.0 }
        ?: stats.optDouble("spm", -1.0).takeIf { !it.isNaN() && it >= 0.0 }

    val spmDouble = if (rawSpm != null) {
        rawSpm
    } else {
        var totalScore = basic?.optDouble("score", 0.0) ?: 0.0
        if (totalScore <= 0.0) {
            totalScore = stats.optDouble("score", 0.0)
        }
        if (totalScore <= 0.0) {
            var sumKitsScore = 0L
            val kitsArr = stats.optJSONArray("kitStats") ?: root.optJSONArray("kitsGroups")
            if (kitsArr != null) {
                for (i in 0 until kitsArr.length()) {
                    val kObj = kitsArr.getJSONObject(i)
                    sumKitsScore += kObj.optLong("score", 0L)
                }
            }
            if (sumKitsScore > 0) totalScore = sumKitsScore.toDouble()
        }
        if (timePlayed > 0 && totalScore > 0) totalScore / (timePlayed / 60.0) else 0.0
    }
    val spm = String.format(Locale.US, "%.2f", spmDouble)

    // Weapons processing
    val weaponsList = mutableListOf<WeaponDetailItem>()
    val weaponsGroups = root.optJSONArray("weaponsGroups") ?: root.optJSONArray("weapons")
    if (weaponsGroups != null) {
        for (i in 0 until weaponsGroups.length()) {
            val group = weaponsGroups.getJSONObject(i)
            val groupName = group.optString("name", "未分类").replace("/", "_")
            val wArr = group.optJSONArray("weapons")
            if (wArr != null) {
                for (j in 0 until wArr.length()) {
                    val w = wArr.getJSONObject(j)
                    val values = w.optJSONObject("stats")?.optJSONObject("values") ?: w
                    val wKills = values.optInt("kills", 0)
                    val wSeconds = values.optInt("seconds", 0)
                    val wHeadshots = values.optInt("headshots", 0)
                    val wAccDouble = values.optDouble("accuracy", 0.0)
                    val wKpm = if (wSeconds > 0) String.format(Locale.US, "%.2f", wKills.toDouble() / (wSeconds / 60.0)) else "0.00"
                    val wHsRate = if (wKills > 0) String.format(Locale.US, "%.2f%%", (wHeadshots.toDouble() / wKills) * 100) else "0.00%"
                    val wAcc = String.format(Locale.US, "%.2f%%", wAccDouble * (if (wAccDouble <= 1.0) 100.0 else 1.0))
                    val imgUrl = expandAssetUrl(w.optString("imageUrl", ""))

                    if (wKills > 0) {
                        weaponsList.add(
                            WeaponDetailItem(
                                guid = w.optString("guid", ""),
                                name = w.optString("name", "未知武器").replace("/", "_"),
                                kills = wKills,
                                kpm = wKpm,
                                accuracy = wAcc,
                                headshots = wHeadshots,
                                headshotRate = wHsRate,
                                category = groupName,
                                imageUrl = imgUrl
                            )
                        )
                    }
                }
            }
        }
        weaponsList.sortByDescending { it.kills }
    }

    // Vehicles processing & Infantry KD/KPM calculation
    val vehiclesList = mutableListOf<VehicleDetailItem>()
    var totalVehicleKills = 0
    var totalVehicleSeconds = 0
    val vehiclesGroups = root.optJSONArray("vehiclesGroups") ?: root.optJSONArray("vehicles")
    if (vehiclesGroups != null) {
        for (i in 0 until vehiclesGroups.length()) {
            val group = vehiclesGroups.getJSONObject(i)
            val groupName = group.optString("name", "未分类").replace("/", "_")
            val vArr = group.optJSONArray("vehicles")
            if (vArr != null) {
                for (j in 0 until vArr.length()) {
                    val v = vArr.getJSONObject(j)
                    val values = v.optJSONObject("stats")?.optJSONObject("values") ?: v
                    val vKills = values.optInt("kills", 0)
                    val vSeconds = values.optInt("seconds", 0)
                    val vDestroyed = values.optInt("destroyed", values.optInt("vehicle destroy", 0))
                    totalVehicleKills += vKills
                    totalVehicleSeconds += vSeconds
                    val vKpm = if (vSeconds > 0) String.format(Locale.US, "%.2f", vKills.toDouble() / (vSeconds / 60.0)) else "0.00"
                    val imgUrl = expandAssetUrl(v.optString("imageUrl", ""))

                    if (vKills > 0) {
                        vehiclesList.add(
                            VehicleDetailItem(
                                guid = v.optString("guid", ""),
                                name = v.optString("name", "未知载具").replace("/", "_"),
                                kills = vKills,
                                kpm = vKpm,
                                destroyed = vDestroyed,
                                category = groupName,
                                imageUrl = imgUrl
                            )
                        )
                    }
                }
            }
        }
        vehiclesList.sortByDescending { it.kills }
    }

    // Infantry KD and KPM
    val infantryKills = (kills - totalVehicleKills).coerceAtLeast(0)
    val infantrySeconds = (timePlayed - totalVehicleSeconds).coerceAtLeast(0)
    val infantryKd = if (deaths > 0) String.format(Locale.US, "%.2f", infantryKills.toDouble() / deaths) else infantryKills.toString()
    val infantryKpm = if (infantrySeconds > 0) String.format(Locale.US, "%.2f", infantryKills.toDouble() / (infantrySeconds / 60.0)) else "0.00"

    val headshots = stats.optInt("headShots", stats.optInt("headshots", 0))
    val hsPercent = if (kills > 0) String.format(Locale.US, "%.2f%%", (headshots.toDouble() / kills) * 100) else "0.00%"

    val accRatio = stats.optDouble("accuracyRatio", stats.optDouble("accuracy", 0.0))
    val accPercent = String.format(Locale.US, "%.2f%%", accRatio * (if (accRatio <= 1.0) 100.0 else 1.0))

    val winPercent = if (totalMatches > 0) String.format(Locale.US, "%.2f%%", (wins.toDouble() / totalMatches) * 100) else "0.00%"
    val longestHs = String.format(Locale.US, "%.2fm", stats.optDouble("longestHeadShot", 0.0))

    val roundsPlayed = stats.optInt("roundsPlayed", totalMatches)
    val repairs = stats.optInt("repairs", 0)
    val highestStreak = stats.optInt("highestKillStreak", 0)
    val revives = stats.optInt("revives", 0)
    val heals = stats.optInt("heals", 0)

    // 16项精确总战绩数据
    val general16Stats = listOf(
        DetailItem("击杀", kills.toString()),
        DetailItem("KD", kd),
        DetailItem("KPM", kpm),
        DetailItem("SPM", spm),
        DetailItem("步战KD", infantryKd),
        DetailItem("步战KPM", infantryKpm),
        DetailItem("爆头击杀", headshots.toString()),
        DetailItem("爆头率", hsPercent),
        DetailItem("精准率", accPercent),
        DetailItem("胜率", winPercent),
        DetailItem("游戏局数", roundsPlayed.toString()),
        DetailItem("维修数", repairs.toString()),
        DetailItem("最远爆头", longestHs),
        DetailItem("最高连杀", highestStreak.toString()),
        DetailItem("复活数", revives.toString()),
        DetailItem("总治疗量", heals.toString())
    )

    return ParsedFullStats(
        rank = rank,
        timePlayedHours = timePlayed / 3600,
        general16Stats = general16Stats,
        weapons = weaponsList,
        vehicles = vehiclesList
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun QueryResultScreen(
    playerName: String,
    game: String,
    platform: String,
    onBackClick: () -> Unit
) {
    val context = LocalContext.current
    var queryState by remember { mutableStateOf<QueryResult?>(null) }
    var isLoading by remember { mutableStateOf(true) }

    LaunchedEffect(playerName, game, platform) {
        isLoading = true
        queryState = BfApiClient.queryPlayer(context, game, platform, playerName)
        isLoading = false
    }

    val displayGameTitle = when (game.lowercase()) {
        "bf1" -> "战地1"
        "bf4" -> "战地4"
        "bfv" -> "战地5"
        else -> game.uppercase()
    }

    var isGeneralExpanded by remember { mutableStateOf(true) }
    var isWeaponsExpanded by remember { mutableStateOf(true) }
    var isVehiclesExpanded by remember { mutableStateOf(true) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(playerName.ifEmpty { stringResource(R.string.title_query_result) }) },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                )
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (isLoading) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "正在查询 EA 服务器战绩数据...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                when (val result = queryState) {
                    is QueryResult.Success -> {
                        val parsed = parseGameDetails(result.rawDataJson, game)

                        // 采用 LazyColumn + stickyHeader 吸顶吸顶逻辑
                        LazyColumn(
                            modifier = Modifier.fillMaxSize()
                        ) {
                            // 1. 顶部 Hero 玩家面板
                            item {
                                FullWidthPlayerHeroHeader(
                                    displayName = result.playerName,
                                    personaId = result.personaId,
                                    avatarUrl = result.avatarUrl,
                                    emblemUrl = result.emblemUrl,
                                    gameTitle = displayGameTitle,
                                    platform = platform,
                                    rank = parsed.rank,
                                    timePlayedHours = parsed.timePlayedHours
                                )
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                            }

                            // 2. 📊 综合战绩概览 (Sticky Header)
                            stickyHeader {
                                FullWidthStickySectionHeader(
                                    title = "综合战绩概览",
                                    icon = Icons.Rounded.BarChart,
                                    isExpanded = isGeneralExpanded,
                                    onToggleExpand = { isGeneralExpanded = !isGeneralExpanded }
                                )
                            }
                            if (isGeneralExpanded) {
                                item {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(MaterialTheme.colorScheme.surface)
                                            .padding(vertical = 12.dp)
                                    ) {
                                        FullWidth16StatsGrid(stats16 = parsed.general16Stats)
                                    }
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                }
                            }

                            // 3. 🔫 热门武器排行 (Sticky Header + Lazy Items)
                            if (parsed.weapons.isNotEmpty()) {
                                stickyHeader {
                                    FullWidthStickySectionHeader(
                                        title = "武器数据排行 (${parsed.weapons.size})",
                                        icon = Icons.Rounded.MilitaryTech,
                                        isExpanded = isWeaponsExpanded,
                                        onToggleExpand = { isWeaponsExpanded = !isWeaponsExpanded }
                                    )
                                }
                                if (isWeaponsExpanded) {
                                    itemsIndexed(
                                        items = parsed.weapons,
                                        key = { idx, w -> "w_${w.guid}_${w.name}_$idx" }
                                    ) { index, w ->
                                        FullWidthWeaponRow(w = w)
                                        if (index < parsed.weapons.size - 1) {
                                            HorizontalDivider(
                                                modifier = Modifier.padding(horizontal = 20.dp),
                                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                                            )
                                        }
                                    }
                                    item {
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                    }
                                }
                            }

                            // 4. 🚜 载具数据排行 (Sticky Header + Lazy Items)
                            if (parsed.vehicles.isNotEmpty()) {
                                stickyHeader {
                                    FullWidthStickySectionHeader(
                                        title = "载具数据排行 (${parsed.vehicles.size})",
                                        icon = Icons.Rounded.DirectionsCar,
                                        isExpanded = isVehiclesExpanded,
                                        onToggleExpand = { isVehiclesExpanded = !isVehiclesExpanded }
                                    )
                                }
                                if (isVehiclesExpanded) {
                                    itemsIndexed(
                                        items = parsed.vehicles,
                                        key = { idx, v -> "v_${v.guid}_${v.name}_$idx" }
                                    ) { index, v ->
                                        FullWidthVehicleRow(v = v)
                                        if (index < parsed.vehicles.size - 1) {
                                            HorizontalDivider(
                                                modifier = Modifier.padding(horizontal = 20.dp),
                                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                                            )
                                        }
                                    }
                                    item {
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                    }
                                }
                            }
                        }
                    }

                    is QueryResult.Error -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            ElevatedCard(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.elevatedCardColors(
                                    containerColor = MaterialTheme.colorScheme.errorContainer
                                )
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(20.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    if (result.isAuthExpired) {
                                        Icon(
                                            imageVector = Icons.Rounded.Warning,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onErrorContainer,
                                            modifier = Modifier.size(36.dp)
                                        )
                                        Spacer(modifier = Modifier.height(8.dp))
                                    }
                                    Text(
                                        text = if (result.isAuthExpired) "登录状态已过期" else stringResource(R.string.status_query_failed),
                                        style = MaterialTheme.typography.headlineMedium,
                                        color = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                    HorizontalDivider(
                                        modifier = Modifier.padding(vertical = 12.dp),
                                        color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.3f)
                                    )
                                    Text(
                                        text = result.errorMessage,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                    if (result.isAuthExpired) {
                                        Spacer(modifier = Modifier.height(16.dp))
                                        Button(
                                            onClick = {
                                                context.startActivity(Intent(context, WebLoginActivity::class.java))
                                            },
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = MaterialTheme.colorScheme.error,
                                                contentColor = MaterialTheme.colorScheme.onError
                                            ),
                                            shape = RoundedCornerShape(10.dp)
                                        ) {
                                            Text("立即重新登录")
                                        }
                                    }
                                }
                            }
                        }
                    }

                    null -> {}
                }
            }
        }
    }
}

@Composable
fun FullWidthPlayerHeroHeader(
    displayName: String,
    personaId: Long,
    avatarUrl: String,
    emblemUrl: String,
    gameTitle: String,
    platform: String,
    rank: Int,
    timePlayedHours: Int
) {
    val englishGameTitle = when (gameTitle.lowercase().trim()) {
        "bf1", "战地1" -> "BATTLEFIELD 1"
        "bf4", "战地4" -> "BATTLEFIELD 4"
        "bfv", "战地5" -> "BATTLEFIELD V"
        else -> gameTitle.uppercase()
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 左侧：矩形大头像 (72.dp, RoundedCornerShape 12.dp)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.size(72.dp)
                ) {
                    if (avatarUrl.isNotEmpty()) {
                        AsyncImage(
                            model = avatarUrl,
                            contentDescription = displayName,
                            contentScale = ContentScale.Crop,
                            error = rememberVectorPainter(Icons.Rounded.AccountCircle),
                            placeholder = rememberVectorPainter(Icons.Rounded.AccountCircle),
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.AccountCircle,
                                contentDescription = null,
                                modifier = Modifier.size(56.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(12.dp))

                // 中间：玩家昵称、PID、游戏版本与平台
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "PID: $personaId",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(6.dp))

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = englishGameTitle,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                            ) {
                                val iconVector = if (platform.lowercase() == "pc") Icons.Rounded.Computer else Icons.Rounded.SportsEsports
                                Icon(
                                    imageVector = iconVector,
                                    contentDescription = null,
                                    modifier = Modifier.size(12.dp),
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = platform.uppercase(),
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.width(12.dp))

                // 右侧：与头像相同大小的矩形图章 (72.dp)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.size(72.dp)
                ) {
                    if (emblemUrl.isNotEmpty()) {
                        AsyncImage(
                            model = emblemUrl,
                            contentDescription = "Emblem",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(4.dp)
                        )
                    } else {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Shield,
                                contentDescription = null,
                                modifier = Modifier.size(36.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // 头部仅保留等级和游玩时长
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceAround
            ) {
                FullWidthHeroStat(label = "等级", value = "$rank 级", modifier = Modifier.weight(1f))
                FullWidthHeroStat(label = "游玩时长", value = "$timePlayedHours 小时", modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
fun FullWidthHeroStat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
fun FullWidthStickySectionHeader(
    title: String,
    icon: ImageVector,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit
) {
    val arrowRotation by animateFloatAsState(
        targetValue = if (isExpanded) 180f else 0f,
        label = "arrowRotation"
    )

    Surface(
        onClick = onToggleExpand,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 3.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            Icon(
                imageVector = Icons.Rounded.ExpandMore,
                contentDescription = if (isExpanded) "收起" else "展开",
                modifier = Modifier.rotate(arrowRotation),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun FullWidth16StatsGrid(stats16: List<DetailItem>) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 4 列一组排布 16 项总战绩数据
        for (i in stats16.indices step 4) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
            ) {
                for (j in 0 until 4) {
                    if (i + j < stats16.size) {
                        val item = stats16[i + j]
                        FullWidthGridTile(
                            label = item.label,
                            value = item.value,
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
fun FullWidthGridTile(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
fun FullWidthWeaponRow(w: WeaponDetailItem) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 左侧武器图片 (深色暗板底 #16202E，凸显白色矢量 PNG 图片；Coil 自动磁盘/内存缓存)
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = Color(0xFF16202E),
                modifier = Modifier.size(width = 80.dp, height = 48.dp)
            ) {
                if (w.imageUrl.isNotEmpty()) {
                    AsyncImage(
                        model = w.imageUrl,
                        contentDescription = w.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.padding(4.dp)
                    )
                } else {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.MilitaryTech,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.7f),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            // 中间武器名称与属性
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = w.name,
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "KPM: ${w.kpm} | 爆头率: ${w.headshotRate} | 命中率: ${w.accuracy}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            // 右侧击杀数高亮
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "${w.kills}",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "击杀",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun FullWidthVehicleRow(v: VehicleDetailItem) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 左侧载具图片 (深色暗板底 #16202E，凸显白色矢量 PNG 图片；Coil 自动磁盘/内存缓存)
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = Color(0xFF16202E),
                modifier = Modifier.size(width = 80.dp, height = 48.dp)
            ) {
                if (v.imageUrl.isNotEmpty()) {
                    AsyncImage(
                        model = v.imageUrl,
                        contentDescription = v.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.padding(4.dp)
                    )
                } else {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.DirectionsCar,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.7f),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            // 中间载具名称与属性
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = v.name,
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "类别: ${v.category} | KPM: ${v.kpm} | 摧毁: ${v.destroyed}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            // 右侧击杀数高亮
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "${v.kills}",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.secondary
                )
                Text(
                    text = "击杀",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
