package com.staros.vr.stream

/**
 * ALVR's status text (English, for its own headset screen), read so Star OS can show it in Arabic.
 * Example: "ALVR v20.14.1\nhostname: 4821.client\nIP: 192.168.1.23\n\nSearching for streamer...".
 */
object AlvrHud {
    enum class Status { SEARCHING, CONNECTED, STARTING, RESTARTING, DISCONNECTED, TIMEOUT, NETWORK, ERROR, OTHER }

    data class Hud(val hostname: String, val ip: String, val status: Status, val detail: String)

    fun parse(text: String): Hud {
        var hostname = ""
        var ip = ""
        val lines = text.lines()
        for (l in lines) {
            if (l.startsWith("hostname:")) hostname = l.removePrefix("hostname:").trim()
            if (l.startsWith("IP:")) ip = l.removePrefix("IP:").trim()
        }
        val blank = lines.indexOfFirst { it.isBlank() }
        val body = if (blank >= 0) lines.drop(blank + 1).joinToString("\n").trim() else ""
        val status = when {
            body.startsWith("Searching for streamer") || body.startsWith("Trying to connect to localhost") -> Status.SEARCHING
            body.startsWith("Successful connection") -> Status.CONNECTED
            body.startsWith("The stream will begin soon") -> Status.STARTING
            body.startsWith("The streamer is restarting") -> Status.RESTARTING
            body.startsWith("The streamer has disconnected") -> Status.DISCONNECTED
            body.startsWith("Connection timeout") -> Status.TIMEOUT
            body.startsWith("Cannot connect to the streamer") -> Status.NETWORK
            body.startsWith("Connection error") -> Status.ERROR
            else -> Status.OTHER
        }
        val detail = when (status) {
            Status.ERROR -> body.lines().drop(1).filterNot { it.startsWith("Check the PC") }.joinToString("\n").trim()
            Status.OTHER -> body
            else -> ""
        }
        return Hud(hostname, ip, status, detail)
    }
}
