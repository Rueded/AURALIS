package com.auralis.app

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * ListenBrainz scrobbling client supporting Now Playing notifications and completed listens.
 */
object ScrobbleManager {
    private const val TAG = "AuralisScrobble"
    private const val ENDPOINT = "https://api.listenbrainz.org/1/submit-listens"
    private const val PREFS = "MusicSyncPrefs"
    const val KEY_ENABLED = "listenbrainz_enabled"
    const val KEY_TOKEN = "listenbrainz_token"

    private val gson = Gson()
    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    fun isConfigured(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_ENABLED, false) && !prefs.getString(KEY_TOKEN, null).isNullOrBlank()
    }

    suspend fun submitNowPlaying(context: Context, song: Song) {
        submit(context, song, listenType = "playing_now", listenedAtSec = null)
    }

    suspend fun submitListen(context: Context, song: Song, listenedAtSec: Long) {
        submit(context, song, listenType = "single", listenedAtSec = listenedAtSec)
    }

    private suspend fun submit(context: Context, song: Song, listenType: String, listenedAtSec: Long?) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_ENABLED, false)) return
        val token = prefs.getString(KEY_TOKEN, "")?.trim().orEmpty()
        if (token.isEmpty()) return

        val trackMeta = linkedMapOf<String, Any>(
            "artist_name" to song.artist,
            "track_name" to song.title
        ).apply {
            if (song.album.isNotBlank() && !song.album.equals("未知专辑", true)) {
                put("release_name", song.album)
            }
            if (song.duration > 0L) {
                put("additional_info", mapOf(
                    "duration_ms" to song.duration,
                    "media_player" to "AURALIS",
                    "media_player_version" to BuildConfig.VERSION_NAME
                ))
            }
        }
        val payloadEntry = linkedMapOf<String, Any>("track_metadata" to trackMeta).apply {
            if (listenedAtSec != null) put("listened_at", listenedAtSec)
        }
        val bodyMap = mapOf(
            "listen_type" to listenType,
            "payload" to listOf(payloadEntry)
        )

        withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder()
                    .url(ENDPOINT)
                    .header("Authorization", "Token $token")
                    .post(gson.toJson(bodyMap).toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        Log.w(TAG, "ListenBrainz $listenType HTTP ${resp.code}")
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "ListenBrainz $listenType error: ${e.message}")
            }
        }
    }
}
