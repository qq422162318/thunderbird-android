package com.fsck.k9.translate

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class TranslationResult(
    val text: String,
    val providerName: String,
    val targetLanguage: String,
)

class TranslationException(message: String) : Exception(message)

/**
 * Translates plain text mail bodies.
 *
 * Three engines are supported:
 *  - GOOGLE: the endpoint behind Google's web translator. No account, no key, works out of the box.
 *  - MICROSOFT: the Microsoft Translator v3 REST API (free F0 tier, requires a subscription key).
 *  - TENCENT: the Tencent Cloud machine translation API (TextTranslate, TC3 signed).
 */
class TranslationService(private val settings: TranslationSettings) {

    suspend fun translate(sourceText: String, targetLanguage: String = settings.targetLanguage): TranslationResult {
        val text = sourceText.trim()
        if (text.isEmpty()) throw TranslationException("邮件正文为空，无法翻译")

        val target = normalizeTarget(targetLanguage)
        val translated = when (settings.provider) {
            TranslationProviderType.GOOGLE -> translateWithGoogle(text, target)
            TranslationProviderType.MICROSOFT -> translateWithMicrosoft(text, target)
            TranslationProviderType.TENCENT -> translateWithTencent(text, target)
        }

        return TranslationResult(
            text = translated,
            providerName = settings.providerDisplayName(),
            targetLanguage = target,
        )
    }

    /**
     * Translates an HTML message body without touching its markup.
     *
     * Only text nodes are sent to the engine; tags, attributes, CSS and inline images are
     * copied through unchanged, so the translated message keeps the original layout.
     */
    fun translateHtml(sourceHtml: String, targetLanguage: String = settings.targetLanguage): TranslationResult {
        val html = sourceHtml.trim()
        if (html.isEmpty()) throw TranslationException("邮件正文为空，无法翻译")

        val target = normalizeTarget(targetLanguage)
        val translated = HtmlTextTranslator.translateHtml(html) { chunk -> translateChunk(chunk, target) }

        return TranslationResult(
            text = translated,
            providerName = settings.providerDisplayName(),
            targetLanguage = target,
        )
    }

    private fun translateChunk(text: String, target: String): String = when (settings.provider) {
        TranslationProviderType.GOOGLE -> translateGoogleChunk(text, googleTarget(target))
        TranslationProviderType.MICROSOFT -> translateMicrosoftChunk(text, target)
        TranslationProviderType.TENCENT -> translateTencentChunk(text, target)
    }

    private fun googleTarget(target: String): String = when {
        target.equals("zh-Hans", ignoreCase = true) -> "zh-CN"
        target.equals("zh-Hant", ignoreCase = true) -> "zh-TW"
        else -> target
    }

    private fun normalizeTarget(language: String): String {
        val trimmed = language.trim().ifEmpty { "zh-Hans" }
        return if (trimmed.startsWith("zh", ignoreCase = true)) "zh-Hans" else trimmed
    }

    // region Google (no key required)

    private fun translateWithGoogle(text: String, target: String): String {
        val googleTarget = googleTarget(target)

        return chunk(text, GOOGLE_CHUNK_SIZE).joinToString("\n\n") { chunk ->
            translateGoogleChunk(chunk, googleTarget)
        }
    }

    private fun translateGoogleChunk(chunk: String, target: String): String {
        val url = URL("$GOOGLE_ENDPOINT?client=gtx&sl=auto&tl=$target&dt=t")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            doOutput = true
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            setRequestProperty("User-Agent", USER_AGENT)
        }

        val body = "q=" + URLEncoder.encode(chunk, "UTF-8")
        val response = execute(connection, body)

        return runCatching {
            val segments = JSONArray(response).getJSONArray(0)
            val builder = StringBuilder()
            for (index in 0 until segments.length()) {
                val segment = segments.optJSONArray(index) ?: continue
                builder.append(segment.optString(0, ""))
            }
            builder.toString()
        }.getOrElse { throw TranslationException("Google 翻译返回内容无法解析") }
    }

    // endregion

    // region Microsoft Translator

    private fun translateWithMicrosoft(text: String, target: String): String {
        if (settings.microsoftKey.isBlank()) {
            throw TranslationException("未设置微软翻译密钥（Azure Translator Key）")
        }

        return chunk(text, MICROSOFT_CHUNK_SIZE).joinToString("\n\n") { chunk ->
            translateMicrosoftChunk(chunk, target)
        }
    }

    private fun translateMicrosoftChunk(chunk: String, target: String): String {
        val url = URL("$MICROSOFT_ENDPOINT?api-version=3.0&to=$target")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Ocp-Apim-Subscription-Key", settings.microsoftKey)
            if (settings.microsoftRegion.isNotBlank()) {
                setRequestProperty("Ocp-Apim-Subscription-Region", settings.microsoftRegion)
            }
            setRequestProperty("User-Agent", USER_AGENT)
        }

        val body = JSONArray().put(JSONObject().put("Text", chunk)).toString()
        val response = execute(connection, body)

        return runCatching {
            val array = JSONArray(response)
            array.getJSONObject(0).getJSONArray("translations").getJSONObject(0).getString("text")
        }.getOrElse { throw TranslationException("微软翻译返回内容无法解析") }
    }

    // endregion

    // region Tencent Cloud TMT

    private fun translateWithTencent(text: String, target: String): String {
        if (settings.tencentSecretId.isBlank() || settings.tencentSecretKey.isBlank()) {
            throw TranslationException("未设置腾讯云 SecretId / SecretKey")
        }

        return chunk(text, TENCENT_CHUNK_SIZE).joinToString("\n\n") { chunk ->
            translateTencentChunk(chunk, target)
        }
    }

    private fun translateTencentChunk(chunk: String, target: String): String {
        val timestamp = System.currentTimeMillis() / 1000
        val payload = JSONObject()
            .put("SourceText", chunk)
            .put("Source", "auto")
            .put("Target", if (target.startsWith("zh")) "zh" else target)
            .put("ProjectId", 0)
            .toString()

        val authorization = tc3Authorization(payload, timestamp)

        val connection = (URL(TENCENT_ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Host", TENCENT_HOST)
            setRequestProperty("Authorization", authorization)
            setRequestProperty("X-TC-Action", TENCENT_ACTION)
            setRequestProperty("X-TC-Version", TENCENT_VERSION)
            setRequestProperty("X-TC-Timestamp", timestamp.toString())
            setRequestProperty("X-TC-Region", settings.tencentRegion.ifBlank { "ap-guangzhou" })
            setRequestProperty("User-Agent", USER_AGENT)
        }

        val response = execute(connection, payload)

        return runCatching {
            val json = JSONObject(response)
            val error = json.optJSONObject("Response")?.optJSONObject("Error")
            if (error != null) {
                throw TranslationException(
                    "腾讯翻译错误 ${error.optString("Code")}: ${error.optString("Message")}",
                )
            }
            json.getJSONObject("Response").getString("TargetText")
        }.getOrElse { throw it }
    }

    private fun tc3Authorization(payload: String, timestamp: Long): String {
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date(timestamp * 1000))

        val signedHeaders = "content-type;host"
        val canonicalRequest = buildString {
            append("POST\n")
            append("/\n")
            append("\n")
            append("content-type:application/json; charset=utf-8\n")
            append("host:$TENCENT_HOST\n")
            append("\n")
            append(signedHeaders)
            append("\n")
            append(sha256Hex(payload))
        }

        val credentialScope = "$date/${TENCENT_SERVICE}/tc3_request"
        val stringToSign = "TC3-HMAC-SHA256\n$timestamp\n$credentialScope\n${sha256Hex(canonicalRequest)}"

        val secretDate = hmacSha256(("TC3" + settings.tencentSecretKey).toByteArray(), date)
        val secretService = hmacSha256(secretDate, TENCENT_SERVICE)
        val secretSigning = hmacSha256(secretService, "tc3_request")
        val signature = hmacSha256(secretSigning, stringToSign).joinToString("") { "%02x".format(it) }

        return "TC3-HMAC-SHA256 Credential=${settings.tencentSecretId}/$credentialScope, " +
            "SignedHeaders=$signedHeaders, Signature=$signature"
    }

    // endregion

    private fun execute(connection: HttpURLConnection, body: String): String {
        try {
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

            val code = connection.responseCode
            val stream: InputStream = if (code in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream ?: connection.inputStream
            }
            val responseText = stream.bufferedReader().use(BufferedReader::readText)

            if (code !in 200..299) {
                throw TranslationException("翻译服务返回 HTTP $code：${responseText.take(300)}")
            }

            return responseText
        } catch (e: TranslationException) {
            throw e
        } catch (e: Exception) {
            throw TranslationException("网络错误：${e.message ?: e.javaClass.simpleName}")
        } finally {
            connection.disconnect()
        }
    }

    private fun chunk(text: String, maxLength: Int): List<String> {
        if (text.length <= maxLength) return listOf(text)

        val chunks = mutableListOf<String>()
        val builder = StringBuilder()
        for (paragraph in text.split("\n")) {
            if (builder.isNotEmpty() && builder.length + paragraph.length + 1 > maxLength) {
                chunks.add(builder.toString())
                builder.setLength(0)
            }
            if (paragraph.length > maxLength) {
                if (builder.isNotEmpty()) {
                    chunks.add(builder.toString())
                    builder.setLength(0)
                }
                chunks.addAll(paragraph.chunked(maxLength))
            } else {
                if (builder.isNotEmpty()) builder.append('\n')
                builder.append(paragraph)
            }
        }
        if (builder.isNotEmpty()) chunks.add(builder.toString())

        return chunks
    }

    private fun sha256Hex(value: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun hmacSha256(key: ByteArray, value: String): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(value.toByteArray(Charsets.UTF_8))
    }

    companion object {
        private const val GOOGLE_ENDPOINT = "https://translate.googleapis.com/translate_a/single"
        private const val GOOGLE_CHUNK_SIZE = 4_000
        private const val MICROSOFT_ENDPOINT = "https://api.cognitive.microsofttranslator.com/translate"
        private const val MICROSOFT_CHUNK_SIZE = 45_000
        private const val TENCENT_ENDPOINT = "https://tmt.tencentcloudapi.com"
        private const val TENCENT_HOST = "tmt.tencentcloudapi.com"
        private const val TENCENT_SERVICE = "tmt"
        private const val TENCENT_ACTION = "TextTranslate"
        private const val TENCENT_VERSION = "2018-03-21"
        private const val TENCENT_CHUNK_SIZE = 4_000
        private const val TIMEOUT_MS = 30_000
        private const val USER_AGENT = "Thunderbird-Android"
    }
}
