package com.codexbar.android.ui.format

import androidx.annotation.DrawableRes
import com.codexbar.android.R

private val ICONS = mapOf(
    "abacus" to R.drawable.ic_provider_abacus,
    "alibaba" to R.drawable.ic_provider_alibaba,
    "amp" to R.drawable.ic_provider_amp,
    "antigravity" to R.drawable.ic_provider_antigravity,
    "augment" to R.drawable.ic_provider_augment,
    "bedrock" to R.drawable.ic_provider_bedrock,
    "chutes" to R.drawable.ic_provider_chutes,
    "claude" to R.drawable.ic_provider_claude,
    "codebuff" to R.drawable.ic_provider_codebuff,
    "codex" to R.drawable.ic_provider_codex,
    "copilot" to R.drawable.ic_provider_copilot,
    "cursor" to R.drawable.ic_provider_cursor,
    "deepseek" to R.drawable.ic_provider_deepseek,
    "devin" to R.drawable.ic_provider_devin,
    "elevenlabs" to R.drawable.ic_provider_elevenlabs,
    "factory" to R.drawable.ic_provider_factory,
    "fireworks" to R.drawable.ic_provider_fireworks,
    "gemini" to R.drawable.ic_provider_gemini,
    "grok" to R.drawable.ic_provider_grok,
    "groq" to R.drawable.ic_provider_groq,
    "huggingface" to R.drawable.ic_provider_huggingface,
    "jetbrains" to R.drawable.ic_provider_jetbrains,
    "kilo" to R.drawable.ic_provider_kilo,
    "kimi" to R.drawable.ic_provider_kimi,
    "kiro" to R.drawable.ic_provider_kiro,
    "manus" to R.drawable.ic_provider_manus,
    "minimax" to R.drawable.ic_provider_minimax,
    "mistral" to R.drawable.ic_provider_mistral,
    "moonshot" to R.drawable.ic_provider_kimi,
    "ollama" to R.drawable.ic_provider_ollama,
    "opencode" to R.drawable.ic_provider_opencode,
    "opencodego" to R.drawable.ic_provider_opencodego,
    "openrouter" to R.drawable.ic_provider_openrouter,
    "perplexity" to R.drawable.ic_provider_perplexity,
    "poe" to R.drawable.ic_provider_poe,
    "qwencloud" to R.drawable.ic_provider_qwencloud,
    "synthetic" to R.drawable.ic_provider_synthetic,
    "t3chat" to R.drawable.ic_provider_t3chat,
    "venice" to R.drawable.ic_provider_venice,
    "vercel" to R.drawable.ic_provider_vercel,
    "vertexai" to R.drawable.ic_provider_vertexai,
    "warp" to R.drawable.ic_provider_warp,
    "windsurf" to R.drawable.ic_provider_windsurf,
    "xai" to R.drawable.ic_provider_xai,
    "zai" to R.drawable.ic_provider_zai,
    "zed" to R.drawable.ic_provider_zed
)

/** A computer can report services this app has never heard of; those get the app's own gauge icon. */
@DrawableRes
fun providerIcon(id: String): Int = ICONS[id] ?: R.drawable.ic_quota
