package com.nexor.messenger

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.UUID

private const val PREFS_NAME = "nexor_profile"
private const val KEY_NICKNAME = "nickname"
private const val KEY_USER_ID = "user_id"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val savedNickname = prefs.getString(KEY_NICKNAME, null)
        val savedId = prefs.getString(KEY_USER_ID, null)

        setContent {
            val colors = darkColorScheme(
                primary = androidx.compose.ui.graphics.Color(0xFF75E0C1),
                background = androidx.compose.ui.graphics.Color(0xFF101416),
                surface = androidx.compose.ui.graphics.Color(0xFF1A2225)
            )
            MaterialTheme(colorScheme = colors) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    NexorApp(
                        initialNickname = savedNickname,
                        initialId = savedId,
                        onSaveProfile = { nickname, id ->
                            prefs.edit()
                                .putString(KEY_NICKNAME, nickname)
                                .putString(KEY_USER_ID, id)
                                .apply()
                        },
                        onResetProfile = {
                            prefs.edit().clear().apply()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun NexorApp(
    initialNickname: String?,
    initialId: String?,
    onSaveProfile: (String, String) -> Unit,
    onResetProfile: () -> Unit
) {
    var nickname by remember { mutableStateOf(initialNickname.orEmpty()) }
    var userId by remember { mutableStateOf(initialId.orEmpty()) }
    var nicknameInput by remember { mutableStateOf("") }

    if (userId.isBlank() || nickname.isBlank()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Text("NEXOR", color = MaterialTheme.colorScheme.primary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            Text("Твой мессенджер.", fontSize = 30.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text("Создай локальный профиль. Номер телефона, почта и Google-аккаунт не нужны.")
            Spacer(Modifier.height(24.dp))
            OutlinedTextField(
                value = nicknameInput,
                onValueChange = { nicknameInput = it.take(24) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Никнейм") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None)
            )
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = {
                    val clean = nicknameInput.trim()
                    if (ProfileRules.isValidNickname(clean)) {
                        val id = UUID.randomUUID().toString().replace("-", "").take(12).uppercase()
                        nickname = clean
                        userId = id
                        onSaveProfile(clean, id)
                    }
                },
                enabled = ProfileRules.isValidNickname(nicknameInput.trim()),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Создать профиль")
            }
            Spacer(Modifier.height(12.dp))
            Text("Профиль пока хранится только на этом устройстве.", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f), fontSize = 12.sp)
        }
    } else {
        HomeScreen(
            nickname = nickname,
            userId = userId,
            onReset = {
                onResetProfile()
                nickname = ""
                userId = ""
                nicknameInput = ""
            }
        )
    }
}

@Composable
private fun HomeScreen(
    nickname: String,
    userId: String,
    onReset: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("NEXOR", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Text("Привет, $nickname", fontSize = 26.sp, fontWeight = FontWeight.Bold)
            }
            Text("0.1.0", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f), fontSize = 12.sp)
        }
        Spacer(Modifier.height(20.dp))
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(Modifier.padding(18.dp)) {
                Text("Твой Nexor ID", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text(userId, color = MaterialTheme.colorScheme.primary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text("Это локальный идентификатор профиля. Он ещё не зарегистрирован на сервере.")
            }
        }
        Spacer(Modifier.height(16.dp))
        Text("Сообщения", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(Modifier.padding(18.dp)) {
                Text("Пока здесь тихо", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text("Добавление контактов и отправка сообщений появятся после подключения сервера и проверки шифрования.")
            }
        }
        Spacer(Modifier.height(16.dp))
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(Modifier.padding(18.dp)) {
                Text("Состояние проекта", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                StatusLine("Локальный профиль", "Работает")
                StatusLine("Интернет-доставка", "Ещё не подключена")
                StatusLine("Сквозное шифрование", "Ещё не подключено")
                StatusLine("Приглашения и модерация", "В планах")
            }
        }
        Spacer(Modifier.height(24.dp))
        Button(onClick = onReset, modifier = Modifier.fillMaxWidth()) {
            Text("Сбросить локальный профиль")
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "Не отправляй сюда пароли и коды подтверждения. Nexor пока не передаёт данные в сеть.",
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
            fontSize = 12.sp
        )
    }
}

@Composable
private fun StatusLine(label: String, status: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, modifier = Modifier.weight(1f))
        Text(status, color = MaterialTheme.colorScheme.primary, fontSize = 12.sp)
    }
}
