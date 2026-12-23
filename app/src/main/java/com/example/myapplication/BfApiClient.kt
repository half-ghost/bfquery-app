package com.example.myapplication

import android.content.Context
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URLDecoder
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

    data class Error(val errorMessage: String) : QueryResult()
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

    private const val CHROME_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/118.0.0.0 Safari/537.36"
    private const val EAAPP_UA = "EAApp/13.0 (Windows)"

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

    suspend fun fetchUserAccountData(context: Context): UserAccountData? = withContext(Dispatchers.IO) {
        val session = SessionManager.getSession(context) ?: return@withContext null
        try {
            val cookieHeader = "remid=${session.remid}; sid=${session.sid}"
            val authCodeUrl = "$EA_AUTH_URL?client_id=sparta-backend-as-user-pc&response_type=code&release_type=none"
            val authCodeResp = httpGet(authCodeUrl, headers = mapOf("Cookie" to cookieHeader), followRedirects = false)
            val location = authCodeResp.getHeader("Location") ?: return@withContext null
            val authCode = parseQueryParam(location, "code") ?: return@withContext null

            val rpcUrl = "https://sparta-gw-bf1.battlelog.com/jsonrpc/pc/api"
            val envPayload = JSONObject().apply {
                put("jsonrpc", "2.0")
                put("method", "Authentication.getEnvIdViaAuthCode")
                put("params", JSONObject().apply {
                    put("authCode", authCode)
                    put("locale", "zh-tw")
                })
                put("id", "1")
            }
            val envResp = httpPostJson(rpcUrl, envPayload.toString(), headers = emptyMap())
            val gatewaySessionId = JSONObject(envResp).optJSONObject("result")?.optString("sessionId") ?: ""
            if (gatewaySessionId.isEmpty()) return@withContext null

            // Call Companion.initApp
            val initAppPayload = JSONObject().apply {
                put("jsonrpc", "2.0")
                put("method", "Companion.initApp")
                put("params", JSONObject())
                put("id", "2")
            }
            val initAppRespText = httpPostJson(rpcUrl, initAppPayload.toString(), headers = mapOf("X-Gatewaysession" to gatewaySessionId))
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

            var avatarUrl = expandAssetUrl(primaryPersona.optString("avatar", ""))

            if (avatarUrl.isEmpty() || avatarUrl == "null") {
                if (nucleusId != null && nucleusId > 0) {
                    val junoToken = getJunoAccessToken(session.remid, session.sid)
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
                if (targetPersonaId == null && platKey == "pc") {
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
                                rank = extractRank(bRes?.opt("rank")) ?: extractRank(bRes?.optJSONObject("basicStats")?.opt("rank"))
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

    private fun getJunoAccessToken(remid: String, sid: String): String? {
        return try {
            val cookieHeader = "remid=$remid; sid=$sid"
            val originUrl = "$EA_AUTH_URL?client_id=ORIGIN_JS_SDK&response_type=token&redirect_uri=nucleus:rest&prompt=none&release_type=prod"
            val originResp = httpGet(originUrl, headers = mapOf("Cookie" to cookieHeader, "User-Agent" to CHROME_UA), followRedirects = false)
            var originToken = originResp.getHeader("Location")?.let { parseQueryParam(it, "access_token") } ?: ""
            if (originToken.isEmpty() && originResp.bodyText.isNotEmpty()) {
                originToken = JSONObject(originResp.bodyText).optString("access_token", "")
            }
            if (originToken.isEmpty()) return null

            val (verifier, challenge) = buildPkce()
            val pcSign = buildPcSign()
            val junoCodeUrl = "$EA_AUTH_URL?client_id=$JUNO_CLIENT_ID&sbiod_enabled=false&response_type=code&locale=en_US&pc_sign=$pcSign&nonce=${SecureRandom().nextInt(1000000000)}&code_challenge_method=S256&code_challenge=$challenge&prompt=none&access_token=$originToken"
            val junoCodeResp = httpGet(junoCodeUrl, headers = mapOf("User-Agent" to CHROME_UA), followRedirects = false)
            val junoLocation = junoCodeResp.getHeader("Location") ?: return null
            val junoCode = parseQueryParam(junoLocation, "code") ?: return null

            val tokenFormData = "grant_type=authorization_code&code=$junoCode&code_verifier=$verifier&client_id=$JUNO_CLIENT_ID&client_secret=$JUNO_CLIENT_SECRET&redirect_uri=${JUNO_REDIRECT_URI}&token_format=JWS"
            val tokenRespText = httpPostForm(EA_TOKEN_URL, tokenFormData, headers = mapOf("User-Agent" to EAAPP_UA))
            JSONObject(tokenRespText).optString("access_token", "").ifEmpty { null }
        } catch (e: Exception) {
            null
        }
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
        val session = SessionManager.getSession(context)
            ?: return@withContext QueryResult.Error("未检测到登录 Token，请先在【我的】页进行登录")

        val gameKey = game.lowercase().trim()
        val platKey = platform.lowercase().trim()

        val (host, gameCode, locale) = GAME_SPECS[gameKey]
            ?: return@withContext QueryResult.Error("不支持的游戏版本: $game")

        val authChannel = if (platKey == "ps4") "ps" else "pc"
        val gatewayClientId = if (authChannel == "ps") "sparta-backend-as-user-ps4" else "sparta-backend-as-user-pc"
        val gatewayLoginPlatform = if (authChannel == "ps") "ps4" else "pc"

        Log.d(TAG, "Starting query for '$playerName', game=$gameKey, platform=$platKey")

        try {
            // Step 1: Cookie -> Sparta authCode
            val cookieHeader = "remid=${session.remid}; sid=${session.sid}"
            val authCodeUrl =
                "$EA_AUTH_URL?client_id=$gatewayClientId&response_type=code&release_type=none"
            val authCodeResp = httpGet(authCodeUrl, headers = mapOf("Cookie" to cookieHeader), followRedirects = false)

            if (authCodeResp.statusCode != 302 && authCodeResp.statusCode != 200) {
                return@withContext QueryResult.Error("EA 认证失败 (HTTP ${authCodeResp.statusCode})，Cookie 可能已过期，请重新登录")
            }

            val location = authCodeResp.getHeader("Location")
                ?: return@withContext QueryResult.Error("EA 未返回重定向 Location，Cookie 可能已失效，请重新登录")

            val authCode = parseQueryParam(location, "code")
                ?: return@withContext QueryResult.Error("EA 重定向未包含 authCode，登录 Cookie 无效或已被拦截")

            // Step 2: authCode -> Gateway SessionId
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
                val errMsg = errObj?.optString("message") ?: envJson.optString("error")
                return@withContext QueryResult.Error("Gateway 认证失败: $errMsg")
            }

            val resultObj = envJson.optJSONObject("result")
                ?: return@withContext QueryResult.Error("Gateway 未返回有效的 Session 数据")
            val gatewaySessionId = resultObj.optString("sessionId")
            if (gatewaySessionId.isEmpty()) {
                return@withContext QueryResult.Error("Gateway 登录未获得 SessionId")
            }

            // Step 3: Resolve personaId and nucleusId via EADP Search
            var resolvedPersonaId: Long? = playerName.trim().toLongOrNull()
            var resolvedDisplayName = playerName.trim()
            var nucleusId: Long? = null

            val searchResult = searchPlayerPersona(session.remid, session.sid, platKey, resolvedDisplayName)
            if (searchResult != null) {
                resolvedPersonaId = searchResult.first
                resolvedDisplayName = searchResult.second
                nucleusId = searchResult.third
            }

            if (resolvedPersonaId == null) {
                return@withContext QueryResult.Error("未找到玩家「$playerName」（平台: $platform）")
            }

            // Step 4: Concurrently fetch DetailedStats, Weapons, Vehicles, BasicStats, Emblem, and Avatar!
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

            val statsRespText = httpPostJson(statsRpcUrl, statsPayload.toString(), headers = mapOf("X-Gatewaysession" to gatewaySessionId))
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

            val statsJson = JSONObject(statsRespText)
            if (statsJson.has("error")) {
                val errObj = statsJson.optJSONObject("error")
                val code = errObj?.optInt("code", 0) ?: 0
                val errMsg = errObj?.optString("message") ?: "未知错误"
                val reason = when (code) {
                    -32856 -> "玩家不存在或无该游戏战绩数据"
                    -32501 -> "Session 失效，请重试"
                    else -> errMsg
                }
                return@withContext QueryResult.Error("查询失败: $reason (代码 $code)")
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
                val junoToken = getJunoAccessToken(session.remid, session.sid)
                if (junoToken != null) {
                    val junoAvatar = fetchAvatarViaJuno(targetNucleusId, junoToken)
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

    private fun searchPlayerPersona(
        remid: String,
        sid: String,
        platform: String,
        queryName: String
    ): Triple<Long, String, Long?>? {
        return try {
            val cookieHeader = "remid=$remid; sid=$sid"

            // 1. ORIGIN Token
            val originUrl =
                "$EA_AUTH_URL?client_id=ORIGIN_JS_SDK&response_type=token&redirect_uri=nucleus:rest&prompt=none&release_type=prod"
            val originResp = httpGet(originUrl, headers = mapOf("Cookie" to cookieHeader, "User-Agent" to CHROME_UA), followRedirects = false)

            var originToken = originResp.getHeader("Location")?.let { parseQueryParam(it, "access_token") } ?: ""
            if (originToken.isEmpty() && originResp.bodyText.isNotEmpty()) {
                try {
                    originToken = JSONObject(originResp.bodyText).optString("access_token", "")
                } catch (e: Exception) {
                    // ignore
                }
            }

            if (originToken.isEmpty()) {
                return null
            }

            // 2. JUNO AuthCode
            val (verifier, challenge) = buildPkce()
            val pcSign = buildPcSign()
            val junoCodeUrl =
                "$EA_AUTH_URL?client_id=$JUNO_CLIENT_ID&sbiod_enabled=false&response_type=code&locale=en_US&pc_sign=$pcSign&nonce=${SecureRandom().nextInt(1000000000)}&code_challenge_method=S256&code_challenge=$challenge&prompt=none&access_token=$originToken"
            val junoCodeResp = httpGet(junoCodeUrl, headers = mapOf("User-Agent" to CHROME_UA), followRedirects = false)
            val junoLocation = junoCodeResp.getHeader("Location") ?: return null
            val junoCode = parseQueryParam(junoLocation, "code") ?: return null

            // 3. JUNO Token exchange
            val tokenFormData =
                "grant_type=authorization_code&code=$junoCode&code_verifier=$verifier&client_id=$JUNO_CLIENT_ID&client_secret=$JUNO_CLIENT_SECRET&redirect_uri=${JUNO_REDIRECT_URI}&token_format=JWS"
            val tokenRespText = httpPostForm(EA_TOKEN_URL, tokenFormData, headers = mapOf("User-Agent" to EAAPP_UA))
            val junoAccessToken = JSONObject(tokenRespText).optString("access_token")
            if (junoAccessToken.isEmpty()) {
                return null
            }

            // 4. EADP gRPC Search
            val targetNs = if (platform == "ps4") "ps3" else (if (platform == "xboxone") "xbox" else "cem_ea_id")
            val dsl = "displayName=\"$queryName\""
            val pbPayload = pbBytes(1, pbString(1, dsl)) + pbString(2, targetNs)

            val pbBody = grpcUnary(
                EADP_SEARCH_URL,
                pbPayload,
                headers = mapOf(
                    "authorization" to "Bearer $junoAccessToken"
                )
            )

            val candidates = parseEadpPersonas(pbBody)
            val matched = pickCandidate(candidates, queryName, targetNs)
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
                val displayName = getStr(3).ifEmpty { getStr(4) }
                val namespaceName = getStr(5).ifEmpty { "cem_ea_id" }

                if (personaId.isNotEmpty()) {
                    results.add(
                        mapOf(
                            "personaId" to personaId,
                            "nucleusId" to nucleusId,
                            "displayName" to displayName,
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
            val exactName = if (dispName == qLower) 2 else 0
            return Pair(exactName, nsMatch)
        }

        val best = candidates.maxByOrNull { score(it).first * 10 + score(it).second } ?: candidates[0]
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
        return (h and -1L).toString()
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

    private fun httpPostForm(urlStr: String, formData: String, headers: Map<String, String>): String {
        val reqBuilder = Request.Builder()
            .url(urlStr)
            .post(formData.toRequestBody("application/x-www-form-urlencoded; charset=utf-8".toMediaType()))

        headers.forEach { (k, v) -> reqBuilder.header(k, v) }

        val response = okHttpClient.newCall(reqBuilder.build()).execute()
        return response.body?.string() ?: ""
    }

    private fun grpcUnary(
        urlStr: String,
        payload: ByteArray,
        headers: Map<String, String>
    ): ByteArray {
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
        val rawBytes = response.body?.bytes() ?: return ByteArray(0)
        if (rawBytes.size < 5) {
            return ByteArray(0)
        }

        val isCompressed = (rawBytes[0].toInt() and 1) != 0
        if (isCompressed) {
            return ByteArray(0)
        }

        val msgLen = ((rawBytes[1].toInt() and 0xFF) shl 24) or
                     ((rawBytes[2].toInt() and 0xFF) shl 16) or
                     ((rawBytes[3].toInt() and 0xFF) shl 8) or
                     (rawBytes[4].toInt() and 0xFF)

        if (rawBytes.size < 5 + msgLen) {
            return ByteArray(0)
        }

        return rawBytes.copyOfRange(5, 5 + msgLen)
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
