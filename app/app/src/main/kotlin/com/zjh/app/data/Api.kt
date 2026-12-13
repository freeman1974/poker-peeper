package com.zjh.app.data

import org.json.JSONArray
import org.json.JSONObject
import zjh.model.RuleConfig
import java.net.HttpURLConnection
import java.net.URL

data class CardDto(val rank: Int, val suit: String, val label: String)

data class PlayerDto(
    val id: Int,
    val seat: Int,
    val name: String,
    val cards: List<CardDto>,
    val chips: Int,
    val folded: Boolean,
)

data class HandDto(val category: String, val name: String, val special235: Boolean)

data class AdviceDto(
    val action: String,
    val actionCN: String,
    val confidence: Double,
    val winRate: Double,
    val potOdds: Double,
    val evCall: Double,
    val raiseSuggested: Boolean,
    val reason: String,
)

data class StateDto(
    val heroSeat: Int,
    val players: List<PlayerDto>,
    val pot: Int,
    val currentBet: Int,
    val round: Int,
    val phase: String,
    val winners: List<Int>,
    val message: String,
    val callAmount: Int,
    val heroHand: HandDto,
)

/** Thin HTTP client for the Go backend (no third-party networking deps). */
object Api {
    data class VersionPolicy(val minimumVersion: String, val minimumVersionCode: Int, val downloadUrl: String)
    data class AccountSession(val token: String?, val username: String, val mustChangePassword: Boolean)
    class AuthError(val status: Int, val detail: String?) : java.io.IOException()

    fun login(username: String, password: String): AccountSession = parseAccount(
        authRequest("login", "POST", body = JSONObject().put("username", username).put("password", password)),
        requireToken = true,
    )

    fun session(token: String): AccountSession = parseAccount(authRequest("session", "GET", token))

    fun changePassword(token: String, newPassword: String): AccountSession = parseAccount(
        authRequest("password", "POST", token, JSONObject().put("newPassword", newPassword)),
        requireToken = true,
    )

    fun logout(token: String) {
        authRequest("logout", "POST", token)
    }

    fun playStart(token: String, game: String) = play(token, "start", game)
    fun playEnd(token: String, game: String) = play(token, "end", game)

    private fun play(token: String, action: String, game: String) {
        val body = JSONObject().put("game", game).toString().toByteArray(Charsets.UTF_8)
        request("POST", "${BackendConfig.BASE_URL}/api/v1/play/$action", body, "application/json; charset=utf-8", token, auth = true)
    }

    private fun authRequest(path: String, method: String, token: String? = null, body: JSONObject? = null) = request(
        method, "${BackendConfig.BASE_URL}/api/v1/auth/$path", body?.toString()?.toByteArray(Charsets.UTF_8),
        "application/json; charset=utf-8", token, auth = true,
    )

    private fun parseAccount(text: String, requireToken: Boolean = false): AccountSession {
        val data = JSONObject(text)
        val token = if (data.isNull("token")) null else (data.get("token") as String).also { require(it.isNotBlank()) }
        require(!requireToken || token != null)
        return AccountSession(token, data.getString("username"), data.getBoolean("mustChangePassword"))
    }

    fun versionPolicy(): VersionPolicy {
        val data = JSONObject(get("${BackendConfig.BASE_URL}/api/v1/app/version"))
        val code = data.getInt("minimumVersionCode")
        require(code >= 0)
        return VersionPolicy(data.getString("minimumVersion"), code, data.optString("downloadUrl"))
    }

    fun createGame(baseUrl: String, config: RuleConfig, heroSeat: Int): Pair<String, StateDto> {
        val body = JSONObject().apply {
            put("playerCount", config.playerCount)
            put("heroSeat", heroSeat)
            put("ante", config.ante)
            put("initialChips", config.initialChips)
            put("special235BeatsLeopard", config.special235BeatsLeopard)
            put("flushBeatsStraight", config.flushBeatsStraight)
            put("a23IsLowestStraight", config.a23IsLowestStraight)
        }
        val root = JSONObject(post("$baseUrl/api/v1/games", body.toString()))
        return root.getString("gameId") to parseState(root.getJSONObject("state"))
    }

    fun advice(baseUrl: String, gameId: String): AdviceDto {
        val root = JSONObject(get("$baseUrl/api/v1/games/$gameId/advice"))
        return parseAdvice(root.getJSONObject("advice"))
    }

    fun state(baseUrl: String, gameId: String): StateDto {
        val root = JSONObject(get("$baseUrl/api/v1/games/$gameId"))
        return parseState(root.getJSONObject("state"))
    }

    fun act(baseUrl: String, gameId: String, action: String): Pair<StateDto, AdviceDto> {
        val body = JSONObject().put("action", action)
        val root = JSONObject(post("$baseUrl/api/v1/games/$gameId/actions", body.toString()))
        return parseState(root.getJSONObject("state")) to parseAdvice(root.getJSONObject("advice"))
    }

    private fun parseState(o: JSONObject): StateDto {
        val playersArr = o.getJSONArray("players")
        val players = ArrayList<PlayerDto>(playersArr.length())
        for (i in 0 until playersArr.length()) {
            val p = playersArr.getJSONObject(i)
            players.add(
                PlayerDto(
                    id = p.getInt("id"),
                    seat = p.getInt("seat"),
                    name = p.getString("name"),
                    cards = parseCards(p.getJSONArray("cards")),
                    chips = p.getInt("chips"),
                    folded = p.getBoolean("folded"),
                )
            )
        }
        val winnersArr = o.optJSONArray("winners") ?: JSONArray()
        val winners = ArrayList<Int>(winnersArr.length())
        for (i in 0 until winnersArr.length()) winners.add(winnersArr.getInt(i))

        val hand = o.getJSONObject("heroHand")
        return StateDto(
            heroSeat = o.getInt("heroSeat"),
            players = players,
            pot = o.getInt("pot"),
            currentBet = o.getInt("currentBet"),
            round = o.getInt("round"),
            phase = o.getString("phase"),
            winners = winners,
            message = o.optString("message"),
            callAmount = o.optInt("callAmount"),
            heroHand = HandDto(
                category = hand.optString("category"),
                name = hand.optString("name"),
                special235 = hand.optBoolean("special235"),
            ),
        )
    }

    private fun parseCards(arr: JSONArray): List<CardDto> {
        val out = ArrayList<CardDto>(arr.length())
        for (i in 0 until arr.length()) {
            val c = arr.getJSONObject(i)
            out.add(CardDto(c.getInt("rank"), c.getString("suit"), c.optString("label")))
        }
        return out
    }

    private fun parseAdvice(o: JSONObject) = AdviceDto(
        action = o.getString("action"),
        actionCN = o.optString("actionCN"),
        confidence = o.optDouble("confidence", 0.0),
        winRate = o.optDouble("winRate", 0.0),
        potOdds = o.optDouble("potOdds", 0.0),
        evCall = o.optDouble("evCall", 0.0),
        raiseSuggested = o.optBoolean("raiseSuggested"),
        reason = o.optString("reason"),
    )

    private fun get(url: String): String =
        request("GET", url, null, "application/json; charset=utf-8")

    private fun post(url: String, body: String): String =
        request("POST", url, body.toByteArray(Charsets.UTF_8), "application/json; charset=utf-8")

    private fun request(
        method: String,
        url: String,
        body: ByteArray?,
        contentType: String,
        token: String? = null,
        auth: Boolean = false,
    ): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 4000
            conn.readTimeout = 30000
            conn.setRequestProperty("Content-Type", contentType)
            if (token != null) conn.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                conn.doOutput = true
                conn.setFixedLengthStreamingMode(body.size)
                conn.outputStream.use { it.write(body) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            if (auth && code !in 200..299) {
                val detail = runCatching {
                    stream?.bufferedReader(Charsets.UTF_8)?.use { JSONObject(it.readText()).getString("error") }
                }.getOrNull()?.takeIf { it.isNotBlank() }
                throw AuthError(code, detail)
            }
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) throw java.io.IOException("HTTP $code")
            return text
        } finally {
            conn.disconnect()
        }
    }
}
