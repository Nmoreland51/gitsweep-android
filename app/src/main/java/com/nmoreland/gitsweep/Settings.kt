package com.nmoreland.gitsweep

import android.content.Context

/** Stored in the app's private storage on the phone. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("gitsweep", Context.MODE_PRIVATE)

    var githubToken: String
        get() = prefs.getString("github_token", "").orEmpty()
        set(v) = prefs.edit().putString("github_token", v.trim()).apply()

    var anthropicKey: String
        get() = prefs.getString("anthropic_key", "").orEmpty()
        set(v) = prefs.edit().putString("anthropic_key", v.trim()).apply()

    var claudeModel: String
        get() = prefs.getString("claude_model", DEFAULT_MODEL).orEmpty().ifBlank { DEFAULT_MODEL }
        set(v) = prefs.edit().putString("claude_model", v.trim()).apply()

    /** Optional stop per result type; 0 = no limit (the default: fetch everything). */
    var maxPerScope: Int
        get() = prefs.getInt("max_per_scope_v2", 0)
        set(v) = prefs.edit().putInt("max_per_scope_v2", v.coerceAtLeast(0)).apply()

    var useClaude: Boolean
        get() = prefs.getBoolean("use_claude", true)
        set(v) = prefs.edit().putBoolean("use_claude", v).apply()

    var scopes: Set<Scope>
        get() = prefs.getStringSet("scopes", null)?.mapNotNull { Scope.parse(it) }?.toSet()
            ?: Scope.entries.toSet()
        set(v) = prefs.edit().putStringSet("scopes", v.map { it.name }.toSet()).apply()

    companion object {
        const val DEFAULT_MODEL = "claude-sonnet-5-5"
    }
}
