package com.example.myapplication

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class UserSession(
    val remid: String,
    val sid: String,
    val updatedAt: Long = System.currentTimeMillis(),
    val junoAccessToken: String? = null,
    val junoRefreshToken: String? = null,
    val junoExpiresAt: Long = 0L,
    val glacierAccessToken: String? = null,
    val glacierRefreshToken: String? = null,
    val glacierExpiresAt: Long = 0L,
    val isExpired: Boolean = false
)

object SessionManager {

    private const val SESSION_FILE_NAME = "user_session.json"
    private const val ACCOUNT_DATA_FILE_NAME = "user_account_data.json"

    private val _sessionExpiredFlow = MutableStateFlow(false)
    val sessionExpiredFlow: StateFlow<Boolean> = _sessionExpiredFlow.asStateFlow()

    @Volatile
    private var hasValidatedOnStartup = false

    private fun getSessionFile(context: Context): File {
        return File(context.filesDir, SESSION_FILE_NAME)
    }

    private fun getAccountDataFile(context: Context): File {
        return File(context.filesDir, ACCOUNT_DATA_FILE_NAME)
    }

    @Synchronized
    private fun writeSession(context: Context, session: UserSession) {
        val json = JSONObject().apply {
            put("remid", session.remid)
            put("sid", session.sid)
            put("updatedAt", session.updatedAt)
            put("junoAccessToken", session.junoAccessToken ?: "")
            put("junoRefreshToken", session.junoRefreshToken ?: "")
            put("junoExpiresAt", session.junoExpiresAt)
            put("glacierAccessToken", session.glacierAccessToken ?: "")
            put("glacierRefreshToken", session.glacierRefreshToken ?: "")
            put("glacierExpiresAt", session.glacierExpiresAt)
            put("isExpired", session.isExpired)
        }
        getSessionFile(context).writeText(json.toString())
        _sessionExpiredFlow.value = session.isExpired
    }

    @Synchronized
    fun saveSession(context: Context, remid: String, sid: String) {
        val fresh = UserSession(
            remid = remid.trim(),
            sid = sid.trim(),
            updatedAt = System.currentTimeMillis(),
            isExpired = false
        )
        writeSession(context, fresh)
        hasValidatedOnStartup = true
    }

    @Synchronized
    fun updateCookies(context: Context, newRemid: String?, newSid: String?) {
        val current = getSession(context) ?: return
        val updatedRemid = newRemid?.trim()?.takeIf { it.isNotEmpty() } ?: current.remid
        val updatedSid = newSid?.trim()?.takeIf { it.isNotEmpty() } ?: current.sid
        if (updatedRemid == current.remid && updatedSid == current.sid) return
        writeSession(
            context,
            current.copy(
                remid = updatedRemid,
                sid = updatedSid,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    @Synchronized
    fun saveJunoTokens(
        context: Context,
        accessToken: String,
        refreshToken: String?,
        expiresAt: Long
    ) {
        val current = getSession(context) ?: return
        writeSession(
            context,
            current.copy(
                junoAccessToken = accessToken,
                junoRefreshToken = refreshToken?.takeIf { it.isNotEmpty() } ?: current.junoRefreshToken,
                junoExpiresAt = expiresAt,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    @Synchronized
    fun saveGlacierTokens(
        context: Context,
        accessToken: String,
        refreshToken: String?,
        expiresAt: Long
    ) {
        val current = getSession(context) ?: return
        writeSession(
            context,
            current.copy(
                glacierAccessToken = accessToken,
                glacierRefreshToken = refreshToken?.takeIf { it.isNotEmpty() } ?: current.glacierRefreshToken,
                glacierExpiresAt = expiresAt,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    @Synchronized
    fun setSessionExpired(context: Context, expired: Boolean) {
        _sessionExpiredFlow.value = expired
        val current = getSession(context) ?: return
        if (current.isExpired != expired) {
            writeSession(context, current.copy(isExpired = expired))
        }
    }

    fun shouldValidateOnStartup(): Boolean = !hasValidatedOnStartup

    fun markStartupValidated() {
        hasValidatedOnStartup = true
    }

    @Synchronized
    fun getSession(context: Context): UserSession? {
        val file = getSessionFile(context)
        if (!file.exists()) {
            _sessionExpiredFlow.value = false
            return null
        }
        return try {
            val content = file.readText()
            val json = JSONObject(content)
            val remid = json.optString("remid", "").trim()
            val sid = json.optString("sid", "").trim()
            val updatedAt = json.optLong("updatedAt", 0L)
            val junoAccess = json.optString("junoAccessToken", "").ifEmpty { null }
            val junoRefresh = json.optString("junoRefreshToken", "").ifEmpty { null }
            val junoExp = json.optLong("junoExpiresAt", 0L)
            val glacierAccess = json.optString("glacierAccessToken", "").ifEmpty { null }
            val glacierRefresh = json.optString("glacierRefreshToken", "").ifEmpty { null }
            val glacierExp = json.optLong("glacierExpiresAt", 0L)
            val isExpired = json.optBoolean("isExpired", false)
            if (remid.isNotEmpty() || sid.isNotEmpty()) {
                _sessionExpiredFlow.value = isExpired
                UserSession(
                    remid = remid,
                    sid = sid,
                    updatedAt = updatedAt,
                    junoAccessToken = junoAccess,
                    junoRefreshToken = junoRefresh,
                    junoExpiresAt = junoExp,
                    glacierAccessToken = glacierAccess,
                    glacierRefreshToken = glacierRefresh,
                    glacierExpiresAt = glacierExp,
                    isExpired = isExpired
                )
            } else {
                _sessionExpiredFlow.value = false
                null
            }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    fun isLoggedIn(context: Context): Boolean {
        return getSession(context) != null
    }

    fun saveAccountData(context: Context, data: UserAccountData) {
        try {
            val profileObj = JSONObject().apply {
                put("displayName", data.profile.displayName)
                put("personaId", data.profile.personaId)
                put("nucleusId", data.profile.nucleusId ?: 0L)
                put("avatarUrl", data.profile.avatarUrl)
            }

            val platformGamesObj = JSONObject()
            data.platformGames.forEach { (platform, games) ->
                val gamesArr = JSONArray()
                for (g in games) {
                    val gObj = JSONObject().apply {
                        put("gameKey", g.gameKey)
                        put("gameTitle", g.gameTitle)
                        put("isOwned", g.isOwned)
                        put("rank", g.rank)
                        put("timePlayedHours", g.timePlayedHours)
                        put("kills", g.kills)
                        put("kd", g.kd)
                        put("kpm", g.kpm)
                        put("roundsPlayed", g.roundsPlayed)
                    }
                    gamesArr.put(gObj)
                }
                platformGamesObj.put(platform, gamesArr)
            }

            val mainObj = JSONObject().apply {
                put("profile", profileObj)
                put("platformGames", platformGamesObj)
                put("updatedAt", System.currentTimeMillis())
            }

            getAccountDataFile(context).writeText(mainObj.toString())
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun getCachedAccountData(context: Context): UserAccountData? {
        val file = getAccountDataFile(context)
        if (!file.exists()) return null
        return try {
            val content = file.readText()
            val mainObj = JSONObject(content)

            val profileObj = mainObj.getJSONObject("profile")
            val displayName = profileObj.optString("displayName", "")
            val personaId = profileObj.optLong("personaId", 0L)
            val nId = profileObj.optLong("nucleusId", 0L)
            val nucleusId = if (nId > 0) nId else null
            val avatarUrl = profileObj.optString("avatarUrl", "")

            val profile = UserProfile(displayName, personaId, nucleusId, avatarUrl)

            val platformGamesMap = mutableMapOf<String, List<GameStats>>()
            val platformGamesObj = mainObj.optJSONObject("platformGames")

            if (platformGamesObj != null) {
                val keys = platformGamesObj.keys()
                while (keys.hasNext()) {
                    val platform = keys.next()
                    val gamesArr = platformGamesObj.getJSONArray(platform)
                    val gamesList = mutableListOf<GameStats>()

                    for (i in 0 until gamesArr.length()) {
                        val gObj = gamesArr.getJSONObject(i)
                        gamesList.add(
                            GameStats(
                                gameKey = gObj.optString("gameKey", ""),
                                gameTitle = gObj.optString("gameTitle", ""),
                                isOwned = gObj.optBoolean("isOwned", false),
                                rank = gObj.optInt("rank", 0),
                                timePlayedHours = gObj.optInt("timePlayedHours", 0),
                                kills = gObj.optInt("kills", 0),
                                kd = gObj.optString("kd", "0.00"),
                                kpm = gObj.optString("kpm", "0.00"),
                                roundsPlayed = gObj.optInt("roundsPlayed", 0)
                            )
                        )
                    }
                    platformGamesMap[platform] = gamesList
                }
            }

            UserAccountData(profile, platformGamesMap)
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    @Synchronized
    fun clearSession(context: Context) {
        val sessionFile = getSessionFile(context)
        if (sessionFile.exists()) {
            sessionFile.delete()
        }
        val accountDataFile = getAccountDataFile(context)
        if (accountDataFile.exists()) {
            accountDataFile.delete()
        }
        _sessionExpiredFlow.value = false
        hasValidatedOnStartup = false
    }
}
