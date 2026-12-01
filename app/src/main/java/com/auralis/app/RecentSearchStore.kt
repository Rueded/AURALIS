package com.auralis.app

import android.content.Context
import org.json.JSONArray

/**
 * Lightweight persisted history for recent Home library searches (max 8 entries).
 */
object RecentSearchStore {
    private const val PREFS = "MusicSyncPrefs"
    private const val KEY = "recent_searches_json"
    private const val MAX_ITEMS = 8

    fun load(context: Context): List<String> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun add(context: Context, query: String): List<String> {
        val trimmed = query.trim()
        if (trimmed.length < 2) return load(context)
        val current = load(context).filterNot { it.equals(trimmed, ignoreCase = true) }.toMutableList()
        current.add(0, trimmed)
        val capped = current.take(MAX_ITEMS)
        save(context, capped)
        return capped
    }

    fun remove(context: Context, query: String): List<String> {
        val next = load(context).filterNot { it.equals(query, ignoreCase = true) }
        save(context, next)
        return next
    }

    fun clear(context: Context): List<String> {
        save(context, emptyList())
        return emptyList()
    }

    private fun save(context: Context, list: List<String>) {
        val arr = JSONArray().apply { list.forEach { put(it) } }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }
}
