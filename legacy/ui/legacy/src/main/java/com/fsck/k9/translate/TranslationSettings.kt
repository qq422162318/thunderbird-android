package com.fsck.k9.translate

import android.content.Context

enum class TranslationProviderType {
    MICROSOFT,
    TENCENT,
}

/**
 * Translation service configuration, stored in a dedicated preferences file so that it does not
 * have to go through the (KMP) general settings data store.
 */
data class TranslationSettings(
    val provider: TranslationProviderType = TranslationProviderType.MICROSOFT,
    val microsoftKey: String = "",
    val microsoftRegion: String = "",
    val tencentSecretId: String = "",
    val tencentSecretKey: String = "",
    val targetLanguage: String = defaultTargetLanguage(),
) {
    val isConfigured: Boolean
        get() = when (provider) {
            TranslationProviderType.MICROSOFT -> microsoftKey.isNotBlank()
            TranslationProviderType.TENCENT -> tencentSecretId.isNotBlank() && tencentSecretKey.isNotBlank()
        }

    fun providerDisplayName(): String = when (provider) {
        TranslationProviderType.MICROSOFT -> "Microsoft Translator"
        TranslationProviderType.TENCENT -> "Tencent TMT"
    }

    companion object {
        /** Mail is translated into Simplified Chinese by default; the value is editable in the dialog. */
        fun defaultTargetLanguage(): String = "zh-Hans"
    }
}

class TranslationSettingsStore(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun load(): TranslationSettings = TranslationSettings(
        provider = runCatching {
            TranslationProviderType.valueOf(
                preferences.getString(KEY_PROVIDER, TranslationProviderType.MICROSOFT.name)
                    ?: TranslationProviderType.MICROSOFT.name,
            )
        }.getOrDefault(TranslationProviderType.MICROSOFT),
        microsoftKey = preferences.getString(KEY_MICROSOFT_KEY, "").orEmpty(),
        microsoftRegion = preferences.getString(KEY_MICROSOFT_REGION, "").orEmpty(),
        tencentSecretId = preferences.getString(KEY_TENCENT_SECRET_ID, "").orEmpty(),
        tencentSecretKey = preferences.getString(KEY_TENCENT_SECRET_KEY, "").orEmpty(),
        targetLanguage = preferences.getString(KEY_TARGET_LANGUAGE, null)
            ?: TranslationSettings.defaultTargetLanguage(),
    )

    fun save(settings: TranslationSettings) {
        preferences.edit()
            .putString(KEY_PROVIDER, settings.provider.name)
            .putString(KEY_MICROSOFT_KEY, settings.microsoftKey.trim())
            .putString(KEY_MICROSOFT_REGION, settings.microsoftRegion.trim())
            .putString(KEY_TENCENT_SECRET_ID, settings.tencentSecretId.trim())
            .putString(KEY_TENCENT_SECRET_KEY, settings.tencentSecretKey.trim())
            .putString(KEY_TARGET_LANGUAGE, settings.targetLanguage.trim())
            .apply()
    }

    companion object {
        private const val PREFERENCES_NAME = "translation"
        private const val KEY_PROVIDER = "provider"
        private const val KEY_MICROSOFT_KEY = "microsoft_key"
        private const val KEY_MICROSOFT_REGION = "microsoft_region"
        private const val KEY_TENCENT_SECRET_ID = "tencent_secret_id"
        private const val KEY_TENCENT_SECRET_KEY = "tencent_secret_key"
        private const val KEY_TARGET_LANGUAGE = "target_language"
    }
}
