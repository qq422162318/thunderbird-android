package com.fsck.k9.translate

import android.content.Context

enum class TranslationProviderType {
    GOOGLE,
    MICROSOFT,
    TENCENT,
}

/**
 * Translation service configuration, stored in a dedicated preferences file so that it does not
 * have to go through the (KMP) general settings data store.
 */
data class TranslationSettings(
    val provider: TranslationProviderType = TranslationProviderType.GOOGLE,
    val microsoftKey: String = "",
    val microsoftRegion: String = "",
    val tencentSecretId: String = "",
    val tencentSecretKey: String = "",
    val tencentRegion: String = defaultTencentRegion(),
    val targetLanguage: String = defaultTargetLanguage(),
) {
    val isConfigured: Boolean
        get() = when (provider) {
            // The Google endpoint used here needs no registration and no key.
            TranslationProviderType.GOOGLE -> true
            TranslationProviderType.MICROSOFT -> microsoftKey.isNotBlank()
            TranslationProviderType.TENCENT -> tencentSecretId.isNotBlank() && tencentSecretKey.isNotBlank()
        }

    fun providerDisplayName(): String = when (provider) {
        TranslationProviderType.GOOGLE -> "Google"
        TranslationProviderType.MICROSOFT -> "Microsoft Translator"
        TranslationProviderType.TENCENT -> "Tencent TMT"
    }

    companion object {
        /** Mail is translated into Simplified Chinese by default; the value is editable in the dialog. */
        fun defaultTargetLanguage(): String = "zh-Hans"

        /** Tencent Cloud now requires an explicit region on every TMT request. */
        fun defaultTencentRegion(): String = "ap-guangzhou"
    }
}

class TranslationSettingsStore(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun load(): TranslationSettings = TranslationSettings(
        provider = runCatching {
            TranslationProviderType.valueOf(
                preferences.getString(KEY_PROVIDER, TranslationProviderType.GOOGLE.name)
                    ?: TranslationProviderType.GOOGLE.name,
            )
        }.getOrDefault(TranslationProviderType.GOOGLE),
        microsoftKey = preferences.getString(KEY_MICROSOFT_KEY, "").orEmpty(),
        microsoftRegion = preferences.getString(KEY_MICROSOFT_REGION, "").orEmpty(),
        tencentSecretId = preferences.getString(KEY_TENCENT_SECRET_ID, "").orEmpty(),
        tencentSecretKey = preferences.getString(KEY_TENCENT_SECRET_KEY, "").orEmpty(),
        tencentRegion = preferences.getString(KEY_TENCENT_REGION, null)
            ?: TranslationSettings.defaultTencentRegion(),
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
            .putString(KEY_TENCENT_REGION, settings.tencentRegion.trim())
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
        private const val KEY_TENCENT_REGION = "tencent_region"
        private const val KEY_TARGET_LANGUAGE = "target_language"
    }
}
