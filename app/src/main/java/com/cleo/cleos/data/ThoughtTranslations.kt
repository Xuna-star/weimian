package com.cleo.cleos.data

import androidx.room.withTransaction
import com.cleo.cleos.ai.ApiEndpoint
import com.cleo.cleos.ai.ChatException
import com.cleo.cleos.ai.MessageTranslator
import com.cleo.cleos.data.db.AppDatabase
import com.cleo.cleos.data.db.ThoughtTranslationEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Translating what the TA thought, never what it said. One translation per message: asking again
 * replaces it, and editing the thought makes the saved one stale (its stamp no longer matches).
 */
class ThoughtTranslations(
    private val db: AppDatabase,
    private val keyFor: suspend (String) -> String?,
    private val translator: MessageTranslator,
    private val scope: CoroutineScope,
    /** 功能模型里填的翻译模型；空字符串表示跟随这位 TA 的对话模型（见 [FeatureModel]）。 */
    private val featureModel: suspend () -> String = { "" },
) {
    data class Task(val token: String, val busy: Boolean = true, val error: String = "", val language: String? = null)

    private val tasks = MutableStateFlow<Map<Long, Task>>(emptyMap())
    val states = tasks.asStateFlow()

    fun observe(messageId: Long): Flow<ThoughtTranslationEntity?> = db.thoughtTranslations().observe(messageId)

    /**
     * Mostly English goes to Chinese; mostly Chinese goes to English.
     *
     * The old rule switched the target on the *first* Chinese character, so a thought like
     * "I should check 天气 first" was sent off as an English-to-English request and came back
     * unchanged — it looked like translation had stopped working. Counting instead of sniffing
     * means a few Chinese words inside an English thought no longer flip the direction.
     */
    fun languageFor(text: String): String = target(text)

    companion object {
        fun target(text: String): String {
            val letters = text.count { it.isLetter() }
            if (letters == 0) return "zh-CN"
            val chinese = text.count { it in '\u4e00'..'\u9fff' }
            return if (chinese * 2 > letters) "en" else "zh-CN"
        }
    }

    /** A fingerprint of the thinking, so a saved translation can tell it has gone stale. */
    fun stamp(text: String): String = "${text.length}:${text.hashCode()}"

    fun request(messageId: Long, text: String, language: String = languageFor(text)) {
        if (messageId <= 0 || text.isBlank()) return
        if (text.length > MessageTranslationRules.MAX_SOURCE) return
        if (tasks.value[messageId]?.busy == true) return
        val token = UUID.randomUUID().toString()
        val stamp = stamp(text)
        tasks.update { it + (messageId to Task(token, language = language)) }
        scope.launch {
            var problem = ""
            try {
                val stored = db.thoughtTranslations().get(messageId)
                if (stored?.sourceStamp == stamp && stored.language == language) return@launch
                val message = db.messages().get(messageId) ?: error("这条消息已经不存在了")
                val ta = db.conversations().get(message.conversationId)?.companionId
                    ?.let { db.companions().get(it) } ?: error("找不到这位 TA 的模型设置")
                check(ta.apiBaseUrl.isNotBlank() && ta.apiModel.isNotBlank()) { "请先配置这位 TA 的模型" }
                val secret = keyFor(ta.apiBaseUrl)?.takeIf { it.isNotBlank() } ?: error("请先配置这位 TA 的 API Key")
                val translated = translator.translate(ApiEndpoint(ta.apiBaseUrl, secret, FeatureModel.pick(featureModel(), ta.apiModel)), text, language)
                db.withTransaction {
                    // The thinking may have been edited while the request was out.
                    val now = com.cleo.cleos.data.MessageThoughts.decode(db.messages().get(messageId)?.thought)?.text.orEmpty()
                    if (now.trim() != text.trim()) error("思考内容已经改过，译文没有保存")
                    db.thoughtTranslations().put(
                        ThoughtTranslationEntity(
                            messageId = messageId,
                            language = language,
                            sourceStamp = stamp,
                            text = translated,
                            createdAt = System.currentTimeMillis(),
                        ),
                    )
                    db.thoughtTranslations().prune()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ChatException) {
                problem = e.message ?: "模型请求失败，请稍后重试"
            } catch (e: Exception) {
                problem = e.message ?: "翻译失败，请重试"
            } finally {
                tasks.update { map ->
                    val current = map[messageId] ?: return@update map
                    if (current.token != token) map
                    else if (problem.isBlank()) map - messageId
                    else map + (messageId to Task(token, busy = false, error = problem, language = language))
                }
            }
        }
    }

    fun clearError(messageId: Long) {
        tasks.update { map -> map[messageId]?.takeIf { !it.busy }?.let { map - messageId } ?: map }
    }
}
