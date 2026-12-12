package com.muzhou.droidagent.data

/**
 * 首次启动是否展示引导页：只要已经存在可用的提供商/模型，就不再打扰用户。
 * 兼容旧版本单提供商配置（读取时已迁移到 providers）。
 */
fun shouldShowOnboarding(settings: AppSettings, done: Boolean): Boolean {
    if (done) return false
    val hasModel = settings.providers.any { it.enabled && it.models.isNotEmpty() }
    val hasLegacyKey = settings.providers.isEmpty() && settings.apiKey.isNotBlank()
    return !hasModel && !hasLegacyKey
}
