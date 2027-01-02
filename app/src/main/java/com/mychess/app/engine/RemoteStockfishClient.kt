package com.mychess.app.engine

import com.mychess.app.model.AnalysisResult
import com.mychess.app.model.ChessMove
import com.mychess.app.model.PvLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URI

/**
 * HTTP client that sends a FEN position straight to the standalone Stockfish 19
 * web engine server (`web-engine/server.js`) and parses the best move JSON response.
 */
class RemoteStockfishClient {

    data class HealthStatus(
        val ok: Boolean,
        val engineName: String,
        val message: String
    )

    suspend fun checkHealth(baseUrl: String): HealthStatus = withContext(Dispatchers.IO) {
        val clean = normalizeUrl(baseUrl)
        if (clean.isBlank()) {
            return@withContext HealthStatus(false, "Stockfish 19", "Chưa nhập URL Web Engine.")
        }
        var conn: HttpURLConnection? = null
        try {
            val url = URI.create("$clean/health").toURL()
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5000
                readTimeout = 5000
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use(BufferedReader::readText).orEmpty()
            if (code !in 200..299) {
                return@withContext HealthStatus(false, "Stockfish 19", "Server trả về HTTP $code")
            }
            val json = JSONObject(body)
            val ok = json.optBoolean("ok", false)
            val engine = json.optString("engine", "Stockfish 19")
            val msg = if (ok) "Đã kết nối Web Engine: $engine" else "Server online nhưng chưa cài binary Stockfish 19"
            HealthStatus(ok, engine, msg)
        } catch (e: Exception) {
            HealthStatus(false, "Stockfish 19", "Không kết nối được: ${e.message ?: "lỗi mạng"}")
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun analyze(
        baseUrl: String,
        fen: String,
        depth: Int = 16,
        moveTimeMs: Int = 1500,
        multiPv: Int = 2
    ): Result<AnalysisResult> = withContext(Dispatchers.IO) {
        val clean = normalizeUrl(baseUrl)
        if (clean.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Chưa cấu hình URL Web Engine."))
        }

        var conn: HttpURLConnection? = null
        try {
            val url = URI.create("$clean/analyze").toURL()
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 6000
                readTimeout = (moveTimeMs + 10000).coerceIn(10000, 30000)
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
            }

            val payload = JSONObject().apply {
                put("fen", fen)
                put("depth", depth)
                put("movetime", moveTimeMs)
                put("multiPv", multiPv)
            }

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(payload.toString())
                writer.flush()
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use(BufferedReader::readText).orEmpty()

            if (code !in 200..299) {
                val errMsg = try {
                    JSONObject(body).optString("error", "HTTP $code")
                } catch (_: Exception) {
                    "HTTP $code"
                }
                return@withContext Result.failure(IllegalStateException(errMsg))
            }

            val json = JSONObject(body)
            val engineName = json.optString("engineName", "Stockfish 19")
            val bestMove = ChessMove.parseUci(json.optString("bestMove", ""))
            val ponderMove = ChessMove.parseUci(json.optString("ponder", ""))
            val scoreText = json.optString("scoreText", "0.00")
            val scoreCp = if (json.isNull("scoreCp")) null else json.optInt("scoreCp")
            val mateIn = if (json.isNull("mateIn")) null else json.optInt("mateIn")
            val resDepth = json.optInt("depth", 0)
            val nodes = json.optLong("nodes", 0L)
            val nps = json.optLong("nps", 0L)
            val pvText = json.optString("pv", "")

            val lines = parseLines(json.optJSONArray("lines"))

            Result.success(
                AnalysisResult(
                    fen = fen,
                    engineName = engineName,
                    bestMove = bestMove,
                    ponderMove = ponderMove,
                    scoreText = scoreText,
                    scoreCp = scoreCp,
                    mateIn = mateIn,
                    depth = resDepth,
                    nodes = nodes,
                    nps = nps,
                    pvText = pvText,
                    lines = lines,
                    isFinal = true
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    private fun parseLines(arr: JSONArray?): List<PvLine> {
        if (arr == null) return emptyList()
        val list = ArrayList<PvLine>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val movesArr = obj.optJSONArray("moves")
            val moves = mutableListOf<String>()
            if (movesArr != null) {
                for (j in 0 until movesArr.length()) {
                    movesArr.optString(j)?.takeIf { it.isNotBlank() }?.let(moves::add)
                }
            }
            list.add(
                PvLine(
                    multiPvIndex = obj.optInt("multiPvIndex", i + 1),
                    depth = obj.optInt("depth", 0),
                    scoreCp = if (obj.isNull("scoreCp")) null else obj.optInt("scoreCp"),
                    mateIn = if (obj.isNull("mateIn")) null else obj.optInt("mateIn"),
                    nodes = obj.optLong("nodes", 0L),
                    nps = obj.optLong("nps", 0L),
                    moves = moves
                )
            )
        }
        return list
    }

    private fun normalizeUrl(raw: String): String = raw.trim().trimEnd('/')
}
