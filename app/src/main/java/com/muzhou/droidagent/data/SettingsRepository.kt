package com.muzhou.droidagent.data

import com.muzhou.droidagent.agent.AgentSettings
import com.muzhou.droidagent.agent.AgentMode
import com.muzhou.droidagent.agent.PermissionMode
import com.muzhou.droidagent.agent.ReasoningEffort
import com.muzhou.droidagent.agent.llm.LlmApi
import android.content.Context
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import com.muzhou.droidagent.agent.util.AgentJson
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** 一个模型提供商：名称、接口地址、密钥与可用模型列表。 */
@Serializable
data class ModelProvider(
    val id: String,
    val name: String,
    val baseUrl: String,
    val apiKey: String = "",
    val models: List<String> = emptyList(),
    val enabled: Boolean = true,
    val api: LlmApi = LlmApi.OPENAI_CHAT,
)

/** 当前生效的提供商：优先已启用且被选中且有模型的，其次第一个有模型的已启用项，最后已启用项。 */
fun AppSettings.activeProvider(): ModelProvider? {
    if (providers.isEmpty()) return null
    val enabled = providers.filter { it.enabled }
    return enabled.firstOrNull { it.id == activeProviderId && it.models.isNotEmpty() }
        ?: enabled.firstOrNull { it.models.isNotEmpty() }
        ?: enabled.firstOrNull { it.id == activeProviderId }
        ?: enabled.firstOrNull()
}

/** 当前模型始终属于当前提供商；没有可用模型时返回空字符串。 */
fun AppSettings.activeModelName(): String {
    val provider = activeProvider()
    if (provider == null) {
        return if (providers.isEmpty()) model else ""
    }
    return activeModel.takeIf { it.isNotBlank() && it in provider.models }
        ?: provider.models.firstOrNull().orEmpty()
}

fun AppSettings.activeBaseUrl(): String =
    activeProvider()?.baseUrl?.takeIf { it.isNotBlank() }
        ?: if (providers.isEmpty()) baseUrl else ""

fun AppSettings.activeApiKey(): String =
    activeProvider()?.apiKey ?: if (providers.isEmpty()) apiKey else ""

/** 校正当前提供商与模型，保证模型属于提供商，且只指向已启用的提供商。 */
fun AppSettings.normalizeActiveProvider(): AppSettings {
    if (providers.isEmpty()) {
        return if (activeProviderId.isEmpty() && activeModel.isEmpty() && model.isEmpty()) this
        else copy(activeProviderId = "", activeModel = "", model = "")
    }
    val enabled = providers.filter { it.enabled }
    if (enabled.isEmpty()) {
        return if (activeProviderId.isEmpty() && activeModel.isEmpty()) this
        else copy(activeProviderId = "", activeModel = "")
    }
    val provider = enabled.firstOrNull { it.id == activeProviderId && it.models.isNotEmpty() }
        ?: enabled.firstOrNull { it.models.isNotEmpty() }
        ?: enabled.firstOrNull { it.id == activeProviderId }
        ?: enabled.first()
    val model = activeModel.takeIf { it.isNotBlank() && it in provider.models }
        ?: provider.models.firstOrNull().orEmpty()
    return if (provider.id == activeProviderId && model == activeModel) this
    else copy(activeProviderId = provider.id, activeModel = model)
}

private val providerJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

fun encodeProviders(providers: List<ModelProvider>): String =
    providerJson.encodeToString(providers)

fun decodeProviders(raw: String): List<ModelProvider> =
    if (raw.isBlank()) emptyList()
    else runCatching { providerJson.decodeFromString<List<ModelProvider>>(raw) }.getOrDefault(emptyList())

private fun hostOf(url: String): String? =
    runCatching { java.net.URI(com.muzhou.droidagent.agent.llm.normalizeBaseUrl(url)).host }
        .getOrNull()
        ?.takeIf { it.isNotBlank() }

/** 默认提供商名取域名的核心段，例如 api.deepseek.com -> Deepseek。 */
private fun providerLabelFromUrl(url: String): String {
    val host = hostOf(url)?.removePrefix("www.") ?: return "Provider"
    if (host == "localhost" || host.startsWith("127.") ||
        host.startsWith("10.") || host.startsWith("192.168.")
    ) {
        return "Local"
    }
    val parts = host.split('.')
    val core = (if (parts.size >= 2) parts[parts.size - 2] else host)
        .removePrefix("api")
        .ifBlank { host }
    return core.replaceFirstChar { it.uppercase() }
}

/** 旧版本按域名生成的默认名称升级为更友好的名称；用户自定义名称保持不变。 */
private fun upgradeProviderName(provider: ModelProvider): ModelProvider {
    val host = hostOf(provider.baseUrl)?.removePrefix("www.")
    return if (host != null && provider.name.equals(host, ignoreCase = true)) {
        provider.copy(name = providerLabelFromUrl(provider.baseUrl))
    } else {
        provider
    }
}

/**
 * 旧版本单提供商配置的迁移逻辑。
 * 只有旧版本确实写入过 `base_url` 时才生成提供商；全新安装保持 providers 为空，
 * 这样首次启动引导才能正确判断“尚未配置”。
 */
internal fun migrateProviders(
    stored: List<ModelProvider>,
    storedBaseUrl: String?,
    legacyApiKey: String,
    legacyModel: String,
    providersCleared: Boolean,
): List<ModelProvider> {
    if (stored.isNotEmpty()) return stored
    if (providersCleared || storedBaseUrl.isNullOrBlank()) return emptyList()
    return listOf(
        ModelProvider(
            id = "default",
            name = providerLabelFromUrl(storedBaseUrl),
            baseUrl = storedBaseUrl,
            apiKey = legacyApiKey,
            models = listOf(legacyModel).filter { it.isNotBlank() },
        ),
    )
}

data class AppSettings(
    val baseUrl: String = "https://api.deepseek.com/v1",
    val apiKey: String = "",
    val model: String = "deepseek-flash",
    val providers: List<ModelProvider> = emptyList(),
    val activeProviderId: String = "",
    val activeModel: String = "",
    val agentMode: AgentMode = AgentMode.ACTION,
    val reasoningEffort: ReasoningEffort = ReasoningEffort.HIGH,
    val temperature: Double = 0.7,
    val maxTokens: Int = 0,
    val permissionMode: PermissionMode = PermissionMode.ASK,
    val contextWindow: Int = 64_000,
    val maxIterations: Int = 40,
    val systemExtra: String = "",
    val tavilyApiKey: String = "",
    val termuxEnabled: Boolean = false,
    val customSubagentsEnabled: Boolean = true,
    val generalSubagent: GeneralSubagentSettings = GeneralSubagentSettings(),
    val parallelSubAgents: Boolean = false,
    val maxParallelSubAgents: Int = 3,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val extraHeaders: Map<String, String> = emptyMap(),
    val disabledTools: Set<String> = emptySet(),
    val toolHintDismissed: Boolean = false,
    val onboardingDone: Boolean = false,
) {
    fun toAgentSettings(context: Context): AgentSettings {
        val selectedModel = activeModelName()
        val selectedProvider = activeProvider()
        return AgentSettings(
            baseUrl = activeBaseUrl(),
            apiKey = activeApiKey(),
            model = selectedModel,
            agentMode = agentMode,
            reasoningEffort = reasoningEffort,
            temperature = temperature,
            maxTokens = maxTokens.takeIf { it > 0 },
            permissionMode = permissionMode,
            contextWindowTokens = contextWindow.coerceIn(4_000, 2_000_000),
            maxIterations = maxIterations.coerceIn(1, 200),
            systemPromptExtra = systemExtra,
            tavilyApiKey = tavilyApiKey,
            termuxEnabled = termuxEnabled,
            parallelSubAgents = parallelSubAgents,
            maxParallelSubAgents = maxParallelSubAgents.coerceAtLeast(1),
            extraHeaders = extraHeaders,
            strings = AndroidAgentStrings(context),
            api = selectedProvider?.api ?: LlmApi.OPENAI_CHAT,
            providerId = selectedProvider?.id,
            modelDisplayName = if (selectedProvider != null && selectedModel.isNotBlank()) {
                "${selectedProvider.name} / $selectedModel"
            } else {
                selectedModel
            },
        )
    }
}

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore("droidagent_settings")

class SettingsRepository(
    private val context: Context,
    scope: CoroutineScope,
) {
    private object Keys {
        val baseUrl = stringPreferencesKey("base_url")
        val apiKey = stringPreferencesKey("api_key")
        val model = stringPreferencesKey("model")
        val agentMode = stringPreferencesKey("agent_mode")
        val reasoningEffort = stringPreferencesKey("reasoning_effort")
        val temperature = doublePreferencesKey("temperature")
        val maxTokens = intPreferencesKey("max_tokens")
        val permissionMode = stringPreferencesKey("permission_mode")
        val contextWindow = intPreferencesKey("context_window")
        val maxIterations = intPreferencesKey("max_iterations")
        val systemExtra = stringPreferencesKey("system_extra")
        val tavilyKey = stringPreferencesKey("tavily_key")
        val termux = booleanPreferencesKey("termux_enabled")
        val generalProvider = stringPreferencesKey("general_subagent_provider")
        val generalModel = stringPreferencesKey("general_subagent_model")
        val generalChoose = booleanPreferencesKey("general_subagent_choose")
        val generalEffort = stringPreferencesKey("general_subagent_effort")
        val generalMode = stringPreferencesKey("general_subagent_mode")
        val customSubagentsEnabled = booleanPreferencesKey("custom_subagents_enabled")
        val parallelSubAgents = booleanPreferencesKey("parallel_sub_agents")
        val maxParallelSubAgents = intPreferencesKey("max_parallel_sub_agents")
        val providers = stringPreferencesKey("providers")
        val providersCleared = booleanPreferencesKey("providers_cleared")
        val activeProviderId = stringPreferencesKey("active_provider_id")
        val activeModel = stringPreferencesKey("active_model")
        val theme = stringPreferencesKey("theme")
        val extraHeaders = stringPreferencesKey("extra_headers")
        val disabledTools = stringSetPreferencesKey("disabled_tools")
        val toolHintDismissed = booleanPreferencesKey("tool_hint_dismissed")
        val onboardingDone = booleanPreferencesKey("onboarding_done")
        val lastWorkspaceId = stringPreferencesKey("last_workspace_id")
    }

    private val _secretsUnavailable = MutableStateFlow(false)

    /** 密钥/提供商密文暂时无法解密；UI 用它提示用户，save 用它避免覆盖旧密文。 */
    val secretsUnavailable: StateFlow<Boolean> = _secretsUnavailable.asStateFlow()

    @Volatile private var apiKeyDecryptFailed = false
    @Volatile private var providersDecryptFailed = false
    @Volatile private var tavilyDecryptFailed = false
    @Volatile private var headersDecryptFailed = false

    /** null 表示 DataStore 尚未完成首次读取；UI 必须等它非空后再初始化 draft。 */
    val settingsState: StateFlow<AppSettings?> = context.settingsDataStore.data.map { prefs ->
        // 只有旧版本实际写入过 base_url 才迁移为提供商；全新安装不应凭空生成 DeepSeek 提供商，
        // 否则首次启动引导会被误判为“已配置”。
        val storedBaseUrl = prefs[Keys.baseUrl]
        val legacyBaseUrl = storedBaseUrl ?: "https://api.deepseek.com/v1"
        val legacyModel = prefs[Keys.model] ?: "deepseek-flash"

        val apiKeyRaw = prefs[Keys.apiKey].orEmpty()
        val apiKeyPlain = if (apiKeyRaw.isEmpty()) "" else SecretCrypto.decryptOrNull(apiKeyRaw)
        apiKeyDecryptFailed = apiKeyRaw.isNotEmpty() && apiKeyPlain == null
        val legacyApiKey = apiKeyPlain.orEmpty()

        val providersRaw = prefs[Keys.providers].orEmpty()
        val providersPlain = if (providersRaw.isBlank()) "" else SecretCrypto.decryptOrNull(providersRaw)
        providersDecryptFailed = providersRaw.isNotBlank() && providersPlain == null
        val stored = if (providersPlain == null) {
            emptyList()
        } else {
            run {
                val used = HashSet<String>()
                decodeProviders(providersPlain)
                    .map { upgradeProviderName(it) }
                    .map { provider ->
                        var candidate = provider.name
                        var suffix = 2
                        while (!used.add(candidate.lowercase())) {
                            candidate = "${provider.name} $suffix"
                            suffix++
                        }
                        if (candidate == provider.name) provider else provider.copy(name = candidate)
                    }
            }
        }
        val providers = if (providersPlain == null) {
            emptyList()
        } else {
            migrateProviders(
                stored = stored,
                storedBaseUrl = storedBaseUrl,
                legacyApiKey = legacyApiKey,
                legacyModel = legacyModel,
                providersCleared = prefs[Keys.providersCleared] == true,
            )
        }
        val provider = providers.firstOrNull {
            it.id == prefs[Keys.activeProviderId] && it.enabled && it.models.isNotEmpty()
        }
            ?: providers.firstOrNull { it.enabled && it.models.isNotEmpty() }
            ?: providers.firstOrNull { it.id == prefs[Keys.activeProviderId] && it.enabled }
            ?: providers.firstOrNull { it.enabled }
        val currentModel = prefs[Keys.activeModel]
            ?.takeIf { model -> provider?.models?.contains(model) == true }
            ?: provider?.models?.firstOrNull()
            ?: if (providers.isEmpty()) legacyModel else ""
        val tavilyRaw = prefs[Keys.tavilyKey].orEmpty()
        val tavilyPlain = if (tavilyRaw.isEmpty()) "" else SecretCrypto.decryptOrNull(tavilyRaw)
        tavilyDecryptFailed = tavilyRaw.isNotEmpty() && tavilyPlain == null
        val tavilyKey = tavilyPlain.orEmpty()
        val headersRaw = prefs[Keys.extraHeaders].orEmpty()
        val headersPlain = if (headersRaw.isEmpty()) "" else SecretCrypto.decryptOrNull(headersRaw)
        headersDecryptFailed = headersRaw.isNotEmpty() && headersPlain == null
        _secretsUnavailable.value =
            apiKeyDecryptFailed || providersDecryptFailed || tavilyDecryptFailed || headersDecryptFailed
        AppSettings(
            baseUrl = if (providersDecryptFailed) "" else provider?.baseUrl ?: legacyBaseUrl,
            apiKey = if (providersDecryptFailed) "" else provider?.apiKey ?: legacyApiKey,
            model = if (providersDecryptFailed) "" else currentModel,
            providers = providers,
            activeProviderId = if (providersDecryptFailed) "" else provider?.id.orEmpty(),
            activeModel = if (providersDecryptFailed) "" else currentModel,
            agentMode = runCatching {
                AgentMode.valueOf(prefs[Keys.agentMode] ?: AgentMode.ACTION.name)
            }.getOrDefault(AgentMode.ACTION),
            reasoningEffort = runCatching {
                ReasoningEffort.valueOf(prefs[Keys.reasoningEffort] ?: ReasoningEffort.HIGH.name)
            }.getOrDefault(ReasoningEffort.HIGH),
            temperature = prefs[Keys.temperature] ?: 0.7,
            maxTokens = prefs[Keys.maxTokens] ?: 0,
            permissionMode = runCatching {
                PermissionMode.valueOf(prefs[Keys.permissionMode] ?: PermissionMode.ASK.name)
            }.getOrDefault(PermissionMode.ASK),
            contextWindow = prefs[Keys.contextWindow] ?: 64_000,
            maxIterations = prefs[Keys.maxIterations] ?: 40,
            systemExtra = prefs[Keys.systemExtra].orEmpty(),
            tavilyApiKey = tavilyKey,
            termuxEnabled = prefs[Keys.termux] ?: false,
            generalSubagent = GeneralSubagentSettings(
                providerId = prefs[Keys.generalProvider].orEmpty(),
                model = prefs[Keys.generalModel].orEmpty(),
                chooseModel = prefs[Keys.generalChoose] ?: false,
                effort = ReasoningEffort.entries.firstOrNull { it.apiValue == prefs[Keys.generalEffort] },
                mode = AgentMode.entries.firstOrNull { it.apiValue == prefs[Keys.generalMode] },
            ),
            customSubagentsEnabled = prefs[Keys.customSubagentsEnabled] ?: true,
            parallelSubAgents = prefs[Keys.parallelSubAgents] ?: false,
            maxParallelSubAgents = prefs[Keys.maxParallelSubAgents] ?: 3,
            theme = runCatching {
                ThemeMode.valueOf(prefs[Keys.theme] ?: ThemeMode.SYSTEM.name)
            }.getOrDefault(ThemeMode.SYSTEM),
            extraHeaders = if (headersPlain == null) emptyMap() else decodeHeaders(headersPlain),
            disabledTools = prefs[Keys.disabledTools] ?: emptySet(),
            toolHintDismissed = prefs[Keys.toolHintDismissed] ?: false,
            onboardingDone = prefs[Keys.onboardingDone] ?: false,
        )
    }.stateIn(scope, SharingStarted.Eagerly, null)

    val settings: StateFlow<AppSettings> = settingsState
        .map { it ?: AppSettings() }
        .stateIn(scope, SharingStarted.Eagerly, AppSettings())

    /** null 表示 DataStore 尚未读取完成，避免冷启动时先闪一下引导页。 */
    val onboardingDone: StateFlow<Boolean?> = context.settingsDataStore.data
        .map { prefs -> prefs[Keys.onboardingDone] ?: false }
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** false 表示 Settings 仍是默认值，不能让 UI 用默认值覆盖真实配置。 */
    val settingsLoaded: StateFlow<Boolean> = settingsState
        .map { it != null }
        .stateIn(scope, SharingStarted.Eagerly, false)

    /**
     * 保存设置。所有密钥先完成加密，任何一项失败都整体中止，避免出现
     * “元数据已写、密文没写”的半更新状态。
     *
     * 若某项密文本次读取失败，则保留该项旧密文，除非用户明确填入了新值。
     */
    suspend fun save(settings: AppSettings) {
        val normalized = settings.normalizeActiveProvider()
        val provider = normalized.activeProvider()
        val model = normalized.activeModelName().trim()
        val hasProviders = normalized.providers.isNotEmpty()

        val apiKeyPlain = if (hasProviders) provider?.apiKey.orEmpty() else ""
        val preserveApiKey = (apiKeyDecryptFailed || providersDecryptFailed) && apiKeyPlain.isEmpty()
        val preserveProviders = providersDecryptFailed && !hasProviders

        val tavilyPlain = settings.tavilyApiKey.trim()
        val preserveTavily = tavilyDecryptFailed && tavilyPlain.isEmpty()
        val headersPlain = encodeHeaders(settings.extraHeaders)
        val preserveHeaders = headersDecryptFailed && headersPlain.isEmpty()

        val apiKeyEncrypted = if (preserveApiKey) null else encryptSecret(apiKeyPlain)
        val providersEncrypted = if (preserveProviders) {
            null
        } else {
            encryptSecret(encodeProviders(normalized.providers))
        }
        val tavilyEncrypted = if (preserveTavily) null else encryptSecret(tavilyPlain)
        val headersEncrypted = if (preserveHeaders) null else encryptSecret(headersPlain)

        context.settingsDataStore.edit { prefs ->
            if (!preserveProviders) {
                // 兼容字段：有提供商时同步当前值；没有提供商时写空，避免下次启动把旧配置重新迁移成提供商。
                prefs[Keys.baseUrl] = if (hasProviders) {
                    provider?.baseUrl?.takeIf { it.isNotBlank() }.orEmpty()
                } else {
                    ""
                }
                prefs[Keys.model] = if (hasProviders) model else ""
                prefs[Keys.activeProviderId] = normalized.activeProviderId
                prefs[Keys.activeModel] = normalized.activeModel
            }
            apiKeyEncrypted?.let { prefs[Keys.apiKey] = it }
            providersEncrypted?.let {
                prefs[Keys.providers] = it
                prefs[Keys.providersCleared] = !hasProviders
            }
            prefs[Keys.agentMode] = settings.agentMode.name
            prefs[Keys.reasoningEffort] = settings.reasoningEffort.name
            prefs[Keys.temperature] = settings.temperature
            prefs[Keys.maxTokens] = settings.maxTokens
            prefs[Keys.permissionMode] = settings.permissionMode.name
            prefs[Keys.contextWindow] = settings.contextWindow
            prefs[Keys.maxIterations] = settings.maxIterations
            prefs[Keys.systemExtra] = settings.systemExtra
            tavilyEncrypted?.let { prefs[Keys.tavilyKey] = it }
            prefs[Keys.termux] = settings.termuxEnabled
            prefs[Keys.generalProvider] = settings.generalSubagent.providerId
            prefs[Keys.generalModel] = settings.generalSubagent.model
            prefs[Keys.generalChoose] = settings.generalSubagent.chooseModel
            prefs[Keys.generalEffort] = settings.generalSubagent.effort?.apiValue.orEmpty()
            prefs[Keys.generalMode] = settings.generalSubagent.mode?.apiValue.orEmpty()
            prefs[Keys.customSubagentsEnabled] = settings.customSubagentsEnabled
            prefs[Keys.parallelSubAgents] = settings.parallelSubAgents
            prefs[Keys.maxParallelSubAgents] = settings.maxParallelSubAgents.coerceAtLeast(1)
            prefs[Keys.theme] = settings.theme.name
            headersEncrypted?.let { prefs[Keys.extraHeaders] = it }
            prefs[Keys.disabledTools] = settings.disabledTools
            prefs[Keys.toolHintDismissed] = settings.toolHintDismissed
            prefs[Keys.onboardingDone] = normalized.onboardingDone
        }
    }

    suspend fun saveAgentMode(mode: AgentMode) {
        context.settingsDataStore.edit { it[Keys.agentMode] = mode.name }
    }

    suspend fun saveReasoningEffort(effort: ReasoningEffort) {
        context.settingsDataStore.edit { it[Keys.reasoningEffort] = effort.name }
    }

    private fun encryptSecret(plain: String): String {
        if (plain.isEmpty()) return ""
        return SecretCrypto.encryptOrNull(plain)
            ?: throw SecretCryptoException("Keystore is unavailable; settings were not saved")
    }

    /** 把旧版本遗留的明文/Base64 密钥迁移为 Keystore 密文。 */
    suspend fun migrateSecrets() {
        context.settingsDataStore.edit { prefs ->
            listOf(Keys.apiKey, Keys.tavilyKey, Keys.extraHeaders).forEach { key ->
                val stored = prefs[key].orEmpty()
                if (stored.isBlank() || stored.startsWith(SecretCrypto.VERSION)) return@forEach
                val plain = SecretCrypto.decrypt(stored)
                if (plain.isBlank()) return@forEach
                val encrypted = SecretCrypto.encrypt(plain)
                if (encrypted.isNotEmpty()) prefs[key] = encrypted
            }
        }
    }

    suspend fun lastWorkspaceId(): String? =
        context.settingsDataStore.data.first()[Keys.lastWorkspaceId]

    suspend fun saveLastWorkspaceId(workspaceId: String) {
        context.settingsDataStore.edit { it[Keys.lastWorkspaceId] = workspaceId }
    }

    private fun encodeHeaders(headers: Map<String, String>): String =
        if (headers.isEmpty()) "" else
            AgentJson.json.encodeToString(MapSerializer(String.serializer(), String.serializer()), headers)

    private fun decodeHeaders(raw: String): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        return runCatching {
            AgentJson.json.decodeFromString(MapSerializer(String.serializer(), String.serializer()), raw)
        }.getOrDefault(emptyMap())
    }
}

/** 密钥或 Keystore 不可用。调用方必须中止写入，不能静默覆盖旧密文。 */
class SecretCryptoException(message: String, cause: Throwable? = null) : Exception(message, cause)

internal interface SecretCipher {
    fun encryptOrNull(plain: String): String?
    fun decryptOrNull(stored: String): String?
}

private const val SECRET_ALIAS = "droidagent_secret_key_v1"
private const val BASE64_VERSION = "b64:"

internal object AndroidSecretCipher : SecretCipher {
    override fun encryptOrNull(plain: String): String? {
        if (plain.isEmpty()) return ""
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val iv = cipher.iv
            val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            SecretCrypto.VERSION + Base64.encodeToString(iv + encrypted, Base64.NO_WRAP)
        } catch (_: Exception) {
            // Fail closed: never fall back to plaintext/Base64 storage if Keystore is unavailable.
            null
        }
    }

    override fun decryptOrNull(stored: String): String? {
        if (stored.isEmpty()) return ""
        return try {
            when {
                stored.startsWith(BASE64_VERSION) ->
                    String(Base64.decode(stored.removePrefix(BASE64_VERSION), Base64.NO_WRAP), Charsets.UTF_8)
                stored.startsWith(SecretCrypto.VERSION) -> {
                    val bytes = Base64.decode(stored.removePrefix(SecretCrypto.VERSION), Base64.NO_WRAP)
                    if (bytes.size < 13) return null
                    val iv = bytes.copyOfRange(0, 12)
                    val payload = bytes.copyOfRange(12, bytes.size)
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
                    String(cipher.doFinal(payload), Charsets.UTF_8)
                }
                else -> stored
            }
        } catch (_: Exception) {
            null
        }
    }

    @Synchronized
    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getEntry(SECRET_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance("AES", "AndroidKeyStore")
        generator.init(
            android.security.keystore.KeyGenParameterSpec.Builder(
                SECRET_ALIAS,
                android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or
                    android.security.keystore.KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }
}

object SecretCrypto {
    const val VERSION = "v1:"

    /** 测试可替换；生产默认使用 Android Keystore。 */
    @Volatile
    internal var cipher: SecretCipher = AndroidSecretCipher

    /** 加密失败返回 null；空字符串只代表“没有值”。 */
    fun encryptOrNull(plain: String): String? = cipher.encryptOrNull(plain)

    fun encrypt(plain: String): String = encryptOrNull(plain) ?: ""

    /** 解密失败返回 null，用于区分“空值”和“密钥/密文损坏”。 */
    fun decryptOrNull(stored: String): String? = cipher.decryptOrNull(stored)

    fun decrypt(stored: String): String = decryptOrNull(stored) ?: ""
}
