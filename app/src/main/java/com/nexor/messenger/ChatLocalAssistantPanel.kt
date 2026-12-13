package com.nexor.messenger

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Explicitly user-triggered, on-device extractive chat analysis.
 * This is not a generative AI model; it does not upload messages or call a network service.
 */
@Composable
fun ChatLocalAssistantPanel(conversationId: String, appContext: Context) {
    data class BotLine(val fromUser: Boolean, val text: String)
    var expanded by remember(conversationId) { mutableStateOf(false) }
    var question by remember(conversationId) { mutableStateOf("") }
    var messages by remember(conversationId) { mutableStateOf(listOf<BotLine>()) }
    var loading by remember(conversationId) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) {
                    Text("Nexor AI · бот чата", fontWeight = FontWeight.SemiBold)
                    Text(
                        "Локальный помощник по этой переписке",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f)
                    )
                }
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "Свернуть" else "Открыть")
                }
            }
            if (expanded) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "Задавай вопросы о сообщениях этого чата. История остаётся на устройстве и не отправляется внешнему ИИ-сервису.",
                    fontSize = 12.sp
                )
                if (messages.isEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text("Привет! Я Nexor AI. Могу найти фрагменты переписки по твоему вопросу и сделать простую выжимку.")
                }
                messages.takeLast(12).forEach { line ->
                    Spacer(Modifier.height(6.dp))
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (line.fromUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            line.text,
                            modifier = Modifier.padding(10.dp),
                            fontSize = 13.sp
                        )
                    }
                }
                OutlinedTextField(
                    value = question,
                    onValueChange = { question = it.take(500) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Сообщение для Nexor AI") },
                    placeholder = { Text("Например: о чём мы договорились?") },
                    minLines = 1,
                    maxLines = 3
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            if (conversationId.isBlank() || loading) return@OutlinedButton
                            loading = true
                            messages = messages + BotLine(true, "Сделай краткую выжимку переписки")
                            scope.launch {
                                val answer = withContext(Dispatchers.IO) {
                                    val records = EncryptedMessageHistoryStore(appContext).readConversation(conversationId)
                                    LocalChatAnalysis.summarize(records)
                                }
                                messages = messages + BotLine(false, answer)
                                loading = false
                            }
                        },
                        enabled = conversationId.isNotBlank() && !loading,
                        modifier = Modifier.weight(1f)
                    ) { Text("Выжимка") }
                    Button(
                        onClick = {
                            val prompt = question.trim()
                            if (conversationId.isBlank() || prompt.isBlank() || loading) return@Button
                            question = ""
                            loading = true
                            messages = messages + BotLine(true, prompt)
                            scope.launch {
                                val answer = withContext(Dispatchers.IO) {
                                    val records = EncryptedMessageHistoryStore(appContext).readConversation(conversationId)
                                    LocalChatAnalysis.answer(records, prompt)
                                }
                                messages = messages + BotLine(false, answer)
                                loading = false
                            }
                        },
                        enabled = conversationId.isNotBlank() && question.isNotBlank() && !loading,
                        modifier = Modifier.weight(1f)
                    ) { Text(if (loading) "Ищу…" else "Отправить") }
                }
                Text(
                    "Важно: это первая версия бота с локальным поиском и извлечением текста, а не полноценная генеративная языковая модель. Он пока не умеет свободно рассуждать и может не понять перефразированный вопрос.",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f)
                )
            }
        }
    }
}

private object LocalChatAnalysis {
    private val stopWords = setOf(
        "это", "как", "что", "чтобы", "для", "или", "если", "так", "там", "тут", "вот",
        "мне", "тебе", "его", "она", "они", "мы", "вы", "я", "ты", "на", "в", "и", "а",
        "the", "and", "for", "that", "this", "you", "are", "was", "with"
    )

    fun summarize(records: List<LocalMessageRecord>): String {
        val messages = records.filter { it.plaintext.isNotBlank() && !it.plaintext.startsWith("NEXOR_ATTACHMENT") }
        if (messages.isEmpty()) return "В этом чате пока нет сохранённых текстовых сообщений."
        val sentences = messages.flatMap { splitSentences(it.plaintext).map { sentence -> sentence to it.createdAtEpochMillis } }
            .filter { it.first.length in 18..320 }
        if (sentences.isEmpty()) return "Не удалось выделить содержательные фразы."
        val frequencies = sentences.flatMap { tokens(it.first) }.groupingBy { it }.eachCount()
        val ranked = sentences.distinctBy { it.first.lowercase() }.map { pair ->
            val words = tokens(pair.first)
            val score = words.sumOf { (frequencies[it] ?: 0).coerceAtMost(5) }.toDouble() /
                (words.size.coerceAtLeast(1).toDouble().powSafe())
            Triple(pair.first, pair.second, score)
        }.sortedByDescending { it.third }.take(4)
        val dates = messages.map { it.createdAtEpochMillis }.distinct().size
        return buildString {
            append("Краткая выжимка по ")
            append(messages.size)
            append(" сообщениям (")
            append(dates)
            append(" временных отметок):\n")
            ranked.forEach { append("• "); append(it.first); append("\n") }
            append("\nЭто извлечённые фразы, а не сгенерированный пересказ.")
        }
    }

    fun answer(records: List<LocalMessageRecord>, question: String): String {
        val queryTokens = tokens(question).toSet()
        if (queryTokens.isEmpty()) return "Добавь в вопрос ключевые слова, которые могут встречаться в переписке."
        val matches = records.asSequence()
            .filter { it.plaintext.isNotBlank() && !it.plaintext.startsWith("NEXOR_ATTACHMENT") }
            .map { record -> record to tokens(record.plaintext).count { it in queryTokens } }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .take(5)
            .toList()
        if (matches.isEmpty()) return "По этим словам совпадений не найдено. Это поиск по словам, а не понимание смысла."
        return buildString {
            append("Найдено в переписке:\n")
            matches.forEach { (record, _) ->
                append(if (record.direction == MessageDirection.OUTGOING) "Я: " else "Собеседник: ")
                append(record.plaintext.take(360))
                append("\n")
            }
            append("\nСовпадения не гарантируют, что это точный ответ на вопрос.")
        }
    }

    private fun splitSentences(text: String): List<String> =
        text.replace('\n', ' ').split(Regex("(?<=[.!?])\\s+")).map { it.trim() }.filter { it.isNotBlank() }

    private fun tokens(text: String): List<String> =
        Regex("[\\p{L}\\p{N}]{3,}").findAll(text.lowercase())
            .map { it.value }.filterNot { it in stopWords }.toList()

    private fun Double.powSafe(): Double = kotlin.math.sqrt(this.coerceAtLeast(1.0))
}
