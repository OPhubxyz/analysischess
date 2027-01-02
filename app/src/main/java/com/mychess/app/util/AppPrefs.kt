package com.mychess.app.util

import android.content.Context
import android.content.SharedPreferences
import com.mychess.app.model.BoardRegion

/**
 * Persistent user settings for Mychess.
 */
class AppPrefs(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("mychess_prefs", Context.MODE_PRIVATE)

    var depth: Int
        get() = prefs.getInt(KEY_DEPTH, 16).coerceIn(8, 24)
        set(value) = prefs.edit().putInt(KEY_DEPTH, value.coerceIn(8, 24)).apply()

    var moveTimeMs: Int
        get() = prefs.getInt(KEY_MOVETIME_MS, 1500).coerceIn(300, 10000)
        set(value) = prefs.edit().putInt(KEY_MOVETIME_MS, value.coerceIn(300, 10000)).apply()

    var multiPv: Int
        get() = prefs.getInt(KEY_MULTIPV, 2).coerceIn(1, 3)
        set(value) = prefs.edit().putInt(KEY_MULTIPV, value.coerceIn(1, 3)).apply()

    var threads: Int
        get() = prefs.getInt(KEY_THREADS, 2).coerceIn(1, 4)
        set(value) = prefs.edit().putInt(KEY_THREADS, value.coerceIn(1, 4)).apply()

    var hashMb: Int
        get() = prefs.getInt(KEY_HASH_MB, 64).coerceIn(16, 256)
        set(value) = prefs.edit().putInt(KEY_HASH_MB, value.coerceIn(16, 256)).apply()

    var isFlipped: Boolean
        get() = prefs.getBoolean(KEY_FLIPPED, false)
        set(value) = prefs.edit().putBoolean(KEY_FLIPPED, value).apply()

    var whiteToMove: Boolean
        get() = prefs.getBoolean(KEY_WHITE_TO_MOVE, true)
        set(value) = prefs.edit().putBoolean(KEY_WHITE_TO_MOVE, value).apply()

    var autoAnalyze: Boolean
        get() = prefs.getBoolean(KEY_AUTO_ANALYZE, false)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_ANALYZE, value).apply()

    var showArrows: Boolean
        get() = prefs.getBoolean(KEY_SHOW_ARROWS, true)
        set(value) = prefs.edit().putBoolean(KEY_SHOW_ARROWS, value).apply()

    var useAutoDetect: Boolean
        get() = prefs.getBoolean(KEY_USE_AUTO_DETECT, true)
        set(value) = prefs.edit().putBoolean(KEY_USE_AUTO_DETECT, value).apply()

    var useRemoteEngine: Boolean
        get() = prefs.getBoolean(KEY_USE_REMOTE_ENGINE, true)
        set(value) = prefs.edit().putBoolean(KEY_USE_REMOTE_ENGINE, value).apply()

    var serverUrl: String
        get() = prefs.getString(KEY_SERVER_URL, DEFAULT_SERVER_URL) ?: DEFAULT_SERVER_URL
        set(value) = prefs.edit().putString(KEY_SERVER_URL, value.trim().trimEnd('/')).apply()

    fun saveBoardRegion(region: BoardRegion) {
        prefs.edit()
            .putFloat(KEY_BOARD_LEFT, region.left)
            .putFloat(KEY_BOARD_TOP, region.top)
            .putFloat(KEY_BOARD_SIZE, region.size)
            .apply()
    }

    fun loadBoardRegion(): BoardRegion? {
        if (!prefs.contains(KEY_BOARD_SIZE)) return null
        val size = prefs.getFloat(KEY_BOARD_SIZE, 0f)
        if (size < 100f) return null
        return BoardRegion(
            left = prefs.getFloat(KEY_BOARD_LEFT, 0f),
            top = prefs.getFloat(KEY_BOARD_TOP, 0f),
            size = size
        )
    }

    companion object {
        const val DEFAULT_SERVER_URL = "http://192.168.1.100:3000"

        private const val KEY_DEPTH = "depth"
        private const val KEY_MOVETIME_MS = "movetime_ms"
        private const val KEY_MULTIPV = "multipv"
        private const val KEY_THREADS = "threads"
        private const val KEY_HASH_MB = "hash_mb"
        private const val KEY_FLIPPED = "is_flipped"
        private const val KEY_WHITE_TO_MOVE = "white_to_move"
        private const val KEY_AUTO_ANALYZE = "auto_analyze"
        private const val KEY_SHOW_ARROWS = "show_arrows"
        private const val KEY_USE_AUTO_DETECT = "use_auto_detect"
        private const val KEY_USE_REMOTE_ENGINE = "use_remote_engine"
        private const val KEY_SERVER_URL = "server_url"
        private const val KEY_BOARD_LEFT = "board_left"
        private const val KEY_BOARD_TOP = "board_top"
        private const val KEY_BOARD_SIZE = "board_size"
    }
}
