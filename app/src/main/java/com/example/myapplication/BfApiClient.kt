package com.example.myapplication

import android.content.Context
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

sealed class QueryResult {
    data class Success(
        val playerName: String,
        val personaId: Long,
        val nucleusId: Long?,
        val avatarUrl: String,
        val emblemUrl: String,
        val game: String,
        val platform: String,
        val summaryText: String,
        val rawDataJson: String
    ) : QueryResult()

    data class Error(
        val errorMessage: String,
        val isAuthExpired: Boolean = false
    ) : QueryResult()
}

data class UserProfile(
    val displayName: String,
    val personaId: Long,
    val nucleusId: Long?,
    val avatarUrl: String
)

data class GameStats(
    val gameKey: String,
    val gameTitle: String,
    val isOwned: Boolean,
    val rank: Int = 0,
    val timePlayedHours: Int = 0,
    val kills: Int = 0,
    val kd: String = "0.00",
    val kpm: String = "0.00",
    val roundsPlayed: Int = 0
)

data class UserAccountData(
    val profile: UserProfile,
    val platformGames: Map<String, List<GameStats>>
)

object BfApiClient {

    private const val TAG = "BfApiClient"

    private const val EA_AUTH_URL = "https://accounts.ea.com/connect/auth"
    private const val EA_TOKEN_URL = "https://accounts.ea.com/connect/token"
    private const val EADP_SEARCH_URL =
        "https://gateway.grpc.ea.com/eadp.playersearch.grpc.search.v1.service.PlayerSearch/SearchPlayers"
    private const val JUNO_GRAPHQL_URL = "https://service-aggregation-layer.juno.ea.com/graphql"
    private const val JUNO_CLIENT_ID = "JUNO_PC_CLIENT"
    private const val JUNO_CLIENT_SECRET =
        "4mRLtYMb6vq9qglomWEaT4ChxsXWcyqbQpuBNfMPOYOiDmYYQmjuaBsF2Zp0RyVeWkfqhE9TuGgAw7te"
    private const val JUNO_REDIRECT_URI = "qrc:///html/login_successful.html"
    private const val PC_SIGN_KEY = "ISa3dpGOc8wW7Adn4auACSQmaccrOyR2"
    private const val GLACIER_CLIENT_ID = "GLACIER_PC_CLIENT"
    private const val GLACIER_CLIENT_SECRET =
        "wWi6TBw3hzdoV2v5cs5U9vcW6cWIiunW0AbdUGwMLzp7zmfJeXiGfe2vZMXitLbGq_20250821150105"
    private const val GLACIER_REDIRECT_URI = "http://127.0.0.1/success"

    private const val CHROME_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/118.0.0.0 Safari/537.36"
    private const val EAAPP_UA = "EAApp/13.0 (Windows)"
    private const val ORIGIN_DM_UA = "Mozilla/5.0 EA Download Manager Origin/10.6.0.00000"

    private val GAME_SPECS = mapOf(
        "bf1" to Triple("sparta-gw-bf1.battlelog.com", "tunguska", "zh-tw"),
        "bf4" to Triple("sparta-gw-bf4.battlelog.com", "bf4", "zh-tw"),
        "bfv" to Triple("sparta-gw-bfv.battlelog.com", "casablanca", "zh-cn")
    )

    private val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    private data class AuthCodeOutcome(
        val code: String?,
        val isAuthError: Boolean = false,
        val errorMessage: String? = null
    )

    private data class GatewayLoginOutcome(
        val sessionId: String?,
        val loginPlatform: String = "pc",
        val isAuthExpired: Boolean = false,
        val errorMessage: String? = null
    )

    private data class GrpcOutcome(
        val httpStatus: Int,
        val grpcStatus: String?,
        val body: ByteArray
    )

    private fun expandAssetUrl(url: String?): String {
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

    private fun buildCookieHeader(session: UserSession): String {
        val parts = mutableListOf<String>()
        if (session.remid.isNotEmpty()) parts.add("remid=${session.remid}")
        if (session.sid.isNotEmpty()) parts.add("sid=${session.sid}")
        return parts.joinToString("; ")
    }

    private fun syncSetCookies(context: Context, resp: HttpResponse) {
        val setCookies = resp.getHeaders("Set-Cookie")
        if (setCookies.isEmpty()) return
        var newRemid: String? = null
        var newSid: String? = null
        for (header in setCookies) {
            val firstPart = header.substringBefore(";").trim()
            val kv = firstPart.split("=", limit = 2)
            if (kv.size != 2) continue
            val name = kv[0].trim()
            val value = kv[1].trim()
            if (value.isEmpty() || value.equals("deleted", ignoreCase = true)) continue
            if (name.equals("remid", ignoreCase = true)) {
                newRemid = value
            } else if (name.equals("sid", ignoreCase = true)) {
                newSid = value
            }
        }
        if (newRemid != null || newSid != null) {
            SessionManager.updateCookies(context, newRemid, newSid)
        }
    }

    /**
     * 启动时验证当前 remid/sid 有效性：
     * 1. 随机抽取当前账号已拥有的一个游戏版本，用当前 remid/sid 执行最简单的 Companion.isLoggedIn 查询；
     * 2. 若 Cookie 失效，则采用与 NoneBot 插件一致的 OAuth (JUNO / GLACIER refresh_token) 方式自动刷新；
     * 3. 若刷新仍失败，标记登录状态为已失效（在【我的】页面常驻提示）。
     */
    suspend fun validateAndRefreshSessionOnStartup(context: Context): Boolean = withContext(Dispatchers.IO) {
        val session = SessionManager.getSession(context) ?: return@withContext false

        // 从已缓存的账号游戏列表中随机挑选一个已拥有的 (platform, gameKey)
        val cachedData = SessionManager.getCachedAccountData(context)
        val ownedCandidates = mutableListOf<Pair<String, String>>()
        cachedData?.platformGames?.forEach { (platKey, games) ->
            games.filter { it.isOwned && GAME_SPECS.containsKey(it.gameKey.lowercase()) }
                .forEach { ownedCandidates.add(platKey.lowercase() to it.gameKey.lowercase()) }
        }
        val (targetPlat, targetGame) = if (ownedCandidates.isNotEmpty()) {
            ownedCandidates.random()
        } else {
            "pc" to "bf1"
        }
        val (host, gameCode, locale) = GAME_SPECS[targetGame] ?: GAME_SPECS["bf1"]!!
        val primaryChannel = if (targetPlat == "ps4") "ps" else "pc"
        val secondaryChannel = if (primaryChannel == "ps") "pc" else "ps"

        Log.d(TAG, "Startup session check using random owned game=$targetGame, platform=$targetPlat")

        try {
            // 第一步：先仅用当前 remid/sid 尝试登录并执行最简单的 Companion.isLoggedIn
            var cookieLogin = loginGatewayChannel(
                context = context,
                host = host,
                locale = locale,
                authChannel = primaryChannel,
                allowOAuthFallback = false
            )
            if (cookieLogin.sessionId == null && !cookieLogin.isAuthExpired) {
                // 若首选通道失败但不是明确的 401（例如账号只在另一平台有角色），尝试备用通道
                cookieLogin = loginGatewayChannel(
                    context = context,
                    host = host,
                    locale = locale,
                    authChannel = secondaryChannel,
                    allowOAuthFallback = false
                )
            }

            if (cookieLogin.sessionId != null) {
                val rpcPlatform = if (targetPlat == "ps4" || targetPlat == "xboxone") targetPlat else "pc"
                val loggedIn = checkCompanionIsLoggedIn(host, rpcPlatform, gameCode, cookieLogin.sessionId)
                if (loggedIn) {
                    Log.d(TAG, "Startup cookie validation succeeded ($targetGame/$targetPlat)")
                    SessionManager.setSessionExpired(context, false)
                    // 顺便确保 junoRefreshToken 已持久化，以便日后 Cookie 过期时可自动续期
                    if (session.junoRefreshToken.isNullOrEmpty()) {
                        ensureJunoToken(context, force = false)
                    }
                    return@withContext true
                }
            }

            // 第二步：当前 remid/sid 无效 -> 走 NoneBot 插件一致的 OAuth (JUNO / GLACIER) 刷新链路
            Log.w(TAG, "Startup cookie invalid (${cookieLogin.errorMessage}), attempting OAuth refresh...")
            var refreshLogin = loginGatewayChannelViaOAuthOnly(
                context = context,
                host = host,
                locale = locale,
                authChannel = primaryChannel
            )
            if (refreshLogin.sessionId == null) {
                refreshLogin = loginGatewayChannelViaOAuthOnly(
                    context = context,
                    host = host,
                    locale = locale,
                    authChannel = secondaryChannel
                )
            }

            if (refreshLogin.sessionId != null) {
                val rpcPlatform = if (targetPlat == "ps4" || targetPlat == "xboxone") targetPlat else "pc"
                val loggedIn = checkCompanionIsLoggedIn(host, rpcPlatform, gameCode, refreshLogin.sessionId)
                if (loggedIn) {
                    Log.i(TAG, "Startup OAuth refresh succeeded ($targetGame/$targetPlat)")
                    SessionManager.setSessionExpired(context, false)
                    return@withContext true
                }
            }

            // 刷新失败：标记登录状态已失效
            Log.w(TAG, "Startup OAuth refresh failed, marking session as expired")
            SessionManager.setSessionExpired(context, true)
            false
        } catch (e: IOException) {
            // 纯网络异常（无网/超时）不误判为登录失效
            Log.w(TAG, "Startup session validation skipped due to network error: ${e.message}")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Startup session validation unexpected error", e)
            true
        }
    }

    private fun checkCompanionIsLoggedIn(
        host: String,
        rpcPlatform: String,
        gameCode: String,
        gatewaySessionId: String
    ): Boolean {
        val url = "https://$host/jsonrpc/$rpcPlatform/api"
        val payload = JSONObject().apply {
            put("jsonrpc", "2.0")
            put("method", "Companion.isLoggedIn")
            put("params", JSONObject().apply {
                put("game", gameCode)
            })
            put("id", "check_1")
        }
        val respText = httpPostJson(
            url,
            payload.toString(),
            headers = mapOf("X-Gatewaysession" to gatewaySessionId)
        )
        val json = JSONObject(respText)
        if (json.has("error")) return false
        return json.optJSONObject("result")?.optBoolean("isLoggedIn", false) == true
    }

    suspend fun fetchUserAccountData(context: Context): UserAccountData? = withContext(Dispatchers.IO) {
        val session = SessionManager.getSession(context) ?: return@withContext null
        try {
            val host = "sparta-gw-bf1.battlelog.com"
            var login = loginGatewayChannel(context, host, "zh-tw", "pc", allowOAuthFallback = true)
            if (login.sessionId == null) {
                login = loginGatewayChannel(context, host, "zh-tw", "ps", allowOAuthFallback = true)
            }
            val gatewaySessionId = login.sessionId
            if (gatewaySessionId.isNullOrEmpty()) {
                if (login.isAuthExpired) {
                    SessionManager.setSessionExpired(context, true)
                }
                return@withContext null
            }

            SessionManager.setSessionExpired(context, false)
            val rpcUrl = "https://$host/jsonrpc/${login.loginPlatform}/api"

            // Call Companion.initApp
            val initAppPayload = JSONObject().apply {
                put("jsonrpc", "2.0")
                put("method", "Companion.initApp")
                put("params", JSONObject())
                put("id", "2")
            }
            val initAppRespText = httpPostJson(
                rpcUrl,
                initAppPayload.toString(),
                headers = mapOf("X-Gatewaysession" to gatewaySessionId)
            )
            val initAppResult = JSONObject(initAppRespText).optJSONObject("result") ?: return@withContext null

            val personas = initAppResult.optJSONArray("personas")
            if (personas == null || personas.length() == 0) return@withContext null
            val primaryPersona = personas.getJSONObject(0)

            val personaId = primaryPersona.optLong("personaId")
            val displayName = primaryPersona.optString("displayName")

            // Extract nucleusId from root or persona object
            val rootNucleusStr = initAppResult.optString("nucleusId", "")
            val nucleusId = if (rootNucleusStr.isNotEmpty() && rootNucleusStr != "null") {
                rootNucleusStr.toLongOrNull()
            } else {
                primaryPersona.optString("nucleusId", "").toLongOrNull()
                    ?: primaryPersona.optLong("nucleusId", 0L).let { if (it > 0) it else null }
            }

            // 登录成功后主动获取并缓存 JUNO token（含 refresh_token），用于后续自动续期
            val junoToken = ensureJunoToken(context, force = false)

            var avatarUrl = expandAssetUrl(primaryPersona.optString("avatar", ""))

            if (avatarUrl.isEmpty() || avatarUrl == "null") {
                if (nucleusId != null && nucleusId > 0) {
                    if (junoToken != null) {
                        val junoAvatar = fetchAvatarViaJuno(nucleusId, junoToken)
                        if (junoAvatar.isNotEmpty() && junoAvatar != "null") {
                            avatarUrl = expandAssetUrl(junoAvatar)
                        }
                    }
                    if (avatarUrl.isEmpty() || avatarUrl == "null") {
                        avatarUrl = "https://eaassets-a.akamaihd.net/avatar/user/$nucleusId/avatar.png"
                    }
                } else if (personaId > 0) {
                    avatarUrl = "https://eaassets-a.akamaihd.net/avatar/user/$personaId/avatar.png"
                }
            }

            Log.d(TAG, "Final user avatarUrl: '$avatarUrl', nucleusId=$nucleusId, personaId=$personaId")

            val profile = UserProfile(displayName, personaId, nucleusId, avatarUrl)

            // Fetch stats for all 3 platforms (pc, ps4, xboxone)
            val platformGames = mutableMapOf<String, List<GameStats>>()
            val targetPlatforms = listOf("pc", "ps4", "xboxone")
            val primaryPlat = primaryPersona.optString("platform", "")

            for (platKey in targetPlatforms) {
                var targetPersonaId: Long? = null
                for (i in 0 until personas.length()) {
                    val p = personas.getJSONObject(i)
                    val pPlat = p.optString("platform", "")
                    if (pPlat.equals(platKey, ignoreCase = true)) {
                        targetPersonaId = p.optLong("personaId")
                        break
                    }
                }
                if (targetPersonaId == null && platKey == "pc" && (primaryPlat.isEmpty() || primaryPlat.equals("pc", ignoreCase = true))) {
                    targetPersonaId = personaId
                }

                val gamesList = mutableListOf<GameStats>()
                val gameConfigs = listOf(
                    Triple("bf1", "战地1", "tunguska"),
                    Triple("bf4", "战地4", "bf4"),
                    Triple("bfv", "战地5", "casablanca")
                )

                if (targetPersonaId != null) {
                    val rpcPlatform = if (platKey == "ps4") "ps4" else (if (platKey == "xboxone") "xboxone" else "pc")
                    for ((gameKey, title, code) in gameConfigs) {
                        val gameHost = GAME_SPECS[gameKey]?.first ?: continue
                        val gameRpcUrl = "https://$gameHost/jsonrpc/$rpcPlatform/api"
                        val statsPayload = JSONObject().apply {
                            put("jsonrpc", "2.0")
                            put("method", "Stats.detailedStatsByPersonaId")
                            put("params", JSONObject().apply {
                                put("game", code)
                                put("personaId", targetPersonaId)
                            })
                            put("id", "10")
                        }

                        try {
                            val statsText = httpPostJson(gameRpcUrl, statsPayload.toString(), headers = mapOf("X-Gatewaysession" to gatewaySessionId))
                            val statsJson = JSONObject(statsText)

                            if (statsJson.has("error") || !statsJson.has("result")) {
                                gamesList.add(GameStats(gameKey = gameKey, gameTitle = title, isOwned = false))
                                continue
                            }

                            val resObj = statsJson.optJSONObject("result")
                            val basic = resObj?.optJSONObject("basicStats")

                            val kills = basic?.optInt("kills", 0) ?: 0
                            val deaths = basic?.optInt("deaths", 0) ?: 0
                            val wins = basic?.optInt("wins", 0) ?: 0
                            val losses = basic?.optInt("losses", 0) ?: 0
                            val timePlayed = basic?.optInt("timePlayed", 0) ?: 0
                            val roundsPlayed = wins + losses

                            var rank = extractRank(basic?.opt("rank"))
                            if (rank == 0 && (gameKey == "bf1" || gameKey == "bf4")) {
                                val basicPayload = JSONObject().apply {
                                    put("jsonrpc", "2.0")
                                    put("method", "Stats.basicStatsByPersonaId")
                                    put("params", JSONObject().apply {
                                        put("game", code)
                                        put("personaId", targetPersonaId)
                                    })
                                    put("id", "11")
                                }
                                val bText = httpPostJson(gameRpcUrl, basicPayload.toString(), headers = mapOf("X-Gatewaysession" to gatewaySessionId))
                                val bRes = JSONObject(bText).optJSONObject("result")
                                rank = extractRank(bRes?.opt("rank"))
                                    .takeIf { it > 0 }
                                    ?: extractRank(bRes?.optJSONObject("basicStats")?.opt("rank"))
                            }

                            val isOwned = (timePlayed > 0 || kills > 0 || rank > 0)
                            val kd = if (deaths > 0) String.format(Locale.US, "%.2f", kills.toDouble() / deaths) else kills.toString()
                            val kpmDouble = basic?.optDouble("kpm", 0.0) ?: (if (timePlayed > 0) kills.toDouble() / (timePlayed / 60.0) else 0.0)
                            val kpm = String.format(Locale.US, "%.2f", kpmDouble)

                            gamesList.add(
                                GameStats(
                                    gameKey = gameKey,
                                    gameTitle = title,
                                    isOwned = isOwned,
                                    rank = rank,
                                    timePlayedHours = timePlayed / 3600,
                                    kills = kills,
                                    kd = kd,
                                    kpm = kpm,
                                    roundsPlayed = roundsPlayed
                                )
                            )
                        } catch (e: Exception) {
                            gamesList.add(GameStats(gameKey = gameKey, gameTitle = title, isOwned = false))
                        }
                    }
                } else {
                    for ((gameKey, title, _) in gameConfigs) {
                        gamesList.add(GameStats(gameKey = gameKey, gameTitle = title, isOwned = false))
                    }
                }

                platformGames[platKey] = gamesList
            }

            UserAccountData(profile, platformGames)
        } catch (e: Exception) {
            Log.e(TAG, "fetchUserAccountData exception", e)
            null
        }
    }

    private fun extractRank(rawRank: Any?): Int {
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

    private fun ensureJunoToken(context: Context, force: Boolean = false): String? {
        val session = SessionManager.getSession(context) ?: return null
        val now = System.currentTimeMillis()

        if (!force && !session.junoAccessToken.isNullOrEmpty() && now < session.junoExpiresAt - 120_000L) {
            return session.junoAccessToken
        }

        // 1. 优先尝试 refresh_token 刷新（与 NoneBot 插件一致）
        if (!force && !session.junoRefreshToken.isNullOrEmpty()) {
            val refreshed = refreshJunoToken(context, session.junoRefreshToken)
            if (refreshed != null) return refreshed
        }

        // 2. 走完整 JUNO 登录链路：remid/sid -> ORIGIN_JS_SDK -> JUNO code (pc_sign + PKCE) -> JUNO token
        return try {
            val latestSession = SessionManager.getSession(context) ?: return null
            val cookieHeader = buildCookieHeader(latestSession)
            if (cookieHeader.isEmpty()) return null

            val originUrl =
                "$EA_AUTH_URL?client_id=ORIGIN_JS_SDK&response_type=token&redirect_uri=nucleus:rest&prompt=none&release_type=prod"
            val originResp = httpGet(
                originUrl,
                headers = mapOf("Cookie" to cookieHeader, "User-Agent" to CHROME_UA, "Accept" to "application/json"),
                followRedirects = false
            )
            syncSetCookies(context, originResp)

            var originToken = originResp.getHeader("Location")?.let { parseQueryParam(it, "access_token") } ?: ""
            if (originToken.isEmpty() && originResp.bodyText.isNotEmpty()) {
                originToken = try {
                    JSONObject(originResp.bodyText).optString("access_token", "")
                } catch (e: Exception) {
                    ""
                }
            }
            if (originToken.isEmpty()) return null

            val (verifier, challenge) = buildPkce()
            val pcSign = buildPcSign()
            val junoCodeUrl =
                "$EA_AUTH_URL?client_id=$JUNO_CLIENT_ID&sbiod_enabled=false&response_type=code&locale=en_US&pc_sign=$pcSign&nonce=${SecureRandom().nextInt(1000000000)}&code_challenge_method=S256&code_challenge=$challenge&prompt=none&access_token=${URLEncoder.encode(originToken, "UTF-8")}"
            val junoCodeResp = httpGet(junoCodeUrl, headers = mapOf("User-Agent" to CHROME_UA), followRedirects = false)
            val junoLocation = junoCodeResp.getHeader("Location") ?: return null
            val junoCode = parseQueryParam(junoLocation, "code") ?: return null

            val tokenFormBody = FormBody.Builder()
                .add("grant_type", "authorization_code")
                .add("code", junoCode)
                .add("code_verifier", verifier)
                .add("client_id", JUNO_CLIENT_ID)
                .add("client_secret", JUNO_CLIENT_SECRET)
                .add("redirect_uri", JUNO_REDIRECT_URI)
                .add("token_format", "JWS")
                .build()
            exchangeJunoToken(context, tokenFormBody)
        } catch (e: Exception) {
            Log.e(TAG, "ensureJunoToken exception", e)
            null
        }
    }

    private fun refreshJunoToken(context: Context, refreshToken: String): String? {
        return try {
            val formBody = FormBody.Builder()
                .add("grant_type", "refresh_token")
                .add("client_id", JUNO_CLIENT_ID)
                .add("client_secret", JUNO_CLIENT_SECRET)
                .add("refresh_token", refreshToken)
                .add("token_format", "JWS")
                .build()
            exchangeJunoToken(context, formBody)
        } catch (e: Exception) {
            Log.w(TAG, "refreshJunoToken failed: ${e.message}")
            null
        }
    }

    private fun exchangeJunoToken(context: Context, formBody: FormBody): String? {
        val tokenRespText = httpPostForm(EA_TOKEN_URL, formBody, headers = mapOf("User-Agent" to EAAPP_UA))
        val json = JSONObject(tokenRespText)
        val accessToken = json.optString("access_token", "")
        if (accessToken.isEmpty()) return null
        val refreshToken = json.optString("refresh_token", "").ifEmpty { null }
        val expiresIn = json.optLong("expires_in", 86400L)
        val expiresAt = System.currentTimeMillis() + expiresIn * 1000L
        SessionManager.saveJunoTokens(context, accessToken, refreshToken, expiresAt)
        return accessToken
    }

    private fun ensureGlacierToken(context: Context, force: Boolean = false): String? {
        val session = SessionManager.getSession(context) ?: return null
        val now = System.currentTimeMillis()

        if (!force && !session.glacierAccessToken.isNullOrEmpty() && now < session.glacierExpiresAt - 120_000L) {
            return session.glacierAccessToken
        }

        // 1. 优先尝试 refresh_token 刷新
        if (!force && !session.glacierRefreshToken.isNullOrEmpty()) {
            val refreshed = refreshGlacierToken(context, session.glacierRefreshToken)
            if (refreshed != null) return refreshed
        }

        // 2. 使用 JUNO token 换取 GLACIER authCode 与 token
        val junoToken = ensureJunoToken(context, force = force) ?: return null
        return try {
            val encodedRedirect = URLEncoder.encode(GLACIER_REDIRECT_URI, "UTF-8")
            val glacierCodeUrl =
                "$EA_AUTH_URL?client_id=$GLACIER_CLIENT_ID&response_type=code&prompt=none&release_type=prod&redirect_uri=$encodedRedirect&access_token=${URLEncoder.encode(junoToken, "UTF-8")}"
            val glacierCodeResp = httpGet(
                glacierCodeUrl,
                headers = mapOf("User-Agent" to ORIGIN_DM_UA),
                followRedirects = false
            )
            val glacierLocation = glacierCodeResp.getHeader("Location") ?: return null
            val glacierCode = parseQueryParam(glacierLocation, "code") ?: return null

            val tokenFormBody = FormBody.Builder()
                .add("grant_type", "authorization_code")
                .add("client_id", GLACIER_CLIENT_ID)
                .add("client_secret", GLACIER_CLIENT_SECRET)
                .add("code", glacierCode)
                .add("redirect_uri", GLACIER_REDIRECT_URI)
                .add("token_format", "JWS")
                .build()
            exchangeGlacierToken(context, tokenFormBody)
        } catch (e: Exception) {
            Log.e(TAG, "ensureGlacierToken exception", e)
            null
        }
    }

    private fun refreshGlacierToken(context: Context, refreshToken: String): String? {
        return try {
            val formBody = FormBody.Builder()
                .add("grant_type", "refresh_token")
                .add("client_id", GLACIER_CLIENT_ID)
                .add("client_secret", GLACIER_CLIENT_SECRET)
                .add("refresh_token", refreshToken)
                .add("token_format", "JWS")
                .build()
            exchangeGlacierToken(context, formBody)
        } catch (e: Exception) {
            Log.w(TAG, "refreshGlacierToken failed: ${e.message}")
            null
        }
    }

    private fun exchangeGlacierToken(context: Context, formBody: FormBody): String? {
        val tokenRespText = httpPostForm(
            EA_TOKEN_URL,
            formBody,
            headers = mapOf("User-Agent" to ORIGIN_DM_UA)
        )
        val json = JSONObject(tokenRespText)
        val accessToken = json.optString("access_token", "")
        if (accessToken.isEmpty()) return null
        val refreshToken = json.optString("refresh_token", "").ifEmpty { null }
        val expiresIn = json.optLong("expires_in", 259200L)
        val expiresAt = System.currentTimeMillis() + expiresIn * 1000L
        SessionManager.saveGlacierTokens(context, accessToken, refreshToken, expiresAt)
        return accessToken
    }

    private fun requestGatewayAuthCodeViaCookies(
        context: Context,
        gatewayClientId: String
    ): AuthCodeOutcome {
        val session = SessionManager.getSession(context)
            ?: return AuthCodeOutcome(null, isAuthError = true, errorMessage = "未检测到登录信息，请重新登录")
        val cookieHeader = buildCookieHeader(session)
        if (cookieHeader.isEmpty()) {
            return AuthCodeOutcome(null, isAuthError = true, errorMessage = "登录 Cookie 为空，请重新登录")
        }

        val authCodeUrl =
            "$EA_AUTH_URL?client_id=$gatewayClientId&response_type=code&release_type=none"
        val authCodeResp = httpGet(authCodeUrl, headers = mapOf("Cookie" to cookieHeader), followRedirects = false)
        syncSetCookies(context, authCodeResp)

        if (authCodeResp.statusCode != 302 && authCodeResp.statusCode != 200) {
            return AuthCodeOutcome(
                null,
                isAuthError = true,
                errorMessage = "EA 认证失败 (HTTP ${authCodeResp.statusCode})，登录状态可能已过期"
            )
        }

        val location = authCodeResp.getHeader("Location")
            ?: return AuthCodeOutcome(
                null,
                isAuthError = true,
                errorMessage = "EA 未返回重定向 Location，登录状态可能已失效"
            )

        val authCode = parseQueryParam(location, "code")
            ?: return AuthCodeOutcome(
                null,
                isAuthError = true,
                errorMessage = "EA 重定向未包含 authCode，登录状态已过期或失效"
            )

        return AuthCodeOutcome(authCode)
    }

    /**
     * 与 NoneBot 插件 _request_gateway_auth_code_via_oauth 一致：
     * 当 Cookie 失效时，尝试用持久化或经 refresh_token 续期的 JUNO / GLACIER OAuth Token 换取 Gateway authCode，
     * 并自动同步响应头中的 Set-Cookie。
     */
    private fun requestGatewayAuthCodeViaOAuth(
        context: Context,
        gatewayClientId: String
    ): String? {
        val session = SessionManager.getSession(context) ?: return null
        val now = System.currentTimeMillis()
        val candidateTokens = mutableListOf<Pair<String, String>>()

        // 1. 尝试 JUNO token（优先用未过期的缓存，否则用 junoRefreshToken 续期）
        val junoTok = when {
            !session.junoAccessToken.isNullOrEmpty() && now < session.junoExpiresAt - 120_000L ->
                session.junoAccessToken
            !session.junoRefreshToken.isNullOrEmpty() ->
                refreshJunoToken(context, session.junoRefreshToken)
            else -> null
        }
        if (!junoTok.isNullOrEmpty()) {
            candidateTokens.add("JUNO" to junoTok)
        }

        // 2. 尝试 GLACIER token（优先用未过期的缓存，否则用 glacierRefreshToken 续期）
        val latestSession = SessionManager.getSession(context) ?: session
        val glacierTok = when {
            !latestSession.glacierAccessToken.isNullOrEmpty() && now < latestSession.glacierExpiresAt - 120_000L ->
                latestSession.glacierAccessToken
            !latestSession.glacierRefreshToken.isNullOrEmpty() ->
                refreshGlacierToken(context, latestSession.glacierRefreshToken)
            else -> null
        }
        if (!glacierTok.isNullOrEmpty()) {
            candidateTokens.add("GLACIER" to glacierTok)
        }

        for ((label, token) in candidateTokens) {
            try {
                val url =
                    "$EA_AUTH_URL?client_id=$gatewayClientId&response_type=code&release_type=none&access_token=${URLEncoder.encode(token, "UTF-8")}"
                val resp = httpGet(url, headers = mapOf("User-Agent" to CHROME_UA), followRedirects = false)
                syncSetCookies(context, resp)
                val location = resp.getHeader("Location") ?: continue
                val code = parseQueryParam(location, "code")
                if (!code.isNullOrEmpty()) {
                    Log.i(TAG, "Recovered Gateway authCode via $label OAuth token")
                    return code
                }
            } catch (e: Exception) {
                Log.w(TAG, "OAuth authCode recovery via $label failed: ${e.message}")
            }
        }
        return null
    }

    private fun exchangeAuthCodeForGatewaySession(
        host: String,
        locale: String,
        gatewayLoginPlatform: String,
        authCode: String
    ): GatewayLoginOutcome {
        val rpcUrl = "https://$host/jsonrpc/$gatewayLoginPlatform/api"
        val envPayload = JSONObject().apply {
            put("jsonrpc", "2.0")
            put("method", "Authentication.getEnvIdViaAuthCode")
            put("params", JSONObject().apply {
                put("authCode", authCode)
                put("locale", locale)
            })
            put("id", "1")
        }

        val envResp = httpPostJson(rpcUrl, envPayload.toString(), headers = emptyMap())
        val envJson = JSONObject(envResp)
        if (envJson.has("error")) {
            val errObj = envJson.optJSONObject("error")
            val code = errObj?.optInt("code", 0) ?: 0
            val errMsg = errObj?.optString("message") ?: envJson.optString("error")
            return GatewayLoginOutcome(
                sessionId = null,
                loginPlatform = gatewayLoginPlatform,
                isAuthExpired = (code == -32501),
                errorMessage = "Gateway 认证失败: $errMsg"
            )
        }

        val resultObj = envJson.optJSONObject("result")
            ?: return GatewayLoginOutcome(
                sessionId = null,
                loginPlatform = gatewayLoginPlatform,
                isAuthExpired = true,
                errorMessage = "Gateway 未返回有效的 Session 数据"
            )
        val gatewaySessionId = resultObj.optString("sessionId")
        if (gatewaySessionId.isEmpty()) {
            return GatewayLoginOutcome(
                sessionId = null,
                loginPlatform = gatewayLoginPlatform,
                isAuthExpired = true,
                errorMessage = "Gateway 登录未获得 SessionId"
            )
        }

        return GatewayLoginOutcome(
            sessionId = gatewaySessionId,
            loginPlatform = gatewayLoginPlatform,
            isAuthExpired = false
        )
    }

    private fun loginGatewayChannel(
        context: Context,
        host: String,
        locale: String,
        authChannel: String,
        allowOAuthFallback: Boolean = true
    ): GatewayLoginOutcome {
        val gatewayClientId = if (authChannel == "ps") "sparta-backend-as-user-ps4" else "sparta-backend-as-user-pc"
        val gatewayLoginPlatform = if (authChannel == "ps") "ps4" else "pc"

        val cookieOutcome = requestGatewayAuthCodeViaCookies(context, gatewayClientId)
        var authCode = cookieOutcome.code
        if (authCode == null) {
            if (allowOAuthFallback && cookieOutcome.isAuthError) {
                authCode = requestGatewayAuthCodeViaOAuth(context, gatewayClientId)
            }
            if (authCode == null) {
                return GatewayLoginOutcome(
                    sessionId = null,
                    loginPlatform = gatewayLoginPlatform,
                    isAuthExpired = cookieOutcome.isAuthError,
                    errorMessage = cookieOutcome.errorMessage ?: "登录状态已过期，请重新登录"
                )
            }
        }

        return exchangeAuthCodeForGatewaySession(host, locale, gatewayLoginPlatform, authCode)
    }

    private fun loginGatewayChannelViaOAuthOnly(
        context: Context,
        host: String,
        locale: String,
        authChannel: String
    ): GatewayLoginOutcome {
        val gatewayClientId = if (authChannel == "ps") "sparta-backend-as-user-ps4" else "sparta-backend-as-user-pc"
        val gatewayLoginPlatform = if (authChannel == "ps") "ps4" else "pc"
        val authCode = requestGatewayAuthCodeViaOAuth(context, gatewayClientId)
            ?: return GatewayLoginOutcome(
                sessionId = null,
                loginPlatform = gatewayLoginPlatform,
                isAuthExpired = true,
                errorMessage = "当前登录状态已失效，请重新登录"
            )
        return exchangeAuthCodeForGatewaySession(host, locale, gatewayLoginPlatform, authCode)
    }

    private fun fetchAvatarViaJuno(nucleusId: Long, junoToken: String): String {
        return try {
            val query = JSONObject().apply {
                put("query", "query { playerByPd(pd: \"$nucleusId\") { pd avatar { large { path } medium { path } } } }")
            }
            val respText = httpPostJson(JUNO_GRAPHQL_URL, query.toString(), headers = mapOf("Authorization" to "Bearer $junoToken", "User-Agent" to EAAPP_UA))
            val json = JSONObject(respText)
            val avatarObj = json.optJSONObject("data")?.optJSONObject("playerByPd")?.optJSONObject("avatar")
            val large = avatarObj?.optJSONObject("large")?.optString("path", "") ?: ""
            val medium = avatarObj?.optJSONObject("medium")?.optString("path", "") ?: ""
            val res = large.ifEmpty { medium }
            if (res == "null" || res == "null/null") "" else res
        } catch (e: Exception) {
            ""
        }
    }

    suspend fun queryPlayer(
        context: Context,
        game: String,
        platform: String,
        playerName: String
    ): QueryResult = withContext(Dispatchers.IO) {
        if (!SessionManager.isLoggedIn(context)) {
            return@withContext QueryResult.Error(
                errorMessage = "未检测到登录 Token，请先在【我的】页进行登录",
                isAuthExpired = true
            )
        }

        val gameKey = game.lowercase().trim()
        val platKey = platform.lowercase().trim()

        val (host, gameCode, locale) = GAME_SPECS[gameKey]
            ?: return@withContext QueryResult.Error("不支持的游戏版本: $game")

        val authChannel = if (platKey == "ps4") "ps" else "pc"

        Log.d(TAG, "Starting query for '$playerName', game=$gameKey, platform=$platKey")

        try {
            // Step 1 & 2: Cookie (含 OAuth 续期回退) -> Sparta authCode -> Gateway SessionId
            // 若查询 PS 平台但登录账号为 PC 凭证（PS 通道登录失败），自动降级使用 PC 通道凭证登录 Gateway
            var loginOutcome = loginGatewayChannel(context, host, locale, authChannel, allowOAuthFallback = true)
            if (loginOutcome.sessionId == null && authChannel == "ps") {
                Log.w(TAG, "PS gateway login failed (${loginOutcome.errorMessage}), falling back to PC channel")
                loginOutcome = loginGatewayChannel(context, host, locale, "pc", allowOAuthFallback = true)
            }
            if (loginOutcome.sessionId == null) {
                if (loginOutcome.isAuthExpired) {
                    SessionManager.setSessionExpired(context, true)
                    return@withContext QueryResult.Error(
                        errorMessage = "当前登录状态已过期，请前往【我的】页面重新登录",
                        isAuthExpired = true
                    )
                }
                return@withContext QueryResult.Error(loginOutcome.errorMessage ?: "Gateway 登录失败")
            }

            var gatewaySessionId = loginOutcome.sessionId
            SessionManager.setSessionExpired(context, false)

            // Step 3: Resolve personaId and nucleusId via EADP Search (reuse JUNO / GLACIER token with auto-refresh)
            var resolvedPersonaId: Long? = playerName.trim().toLongOrNull()
            var resolvedDisplayName = playerName.trim()
            var nucleusId: Long? = null

            val junoToken = ensureJunoToken(context, force = false)
            if (junoToken == null && resolvedPersonaId == null) {
                SessionManager.setSessionExpired(context, true)
                return@withContext QueryResult.Error(
                    errorMessage = "当前登录状态已过期，无法验证 EA 授权，请前往【我的】页面重新登录",
                    isAuthExpired = true
                )
            }

            val searchResult = if (junoToken != null) {
                searchPlayerPersona(context, platKey, resolvedDisplayName)
            } else {
                null
            }
            if (searchResult != null) {
                resolvedPersonaId = searchResult.first
                resolvedDisplayName = searchResult.second
                nucleusId = searchResult.third
            }

            if (resolvedPersonaId == null) {
                return@withContext QueryResult.Error("未找到玩家「$playerName」（平台: $platform）")
            }

            // Step 4: Fetch DetailedStats, Weapons, Vehicles, BasicStats, Emblem, and Avatar
            val statsRpcUrl = "https://$host/jsonrpc/$platKey/api"
            val statsPayload = JSONObject().apply {
                put("jsonrpc", "2.0")
                put("method", "Stats.detailedStatsByPersonaId")
                put("params", JSONObject().apply {
                    put("game", gameCode)
                    put("personaId", resolvedPersonaId)
                })
                put("id", "2")
            }
            val weaponsPayload = JSONObject().apply {
                put("jsonrpc", "2.0")
                put("method", "Progression.getWeaponsByPersonaId")
                put("params", JSONObject().apply {
                    put("game", gameCode)
                    put("personaId", resolvedPersonaId)
                })
                put("id", "3")
            }
            val vehiclesPayload = JSONObject().apply {
                put("jsonrpc", "2.0")
                put("method", "Progression.getVehiclesByPersonaId")
                put("params", JSONObject().apply {
                    put("game", gameCode)
                    put("personaId", resolvedPersonaId)
                })
                put("id", "4")
            }
            val basicPayload = JSONObject().apply {
                put("jsonrpc", "2.0")
                put("method", "Stats.basicStatsByPersonaId")
                put("params", JSONObject().apply {
                    put("game", gameCode)
                    put("personaId", resolvedPersonaId)
                })
                put("id", "5")
            }
            val emblemPayload = JSONObject().apply {
                put("jsonrpc", "2.0")
                put("method", "Emblems.getEquippedEmblem")
                put("params", JSONObject().apply {
                    put("personaId", resolvedPersonaId)
                    put("platform", platKey)
                })
                put("id", "6")
            }

            var statsRespText = httpPostJson(statsRpcUrl, statsPayload.toString(), headers = mapOf("X-Gatewaysession" to gatewaySessionId))
            var statsJson = JSONObject(statsRespText)

            // 若遇到 -32501 (Session 失效)，尝试重新登录 Gateway 并重试一次
            if (statsJson.has("error") && statsJson.optJSONObject("error")?.optInt("code", 0) == -32501) {
                var relogin = loginGatewayChannel(context, host, locale, authChannel, allowOAuthFallback = true)
                if (relogin.sessionId == null && authChannel == "ps") {
                    relogin = loginGatewayChannel(context, host, locale, "pc", allowOAuthFallback = true)
                }
                if (relogin.sessionId != null) {
                    gatewaySessionId = relogin.sessionId
                    statsRespText = httpPostJson(statsRpcUrl, statsPayload.toString(), headers = mapOf("X-Gatewaysession" to gatewaySessionId))
                    statsJson = JSONObject(statsRespText)
                } else {
                    SessionManager.setSessionExpired(context, true)
                    return@withContext QueryResult.Error(
                        errorMessage = "当前登录状态已过期，请前往【我的】页面重新登录",
                        isAuthExpired = true
                    )
                }
            }

            if (statsJson.has("error")) {
                val errObj = statsJson.optJSONObject("error")
                val code = errObj?.optInt("code", 0) ?: 0
                val errMsg = errObj?.optString("message") ?: "未知错误"
                if (code == -32501) {
                    SessionManager.setSessionExpired(context, true)
                    return@withContext QueryResult.Error(
                        errorMessage = "当前登录状态已过期，请前往【我的】页面重新登录",
                        isAuthExpired = true
                    )
                }
                val reason = when (code) {
                    -32856 -> "玩家不存在或无该游戏战绩数据"
                    else -> errMsg
                }
                return@withContext QueryResult.Error("查询失败: $reason (代码 $code)")
            }

            val weaponsRespText = httpPostJson(statsRpcUrl, weaponsPayload.toString(), headers = mapOf("X-Gatewaysession" to gatewaySessionId))
            val vehiclesRespText = httpPostJson(statsRpcUrl, vehiclesPayload.toString(), headers = mapOf("X-Gatewaysession" to gatewaySessionId))
            val basicRespText = httpPostJson(statsRpcUrl, basicPayload.toString(), headers = mapOf("X-Gatewaysession" to gatewaySessionId))

            var emblemUrl = ""
            if (gameKey == "bf1" || gameKey == "bf4") {
                try {
                    val emblemRespText = httpPostJson(statsRpcUrl, emblemPayload.toString(), headers = mapOf("X-Gatewaysession" to gatewaySessionId))
                    val emblemJson = JSONObject(emblemRespText)
                    val rawEmblem = emblemJson.optString("result", "")
                    if (rawEmblem.isNotEmpty() && rawEmblem != "null") {
                        emblemUrl = expandAssetUrl(rawEmblem).replace("[SIZE]", "256").replace("[FORMAT]", "png")
                    }
                } catch (e: Exception) {
                    // ignore
                }
            }

            val statsResult = statsJson.optJSONObject("result") ?: JSONObject()
            val weaponsResult = JSONObject(weaponsRespText).optJSONObject("result")?.optJSONArray("result")
                ?: JSONObject(weaponsRespText).optJSONArray("result")
            val vehiclesResult = JSONObject(vehiclesRespText).optJSONObject("result")?.optJSONArray("result")
                ?: JSONObject(vehiclesRespText).optJSONArray("result")
            val basicResult = JSONObject(basicRespText).optJSONObject("result") ?: JSONObject()

            // Avatar resolution via Juno GraphQL or EA CDN
            var avatarUrl = ""
            val targetNucleusId = nucleusId ?: statsResult.optLong("nucleusId", 0L).let { if (it > 0) it else null }
            if (targetNucleusId != null && targetNucleusId > 0) {
                val activeJunoToken = ensureJunoToken(context, force = false)
                if (activeJunoToken != null) {
                    val junoAvatar = fetchAvatarViaJuno(targetNucleusId, activeJunoToken)
                    if (junoAvatar.isNotEmpty() && junoAvatar != "null") {
                        avatarUrl = expandAssetUrl(junoAvatar)
                    }
                }
                if (avatarUrl.isEmpty()) {
                    avatarUrl = "https://av-prod.s3.amazonaws.com/avatar/user/$targetNucleusId/avatar.png"
                }
            } else {
                avatarUrl = "https://av-prod.s3.amazonaws.com/avatar/user/$resolvedPersonaId/avatar.png"
            }

            val combinedJson = JSONObject().apply {
                put("stats", statsResult)
                put("basicStats", basicResult)
                if (weaponsResult != null) put("weaponsGroups", weaponsResult)
                if (vehiclesResult != null) put("vehiclesGroups", vehiclesResult)
                put("emblem", emblemUrl)
                put("avatar", avatarUrl)
                put("personaId", resolvedPersonaId)
                put("nucleusId", targetNucleusId ?: 0L)
            }

            return@withContext QueryResult.Success(
                playerName = resolvedDisplayName,
                personaId = resolvedPersonaId,
                nucleusId = targetNucleusId,
                avatarUrl = avatarUrl,
                emblemUrl = emblemUrl,
                game = gameKey.uppercase(),
                platform = platKey.uppercase(),
                summaryText = "",
                rawDataJson = combinedJson.toString()
            )

        } catch (e: Exception) {
            Log.e(TAG, "Query exception", e)
            return@withContext QueryResult.Error("请求异常: ${e.localizedMessage ?: e.message}")
        }
    }

    private fun searchPlayersEadp(
        context: Context,
        query: String,
        byPidId: Boolean = false,
        namespace: String? = null,
        useGlacier: Boolean = false,
        autoRefresh: Boolean = true
    ): List<Map<String, String>> {
        val token = if (useGlacier) {
            ensureGlacierToken(context, force = false)
        } else {
            ensureJunoToken(context, force = false)
        } ?: return emptyList()

        val escaped = query.trim().replace("\\", "\\\\").replace("\"", "\\\"")
        val dsl = if (byPidId) "pidId=\"$escaped\"" else "displayName=\"$escaped\""
        var pbPayload = pbBytes(1, pbString(1, dsl))
        if (!namespace.isNullOrBlank()) {
            pbPayload += pbString(2, namespace.trim())
        }

        val outcome = grpcUnary(
            EADP_SEARCH_URL,
            pbPayload,
            headers = mapOf(
                "authorization" to "Bearer $token"
            )
        )

        if ((outcome.httpStatus == 401 || outcome.grpcStatus == "16") && autoRefresh) {
            if (useGlacier) {
                ensureGlacierToken(context, force = true)
            } else {
                ensureJunoToken(context, force = true)
            }
            return searchPlayersEadp(
                context = context,
                query = query,
                byPidId = byPidId,
                namespace = namespace,
                useGlacier = useGlacier,
                autoRefresh = false
            )
        }

        return if (outcome.body.isNotEmpty()) parseEadpPersonas(outcome.body) else emptyList()
    }

    private fun searchPlayerPersona(
        context: Context,
        platform: String,
        queryName: String
    ): Triple<Long, String, Long?>? {
        return try {
            var matched: Map<String, String>? = null

            if (platform == "ps4") {
                val targetNs = "ps3"
                val candidates = searchPlayersEadp(
                    context = context,
                    query = queryName,
                    byPidId = false,
                    namespace = targetNs,
                    useGlacier = true
                )
                matched = pickCandidate(candidates, queryName, targetNs)
                if (matched != null && (matched["namespaceName"] ?: "").lowercase() != targetNs) {
                    matched = null
                }
            } else {
                val targetNs = if (platform == "xboxone") "xbox" else "cem_ea_id"
                val candidates = searchPlayersEadp(
                    context = context,
                    query = queryName,
                    byPidId = false,
                    namespace = null,
                    useGlacier = false
                )
                matched = pickCandidate(candidates, queryName, targetNs)

                // 若按昵称命中了同一账号的其他命名空间（如 steam / cem_ea_id），再按 pidId 取出目标平台的 personaId
                if (matched != null && (matched["namespaceName"] ?: "").lowercase() != targetNs) {
                    val matchedNucleusId = matched["nucleusId"] ?: ""
                    if (matchedNucleusId.isNotEmpty()) {
                        val siblingList = searchPlayersEadp(
                            context = context,
                            query = matchedNucleusId,
                            byPidId = true,
                            namespace = null,
                            useGlacier = false
                        )
                        val sibling = siblingList.firstOrNull {
                            (it["namespaceName"] ?: "").lowercase() == targetNs
                        }
                        if (sibling != null) {
                            matched = sibling
                        } else if (platform == "xboxone") {
                            matched = null
                        }
                    } else if (platform == "xboxone") {
                        matched = null
                    }
                }
            }

            if (matched != null) {
                val pidStr = matched["personaId"] ?: ""
                val nIdStr = matched["nucleusId"] ?: ""
                val dispName = matched["displayName"]?.ifEmpty { queryName } ?: queryName
                if (pidStr.isNotEmpty()) {
                    return Triple(pidStr.toLong(), dispName, nIdStr.toLongOrNull())
                }
            }

            null
        } catch (e: Exception) {
            Log.e(TAG, "searchPlayerPersona exception", e)
            null
        }
    }

    private data class PbField(val no: Int, val wire: Int, val value: Any)

    private fun pbDecode(buf: ByteArray): List<PbField> {
        val fields = mutableListOf<PbField>()
        var i = 0
        val n = buf.size

        fun readVarint(): Long {
            var v = 0L
            var shift = 0
            while (i < n) {
                val b = buf[i++].toInt() and 0xFF
                v = v or ((b and 0x7F).toLong() shl shift)
                if ((b and 0x80) == 0) return v
                shift += 7
                if (shift > 70) break
            }
            return v
        }

        while (i < n) {
            val key = readVarint()
            val no = (key ushr 3).toInt()
            val wire = (key and 7).toInt()
            if (no == 0) break
            when (wire) {
                0 -> {
                    val v = readVarint()
                    fields.add(PbField(no, wire, v))
                }
                2 -> {
                    val len = readVarint().toInt()
                    if (i + len > n) break
                    val bytes = buf.copyOfRange(i, i + len)
                    i += len
                    fields.add(PbField(no, wire, bytes))
                }
                5 -> {
                    if (i + 4 > n) break
                    val bytes = buf.copyOfRange(i, i + 4)
                    i += 4
                    fields.add(PbField(no, wire, bytes))
                }
                1 -> {
                    if (i + 8 > n) break
                    val bytes = buf.copyOfRange(i, i + 8)
                    i += 8
                    fields.add(PbField(no, wire, bytes))
                }
                else -> break
            }
        }
        return fields
    }

    private fun readWrappedString(buf: ByteArray): String {
        try {
            val inner = pbDecode(buf)
            for (f in inner) {
                if (f.no == 1 && f.wire == 2 && f.value is ByteArray) {
                    return String(f.value as ByteArray, Charsets.UTF_8)
                }
            }
        } catch (e: Exception) {
            // ignore
        }
        return String(buf, Charsets.UTF_8)
    }

    private fun parseEadpPersonas(respBody: ByteArray): List<Map<String, String>> {
        val results = mutableListOf<Map<String, String>>()
        val topFields = pbDecode(respBody)
        for (top in topFields) {
            if (top.no == 1 && top.wire == 2 && top.value is ByteArray) {
                val inner = pbDecode(top.value as ByteArray)
                val fieldMap = mutableMapOf<Int, ByteArray>()
                for (f in inner) {
                    if (f.wire == 2 && f.value is ByteArray) {
                        fieldMap[f.no] = f.value as ByteArray
                    }
                }

                fun getStr(no: Int): String {
                    val raw = fieldMap[no] ?: return ""
                    return readWrappedString(raw)
                }

                val nucleusId = getStr(2)
                val personaId = getStr(1)
                val rawName = getStr(4)
                val displayName = getStr(3).ifEmpty { rawName }
                val namespaceName = getStr(5).ifEmpty { "cem_ea_id" }

                if (personaId.isNotEmpty() && nucleusId.isNotEmpty()) {
                    results.add(
                        mapOf(
                            "personaId" to personaId,
                            "nucleusId" to nucleusId,
                            "displayName" to displayName,
                            "name" to rawName,
                            "namespaceName" to namespaceName
                        )
                    )
                }
            }
        }
        return results
    }

    private fun pickCandidate(
        candidates: List<Map<String, String>>,
        query: String,
        targetNs: String
    ): Map<String, String>? {
        if (candidates.isEmpty()) return null
        val qLower = query.trim().lowercase()

        fun score(item: Map<String, String>): Pair<Int, Int> {
            val nsMatch = if ((item["namespaceName"] ?: "").lowercase() == targetNs) 2 else 0
            val dispName = (item["displayName"] ?: "").lowercase()
            val rawName = (item["name"] ?: "").lowercase()
            val exactName = if (dispName == qLower || rawName == qLower) 2 else 0
            return Pair(exactName, nsMatch)
        }

        val best = candidates.maxByOrNull { score(it).first * 10 + score(it).second } ?: return null
        val (bestExact, bestNs) = score(best)
        if (bestExact == 0 && bestNs == 0) return null
        return best
    }

    private fun buildPcSign(): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val ts = sdf.format(Date())
        val mid = fnv1a64("Microsoft CorporationNoneMicrosoft CorporationNone1970-01-0100:00:00.000000000+0000None")
        val payloadObj = JSONObject().apply {
            put("av", "v1")
            put("bsn", "None")
            put("gid", 0)
            put("hsn", "None")
            put("mid", mid)
            put("msn", "None")
            put("sv", "v1")
            put("ts", ts)
        }
        val payloadBytes = payloadObj.toString().toByteArray(Charsets.UTF_8)
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(PC_SIGN_KEY.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val sig = mac.doFinal(payloadBytes)
        return "${b64Url(payloadBytes)}.${b64Url(sig)}"
    }

    private fun fnv1a64(text: String): String {
        var h = -0x344211f434758d7bL
        val prime = 0x100000001B3L
        for (b in text.toByteArray(Charsets.UTF_8)) {
            h = (h xor (b.toLong() and 0xFF)) * prime
        }
        return h.toULong().toString()
    }

    private fun buildPkce(): Pair<String, String> {
        val randomBytes = ByteArray(32)
        SecureRandom().nextBytes(randomBytes)
        val verifier = b64Url(randomBytes)
        val md = MessageDigest.getInstance("SHA-256")
        val challengeBytes = md.digest(verifier.toByteArray(Charsets.US_ASCII))
        val challenge = b64Url(challengeBytes)
        return Pair(verifier, challenge)
    }

    private fun b64Url(bytes: ByteArray): String {
        return Base64.encodeToString(bytes, Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING)
    }

    private fun encVarint(value: Long): ByteArray {
        var v = value
        val out = ByteArrayOutputStream()
        while (true) {
            val b = (v and 0x7F).toInt()
            v = v ushr 7
            if (v != 0L) {
                out.write(b or 0x80)
            } else {
                out.write(b)
                break
            }
        }
        return out.toByteArray()
    }

    private fun pbBytes(fieldNo: Int, data: ByteArray): ByteArray {
        val tag = encVarint(((fieldNo shl 3) or 2).toLong())
        val len = encVarint(data.size.toLong())
        return tag + len + data
    }

    private fun pbString(fieldNo: Int, text: String): ByteArray {
        return pbBytes(fieldNo, text.toByteArray(Charsets.UTF_8))
    }

    private data class HttpResponse(
        val statusCode: Int,
        val headers: Map<String, List<String>>,
        val bodyText: String
    ) {
        fun getHeader(name: String): String? {
            return headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()
        }

        fun getHeaders(name: String): List<String> {
            return headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value ?: emptyList()
        }
    }

    private fun httpGet(
        urlStr: String,
        headers: Map<String, String>,
        followRedirects: Boolean = false
    ): HttpResponse {
        val client = if (followRedirects) {
            okHttpClient.newBuilder().followRedirects(true).followSslRedirects(true).build()
        } else {
            okHttpClient
        }

        val reqBuilder = Request.Builder().url(urlStr)
        headers.forEach { (k, v) -> reqBuilder.header(k, v) }

        val response = client.newCall(reqBuilder.build()).execute()
        val statusCode = response.code
        val responseHeaders = mutableMapOf<String, List<String>>()
        response.headers.names().forEach { name ->
            responseHeaders[name] = response.headers.values(name)
        }
        val bodyText = response.body?.string() ?: ""

        return HttpResponse(statusCode, responseHeaders, bodyText)
    }

    private fun httpPostJson(urlStr: String, jsonBody: String, headers: Map<String, String>): String {
        val reqBuilder = Request.Builder()
            .url(urlStr)
            .post(jsonBody.toRequestBody("application/json; charset=utf-8".toMediaType()))

        headers.forEach { (k, v) -> reqBuilder.header(k, v) }

        val response = okHttpClient.newCall(reqBuilder.build()).execute()
        return response.body?.string() ?: ""
    }

    private fun httpPostForm(urlStr: String, formBody: FormBody, headers: Map<String, String>): String {
        val reqBuilder = Request.Builder()
            .url(urlStr)
            .post(formBody)

        headers.forEach { (k, v) -> reqBuilder.header(k, v) }

        val response = okHttpClient.newCall(reqBuilder.build()).execute()
        return response.body?.string() ?: ""
    }

    private fun grpcUnary(
        urlStr: String,
        payload: ByteArray,
        headers: Map<String, String>
    ): GrpcOutcome {
        val len = payload.size
        val frame = ByteArray(5 + len)
        frame[0] = 0.toByte()
        frame[1] = ((len ushr 24) and 0xFF).toByte()
        frame[2] = ((len ushr 16) and 0xFF).toByte()
        frame[3] = ((len ushr 8) and 0xFF).toByte()
        frame[4] = (len and 0xFF).toByte()
        System.arraycopy(payload, 0, frame, 5, len)

        val reqBuilder = Request.Builder()
            .url(urlStr)
            .post(frame.toRequestBody("application/grpc".toMediaType()))
            .header("content-type", "application/grpc")
            .header("te", "trailers")
            .header("grpc-timeout", "15S")
            .header("user-agent", "grpc-kotlin/1.0")

        headers.forEach { (k, v) -> reqBuilder.header(k, v) }

        val client = okHttpClient.newBuilder()
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

        val response = client.newCall(reqBuilder.build()).execute()
        val httpStatus = response.code
        val grpcStatus = response.header("grpc-status")
        val rawBytes = response.body?.bytes() ?: return GrpcOutcome(httpStatus, grpcStatus, ByteArray(0))
        if (rawBytes.size < 5) {
            return GrpcOutcome(httpStatus, grpcStatus, ByteArray(0))
        }

        val isCompressed = (rawBytes[0].toInt() and 1) != 0
        if (isCompressed) {
            return GrpcOutcome(httpStatus, grpcStatus, ByteArray(0))
        }

        val msgLen = ((rawBytes[1].toInt() and 0xFF) shl 24) or
                     ((rawBytes[2].toInt() and 0xFF) shl 16) or
                     ((rawBytes[3].toInt() and 0xFF) shl 8) or
                     (rawBytes[4].toInt() and 0xFF)

        if (rawBytes.size < 5 + msgLen) {
            return GrpcOutcome(httpStatus, grpcStatus, ByteArray(0))
        }

        return GrpcOutcome(httpStatus, grpcStatus, rawBytes.copyOfRange(5, 5 + msgLen))
    }

    private fun parseQueryParam(urlStr: String, paramName: String): String? {
        return try {
            val parts = urlStr.split("?", "#")
            for (part in parts) {
                part.split("&").forEach { pair ->
                    val kv = pair.split("=", limit = 2)
                    if (kv.size == 2 && kv[0] == paramName) {
                        return URLDecoder.decode(kv[1], "UTF-8")
                    }
                }
            }
            null
        } catch (e: Exception) {
            null
        }
    }
}
