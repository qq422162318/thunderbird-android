package com.fsck.k9.translate

import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.fsck.k9.ui.R

/**
 * Minimal in-place configuration dialog for the translation feature. It is reachable from the
 * message view menu so that no new settings screen has to be wired into the settings framework.
 */
object TranslationSettingsDialog {

    fun show(context: Context, onSaved: () -> Unit = {}) {
        val store = TranslationSettingsStore(context)
        val settings = store.load()

        val density = context.resources.displayMetrics.density
        val padding = (density * 20).toInt()

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding / 2, padding, 0)
        }

        container.addView(
            TextView(context).apply {
                text = context.getString(R.string.translation_settings_provider_label)
            },
        )

        // If the saved engine cannot run (for example Microsoft was picked but no key was ever
        // entered), preselect the key-free engine instead of leaving the dialog on a dead option.
        val initialProvider = if (settings.isConfigured) {
            settings.provider
        } else {
            TranslationProviderType.GOOGLE
        }

        val providerGroup = RadioGroup(context).apply {
            orientation = RadioGroup.VERTICAL
        }
        val googleRadio = RadioButton(context).apply {
            id = 1
            text = "Google（免密钥，推荐）"
            isChecked = initialProvider == TranslationProviderType.GOOGLE
        }
        val microsoftRadio = RadioButton(context).apply {
            id = 2
            text = "Microsoft"
            isChecked = initialProvider == TranslationProviderType.MICROSOFT
        }
        val tencentRadio = RadioButton(context).apply {
            id = 3
            text = "Tencent"
            isChecked = initialProvider == TranslationProviderType.TENCENT
        }
        providerGroup.addView(googleRadio)
        providerGroup.addView(microsoftRadio)
        providerGroup.addView(tencentRadio)
        container.addView(providerGroup)

        val googleHint = TextView(context).apply {
            text = "无需注册，直接可用。需要能访问 translate.googleapis.com 的网络。"
            setTextColor(0xFF888888.toInt())
        }
        container.addView(googleHint)

        val microsoftKeyField = addField(
            context = context,
            container = container,
            hint = "Azure Translator Key (Ocp-Apim-Subscription-Key)",
            value = settings.microsoftKey,
            secret = true,
        )
        val microsoftRegionField = addField(
            context = context,
            container = container,
            hint = "Azure Region（可留空，例如 eastasia）",
            value = settings.microsoftRegion,
            secret = false,
        )
        val tencentIdField = addField(
            context = context,
            container = container,
            hint = "腾讯云 SecretId",
            value = settings.tencentSecretId,
            secret = false,
        )
        val tencentKeyField = addField(
            context = context,
            container = container,
            hint = "腾讯云 SecretKey",
            value = settings.tencentSecretKey,
            secret = true,
        )
        val tencentRegionField = addField(
            context = context,
            container = container,
            hint = "腾讯云 Region（默认 ap-guangzhou）",
            value = settings.tencentRegion,
            secret = false,
        )
        val targetField = addField(
            context = context,
            container = container,
            hint = "目标语言，例如 zh-Hans / en / ja",
            value = settings.targetLanguage,
            secret = false,
        )

        fun updateFieldVisibility() {
            val selected = when {
                googleRadio.isChecked -> TranslationProviderType.GOOGLE
                microsoftRadio.isChecked -> TranslationProviderType.MICROSOFT
                else -> TranslationProviderType.TENCENT
            }

            googleHint.visibility = if (selected == TranslationProviderType.GOOGLE) {
                LinearLayout.VISIBLE
            } else {
                LinearLayout.GONE
            }
            val microsoft = selected == TranslationProviderType.MICROSOFT
            microsoftKeyField.visibility = if (microsoft) LinearLayout.VISIBLE else LinearLayout.GONE
            microsoftRegionField.visibility = if (microsoft) LinearLayout.VISIBLE else LinearLayout.GONE
            val tencent = selected == TranslationProviderType.TENCENT
            tencentIdField.visibility = if (tencent) LinearLayout.VISIBLE else LinearLayout.GONE
            tencentKeyField.visibility = if (tencent) LinearLayout.VISIBLE else LinearLayout.GONE
            tencentRegionField.visibility = if (tencent) LinearLayout.VISIBLE else LinearLayout.GONE
        }
        updateFieldVisibility()
        providerGroup.setOnCheckedChangeListener { _, _ -> updateFieldVisibility() }

        AlertDialog.Builder(context)
            .setTitle(R.string.translation_settings_title)
            .setView(container)
            .setPositiveButton(R.string.translation_settings_save) { _, _ ->
                store.save(
                    TranslationSettings(
                        provider = when {
                            googleRadio.isChecked -> TranslationProviderType.GOOGLE
                            microsoftRadio.isChecked -> TranslationProviderType.MICROSOFT
                            else -> TranslationProviderType.TENCENT
                        },
                        microsoftKey = microsoftKeyField.text.toString(),
                        microsoftRegion = microsoftRegionField.text.toString(),
                        tencentSecretId = tencentIdField.text.toString(),
                        tencentSecretKey = tencentKeyField.text.toString(),
                        tencentRegion = tencentRegionField.text.toString(),
                        targetLanguage = targetField.text.toString(),
                    ),
                )
                onSaved()
            }
            .setNegativeButton(R.string.translation_settings_cancel, null)
            .show()
    }

    private fun addField(
        context: Context,
        container: LinearLayout,
        hint: String,
        value: String,
        secret: Boolean,
    ): EditText {
        return EditText(context).apply {
            this.hint = hint
            setText(value)
            inputType = if (secret) {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            } else {
                InputType.TYPE_CLASS_TEXT
            }
            setSingleLine(true)
        }.also { container.addView(it) }
    }
}
