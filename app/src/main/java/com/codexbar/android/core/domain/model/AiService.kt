package com.codexbar.android.core.domain.model

/**
 * Services the phone can query on its own.
 *
 * [id] is the provider id used by upstream CodexBar, so readings from the phone and from a desktop
 * snapshot share one key space. The enum *names* prefix keys in the credential store: never rename one.
 */
enum class AiService(
    val id: String,
    val displayName: String,
    val accentColor: Long,
    val login: LoginKind,
    private val keyPage: String? = null,
    /** Keys belong to a region, and each region has a console of its own. */
    private val chinaKeyPage: String? = null,
    /** Key prefix shown as the text field placeholder. */
    val keyHint: String? = null,
    /** Hosts a key can belong to. A key must never be sent to a region it was not entered for. */
    val regions: List<Region> = emptyList()
) {
    CLAUDE("claude", "Claude", 0xFFCC7C5E, LoginKind.CLAUDE_OAUTH),
    CODEX("codex", "Codex", 0xFF49A3B0, LoginKind.CODEX_OAUTH),
    GEMINI("gemini", "Gemini", 0xFFAB87EA, LoginKind.GEMINI_OAUTH),
    COPILOT(
        "copilot", "Copilot", 0xFFA855F7, LoginKind.API_KEY,
        keyHint = "gho_…"
    ),
    OPENROUTER(
        "openrouter", "OpenRouter", 0xFF6467F2, LoginKind.API_KEY,
        keyPage = "https://openrouter.ai/settings/keys", keyHint = "sk-or-v1-…"
    ),
    ZAI(
        "zai", "z.ai", 0xFFE85A6A, LoginKind.API_KEY,
        keyPage = "https://z.ai/manage-apikey/apikey-list",
        chinaKeyPage = "https://bigmodel.cn/usercenter/proj-mgmt/apikeys",
        regions = listOf(Region.GLOBAL, Region.CHINA)
    ),
    KIMI(
        "kimi", "Kimi Code", 0xFFFE603C, LoginKind.API_KEY,
        keyPage = "https://www.kimi.ai/code/console",
        chinaKeyPage = "https://www.kimi.com/code/console",
        regions = listOf(Region.GLOBAL, Region.CHINA)
    ),
    MINIMAX(
        "minimax", "MiniMax", 0xFFFE603C, LoginKind.API_KEY,
        keyPage = "https://platform.minimax.io/user-center/payment/coding-plan",
        chinaKeyPage = "https://platform.minimax.cn/console/usage", keyHint = "sk-cp-…",
        regions = listOf(Region.GLOBAL, Region.CHINA)
    ),
    OPENCODE_GO(
        "opencodego", "OpenCode Go", 0xFF3B82F6, LoginKind.API_KEY,
        keyPage = "https://opencode.ai/auth"
    ),
    OLLAMA(
        "ollama", "Ollama Cloud", 0xFF888888, LoginKind.API_KEY,
        keyPage = "https://ollama.com/settings/keys"
    ),
    SYNTHETIC(
        "synthetic", "Synthetic", 0xFF7A7A85, LoginKind.API_KEY,
        keyPage = "https://dev.synthetic.new/docs/api/getting-started", keyHint = "syn_…"
    ),
    ELEVENLABS(
        "elevenlabs", "ElevenLabs", 0xFF8C8C80, LoginKind.API_KEY,
        keyPage = "https://elevenlabs.io/app/settings/api-keys", keyHint = "sk_…"
    ),
    DEEPSEEK(
        "deepseek", "DeepSeek", 0xFF4D6BFE, LoginKind.API_KEY,
        keyPage = "https://platform.deepseek.com/api_keys", keyHint = "sk-…"
    ),
    MOONSHOT(
        "moonshot", "Moonshot", 0xFF205DEB, LoginKind.API_KEY,
        keyPage = "https://platform.moonshot.ai/console/account",
        chinaKeyPage = "https://platform.kimi.com/console/account", keyHint = "sk-…",
        regions = listOf(Region.GLOBAL, Region.CHINA)
    ),
    POE(
        "poe", "Poe", 0xFF5D5CDE, LoginKind.API_KEY,
        keyPage = "https://poe.com/api/keys"
    ),
    VENICE(
        "venice", "Venice", 0xFF3C8FDD, LoginKind.API_KEY,
        keyPage = "https://venice.ai/settings/api"
    );

    /** Page where the user creates or manages the key. */
    fun keyPageUrl(region: Region?): String? = if (region == Region.CHINA) chinaKeyPage else keyPage
}

enum class LoginKind { CLAUDE_OAUTH, CODEX_OAUTH, GEMINI_OAUTH, API_KEY }

enum class Region { GLOBAL, CHINA }
