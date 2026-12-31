package com.example.chessreader

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter

class StockfishEngine(private val binaryFile: File) {
    private var process: Process? = null
    private var writer: BufferedWriter? = null
    private var reader: BufferedReader? = null

    fun start() {
        if (!binaryFile.exists()) return
        binaryFile.setExecutable(true)
        process = ProcessBuilder(binaryFile.absolutePath).start()
        writer = BufferedWriter(OutputStreamWriter(process!!.outputStream))
        reader = BufferedReader(InputStreamReader(process!!.inputStream))
        sendCommand("uci")
        sendCommand("isready")
    }

    fun getBestMove(fen: String, depth: Int = 12): String? {
        val w = writer ?: return null
        val r = reader ?: return null
        w.write("position fen $fen\n")
        w.write("go depth $depth\n")
        w.flush()
        var line: String?
        while (r.readLine().also { line = it } != null) {
            if (line!!.startsWith("bestmove ")) {
                return line!!.split(" ").getOrNull(1)
            }
        }
        return null
    }

    private fun sendCommand(cmd: String) {
        writer?.apply {
            write("$cmd\n")
            flush()
        }
    }

    fun stop() {
        sendCommand("quit")
        writer?.close()
        reader?.close()
        process?.destroy()
    }
}
