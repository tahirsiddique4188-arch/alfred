package com.example.demo.live

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Gemini Live (BidiGenerateContent) WebSocket client.
 * Mic (16 kHz PCM) -> Gemini, Gemini audio (24 kHz PCM) -> speaker.
 */
class GeminiLiveClient(private val apiKey: String) {

    companion object {
        private const val MODEL = "models/gemini-2.0-flash-live-001"
        private const val VOICE = "Puck"
        private const val INPUT_RATE = 16000
        private const val OUTPUT_RATE = 24000
        private const val CHUNK_BYTES = 3200 // 100 ms of 16 kHz mono 16-bit audio
        private const val SYSTEM_PROMPT =
            "তুমি একজন বন্ধুত্বপূর্ণ বাংলাভাষী এআই অ্যাসিস্ট্যান্ট। সংক্ষেপে ও স্বাভাবিকভাবে কথা বলো।"
        private const val GREETING =
            "হ্যালো, তুমি নিজের পরিচয় দিয়ে আমার সাথে কথা শুরু করো।"
        private const val URL =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key="
    }

    private data class AudioChunk(val generation: Int, val data: ByteArray)

    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active.asStateFlow()

    private val _status = MutableStateFlow("বন্ধ")
    val status: StateFlow<String> = _status.asStateFlow()

    private val http = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private var socket: WebSocket? = null
    private var scope: CoroutineScope? = null
    private var recorder: AudioRecord? = null
    private var player: AudioTrack? = null
    private var playQueue = Channel<AudioChunk>(Channel.UNLIMITED)

    @Volatile private var generation = 0

    fun reportError(message: String) {
        _status.value = message
    }

    fun start() {
        if (_active.value) return
        if (apiKey.isBlank()) {
            _status.value = "API key নেই। GEMINI_API_KEY সেট করুন।"
            return
        }
        _active.value = true
        _status.value = "সংযোগ হচ্ছে..."

        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        playQueue = Channel(Channel.UNLIMITED)
        startPlayer()

        val request = Request.Builder().url(URL + apiKey).build()
        socket = http.newWebSocket(request, listener)
    }

    fun stop() {
        if (!_active.value) return
        _active.value = false
        generation++

        scope?.cancel()
        scope = null

        socket?.close(1000, null)
        socket = null

        try { recorder?.stop() } catch (e: Exception) { }
        recorder?.release()
        recorder = null

        playQueue.close()
        try { player?.stop() } catch (e: Exception) { }
        player?.release()
        player = null

        _status.value = "বন্ধ"
    }

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            val setup = JSONObject().put(
                "setup",
                JSONObject()
                    .put("model", MODEL)
                    .put(
                        "generationConfig",
                        JSONObject()
                            .put("responseModalities", JSONArray().put("AUDIO"))
                            .put(
                                "speechConfig",
                                JSONObject().put(
                                    "voiceConfig",
                                    JSONObject().put(
                                        "prebuiltVoiceConfig",
                                        JSONObject().put("voiceName", VOICE)
                                    )
                                )
                            )
                    )
                    .put(
                        "systemInstruction",
                        JSONObject().put(
                            "parts",
                            JSONArray().put(JSONObject().put("text", SYSTEM_PROMPT))
                        )
                    )
            )
            webSocket.send(setup.toString())
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            handleMessage(webSocket, text)
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            handleMessage(webSocket, bytes.utf8())
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            _status.value = "ত্রুটি: ${t.message ?: "অজানা সমস্যা"}"
            stop()
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            stop()
        }
    }

    private fun handleMessage(webSocket: WebSocket, raw: String) {
        val json = JSONObject(raw)

        if (json.has("setupComplete")) {
            _status.value = "লাইভ — কথা বলুন"
            startRecorder()
            sendGreeting(webSocket)
            return
        }

        val content = json.optJSONObject("serverContent") ?: return

        if (content.optBoolean("interrupted", false)) {
            generation++
            player?.pause()
            player?.flush()
            player?.play()
        }

        val parts = content.optJSONObject("modelTurn")?.optJSONArray("parts") ?: return
        for (i in 0 until parts.length()) {
            val inline = parts.getJSONObject(i).optJSONObject("inlineData") ?: continue
            val bytes = Base64.decode(inline.getString("data"), Base64.DEFAULT)
            playQueue.trySend(AudioChunk(generation, bytes))
        }
    }

    private fun sendGreeting(webSocket: WebSocket) {
        val msg = JSONObject().put(
            "clientContent",
            JSONObject()
                .put(
                    "turns",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put("parts", JSONArray().put(JSONObject().put("text", GREETING)))
                    )
                )
                .put("turnComplete", true)
        )
        webSocket.send(msg.toString())
    }

    private fun startPlayer() {
        val minBuf = AudioTrack.getMinBufferSize(
            OUTPUT_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(OUTPUT_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        track.play()
        player = track

        val queue = playQueue
        scope?.launch {
            for (chunk in queue) {
                if (chunk.generation != generation) continue
                track.write(chunk.data, 0, chunk.data.size)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startRecorder() {
        val minBuf = AudioRecord.getMinBufferSize(
            INPUT_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val rec = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(INPUT_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBuf, CHUNK_BYTES * 2))
            .build()

        rec.startRecording()
        recorder = rec

        scope?.launch {
            val buf = ByteArray(CHUNK_BYTES)
            while (_active.value && rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                val n = rec.read(buf, 0, buf.size)
                if (n > 0) {
                    val b64 = Base64.encodeToString(buf, 0, n, Base64.NO_WRAP)
                    val msg = JSONObject().put(
                        "realtimeInput",
                        JSONObject().put(
                            "mediaChunks",
                            JSONArray().put(
                                JSONObject()
                                    .put("mimeType", "audio/pcm;rate=16000")
                                    .put("data", b64)
                            )
                        )
                    )
                    socket?.send(msg.toString())
                }
            }
        }
    }
}
