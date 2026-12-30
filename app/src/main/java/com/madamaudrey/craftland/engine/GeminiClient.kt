package com.madamaudrey.craftland.engine

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

object GeminiClient {
    fun generate3DVoxels(apiKey: String, model: String, prompt: String, scale: Float): List<VoxelBlock> {
        require(apiKey.isNotBlank()) { "Please enter your Gemini API Key in Settings first." }
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 30_000
            readTimeout = 180_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("x-goog-api-key", apiKey.trim())
        }

        val sysPrompt = """
            You are a 3D voxel sculptor for Free Fire Craftland.
            Return ONLY valid JSON with this exact format:
            {"palette":{"a":"#FF5500"},"boxes":[[x,y,z,w,h,d,"a"]]}
            Coordinates: x in -12..12, y in 0..24 (y=0 is ground), z in -12..12.
            Build a rich, full 360-degree 3D model for: $prompt
        """.trimIndent()

        val body = JSONObject().apply {
            put("contents", JSONArray().put(
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sysPrompt)))
            ))
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.35)
                put("maxOutputTokens", 8192)
            })
        }

        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val respText = BufferedReader(InputStreamReader(stream)).use { it.readText() }
        if (code !in 200..299) {
            error("Gemini API error ($code): ${respText.take(250)}")
        }

        val root = JSONObject(respText)
        val rawText = root.getJSONArray("candidates")
            .getJSONObject(0)
            .getJSONObject("content")
            .getJSONArray("parts")
            .getJSONObject(0)
            .getString("text")

        val jsonStart = rawText.indexOf('{')
        val jsonEnd = rawText.lastIndexOf('}')
        val cleanJson = if (jsonStart >= 0 && jsonEnd > jsonStart) rawText.substring(jsonStart, jsonEnd + 1) else rawText
        val parsed = JSONObject(cleanJson)
        val paletteObj = parsed.optJSONObject("palette") ?: JSONObject()
        val boxesArr = parsed.optJSONArray("boxes") ?: JSONArray()

        val out = mutableListOf<VoxelBlock>()
        for (i in 0 until boxesArr.length()) {
            val arr = boxesArr.optJSONArray(i) ?: continue
            if (arr.length() < 7) continue
            val x = arr.optDouble(0, 0.0).toFloat() * scale
            val y = arr.optDouble(1, 0.0).toFloat().coerceAtLeast(0f) * scale
            val z = arr.optDouble(2, 0.0).toFloat() * scale
            val w = arr.optDouble(3, 1.0).toFloat().coerceAtLeast(1f) * scale
            val h = arr.optDouble(4, 1.0).toFloat().coerceAtLeast(1f) * scale
            val d = arr.optDouble(5, 1.0).toFloat().coerceAtLeast(1f) * scale
            val key = arr.optString(6, "#CCCCCC")
            val hex = if (key.startsWith("#")) key else paletteObj.optString(key, "#CCCCCC")
            val rgb = parseHex(hex)
            out.add(VoxelBlock(x, y, z, w, h, d, rgb.first, rgb.second, rgb.third))
        }
        return out
    }

    private fun parseHex(hex: String): Triple<Int, Int, Int> {
        val c = hex.removePrefix("#").trim()
        return if (c.length == 6) {
            Triple(c.substring(0, 2).toInt(16), c.substring(2, 4).toInt(16), c.substring(4, 6).toInt(16))
        } else {
            Triple(200, 200, 200)
        }
    }
}
