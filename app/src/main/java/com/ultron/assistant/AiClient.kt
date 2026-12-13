package com.ultron.assistant

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class AiClient {
    fun respond(
        endpoint: String,
        clientToken: String,
        history: List<Pair<String, String>>,
        callback: (Result<String>) -> Unit
    ) {
        Thread {
            val result = runCatching {
                val url = URL(endpoint.trimEnd('/') + "/v1/chat/completions")
                val connection = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 12_000
                    readTimeout = 25_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Authorization", "Bearer $clientToken")
                }
                try {
                    val messages = JSONArray()
                    history.takeLast(12).forEach { (role, content) ->
                        messages.put(JSONObject().put("role", role).put("content", content))
                    }
                    val body = JSONObject().put("messages", messages).toString()
                    connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                    val code = connection.responseCode
                    val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                    val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    if (code !in 200..299) error("AI server returned HTTP $code")
                    val reply = JSONObject(response).getJSONArray("choices")
                        .getJSONObject(0).getJSONObject("message").getString("content").trim()
                    if (reply.isBlank()) error("AI server returned an empty response")
                    reply
                } finally {
                    connection.disconnect()
                }
            }
            callback(result)
        }.start()
    }
}
