package com.nexor.messenger

import android.media.MediaPlayer
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import java.io.File

/**
 * Inline playback for voice notes and short portrait video messages received over P2P.
 * The file remains in the app-private received_files directory; no external permission
 * is needed merely to preview it.
 */
@Composable
fun ReceivedMediaPreview(file: File) {
    val voiceNote = file.name.startsWith("nexor_voice_")
    val videoNote = file.name.startsWith("nexor_video_")
    if (!voiceNote && !videoNote) return

    if (voiceNote) {
        var player by remember(file.absolutePath) { mutableStateOf<MediaPlayer?>(null) }
        var playing by remember(file.absolutePath) { mutableStateOf(false) }
        var status by remember(file.absolutePath) { mutableStateOf("Голосовое сообщение") }

        DisposableEffect(file.absolutePath) {
            onDispose {
                runCatching { player?.release() }
                player = null
                playing = false
            }
        }

        Column(Modifier.fillMaxWidth()) {
            Button(
                onClick = {
                    val current = player
                    if (current != null && playing) {
                        runCatching { current.pause() }
                        playing = false
                        status = "Пауза"
                    } else if (current != null) {
                        runCatching { current.start() }
                        playing = true
                        status = "Воспроизведение…"
                    } else {
                        try {
                            val created = MediaPlayer()
                            created.setDataSource(file.absolutePath)
                            created.setOnPreparedListener { prepared ->
                                prepared.start()
                                playing = true
                                status = "Воспроизведение…"
                            }
                            created.setOnCompletionListener { completed ->
                                playing = false
                                status = "Голосовое сообщение"
                                player = null
                                completed.release()
                            }
                            created.setOnErrorListener { failed, _, _ ->
                                playing = false
                                status = "Не удалось воспроизвести аудио."
                                player = null
                                failed.release()
                                true
                            }
                            player = created
                            status = "Загрузка аудио…"
                            created.prepareAsync()
                        } catch (error: Exception) {
                            status = error.message ?: "Не удалось открыть аудио."
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (playing) "Ⅱ Пауза голосового" else "▶ Воспроизвести голосовое")
            }
            Text(status)
        }
    }

    if (videoNote) {
        Column(Modifier.fillMaxWidth()) {
            Text("Видеосообщение")
            AndroidView(
                factory = { context ->
                    VideoView(context).apply {
                        setMediaController(MediaController(context))
                        setVideoPath(file.absolutePath)
                    }
                },
                modifier = Modifier.size(220.dp).clip(CircleShape)
            )
        }
    }
}
