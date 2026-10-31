package dev.borich.agydroid.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

sealed interface VoiceState {
    data object Idle : VoiceState
    data class Listening(val rmsDb: Float = 0f) : VoiceState
    data object Recognizing : VoiceState
    data class Error(val message: String, val errorCode: Int? = null) : VoiceState
}

class VoiceToTextManager(
    private val context: Context,
    var onPartialResult: ((String) -> Unit)? = null,
    var onFinalResult: ((String) -> Unit)? = null,
    var onErrorCallback: ((String) -> Unit)? = null
) : RecognitionListener {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null

    private val _state = MutableStateFlow<VoiceState>(VoiceState.Idle)
    val state: StateFlow<VoiceState> = _state.asStateFlow()

    private var isUsingFallback = false
    private var isStarted = false

    fun isAvailable(): Boolean {
        return SpeechRecognizer.isRecognitionAvailable(context)
    }

    fun startListening() {
        mainHandler.post {
            if (!isAvailable()) {
                val errorMsg = "распознавание речи недоступно"
                _state.value = VoiceState.Error(errorMsg)
                onErrorCallback?.invoke(errorMsg)
                resetErrorAfterDelay()
                return@post
            }

            isUsingFallback = false
            startListeningInternal()
        }
    }

    private fun startListeningInternal() {
        try {
            cleanupRecognizer()

            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
                setRecognitionListener(this@VoiceToTextManager)
            }

            val intent = createRecognizerIntent(useFallback = isUsingFallback)
            isStarted = true
            _state.value = VoiceState.Listening(0f)
            speechRecognizer?.startListening(intent)
        } catch (e: Exception) {
            val errorMsg = e.message ?: "ошибка запуска"
            _state.value = VoiceState.Error(errorMsg)
            onErrorCallback?.invoke(errorMsg)
            resetErrorAfterDelay()
            cleanupRecognizer()
        }
    }

    private fun createRecognizerIntent(useFallback: Boolean): Intent {
        val targetLocale = if (!useFallback) {
            Locale("ru", "RU")
        } else {
            Locale.getDefault()
        }

        return Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, targetLocale.toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, targetLocale.toLanguageTag())
            putExtra("android.speech.extra.EXTRA_ADDITIONAL_LANGUAGES", arrayOf(Locale.getDefault().toLanguageTag()))
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        }
    }

    fun stopListening() {
        mainHandler.post {
            try {
                if (isStarted) {
                    _state.value = VoiceState.Recognizing
                    speechRecognizer?.stopListening()
                }
            } catch (e: Exception) {
                cleanupRecognizer()
                _state.value = VoiceState.Idle
            }
        }
    }

    fun cancel() {
        mainHandler.post {
            try {
                speechRecognizer?.cancel()
            } finally {
                cleanupRecognizer()
                _state.value = VoiceState.Idle
            }
        }
    }

    fun destroy() {
        mainHandler.post {
            cleanupRecognizer()
            _state.value = VoiceState.Idle
        }
    }

    private fun cleanupRecognizer() {
        isStarted = false
        try {
            speechRecognizer?.destroy()
        } catch (_: Exception) {}
        speechRecognizer = null
    }

    private fun resetErrorAfterDelay(delayMs: Long = 2500L) {
        mainHandler.postDelayed({
            if (_state.value is VoiceState.Error) {
                _state.value = VoiceState.Idle
            }
        }, delayMs)
    }

    // --- RecognitionListener ---

    override fun onReadyForSpeech(params: Bundle?) {
        _state.value = VoiceState.Listening(0f)
    }

    override fun onBeginningOfSpeech() {
        _state.value = VoiceState.Listening(0f)
    }

    override fun onRmsChanged(rmsdB: Float) {
        if (_state.value is VoiceState.Listening) {
            _state.value = VoiceState.Listening(rmsdB)
        }
    }

    override fun onBufferReceived(buffer: ByteArray?) {}

    override fun onEndOfSpeech() {
        _state.value = VoiceState.Recognizing
    }

    override fun onError(error: Int) {
        // Fallback to system locale if language is not supported
        if (!isUsingFallback && (error == 12 || error == 13)) {
            isUsingFallback = true
            mainHandler.post { startListeningInternal() }
            return
        }

        cleanupRecognizer()
        val errorMsg = mapErrorCode(error)
        _state.value = VoiceState.Error(errorMsg, error)
        onErrorCallback?.invoke(errorMsg)
        resetErrorAfterDelay()
    }

    override fun onResults(results: Bundle?) {
        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
        val text = matches?.firstOrNull().orEmpty()
        cleanupRecognizer()
        _state.value = VoiceState.Idle
        if (text.isNotBlank()) {
            onFinalResult?.invoke(text)
        }
    }

    override fun onPartialResults(partialResults: Bundle?) {
        val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
        val text = matches?.firstOrNull().orEmpty()
        if (text.isNotBlank()) {
            onPartialResult?.invoke(text)
        }
    }

    override fun onEvent(eventType: Int, params: Bundle?) {}

    private fun mapErrorCode(errorCode: Int): String {
        return when (errorCode) {
            SpeechRecognizer.ERROR_AUDIO -> "ошибка записи аудио"
            SpeechRecognizer.ERROR_CLIENT -> "ошибка клиента"
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "нет разрешения на микрофон"
            SpeechRecognizer.ERROR_NETWORK -> "ошибка сети"
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "таймаут сети"
            SpeechRecognizer.ERROR_NO_MATCH -> "речь не распознана"
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "микрофон занят"
            SpeechRecognizer.ERROR_SERVER -> "ошибка сервера"
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "тишина"
            12 -> "язык не поддерживается"
            13 -> "языковой пакет недоступен"
            else -> "ошибка ($errorCode)"
        }
    }
}

@Composable
fun rememberVoiceToTextManager(
    onPartialResult: ((String) -> Unit)? = null,
    onFinalResult: ((String) -> Unit)? = null,
    onError: ((String) -> Unit)? = null
): VoiceToTextManager {
    val context = LocalContext.current
    val manager = remember {
        VoiceToTextManager(context = context.applicationContext)
    }

    manager.onPartialResult = onPartialResult
    manager.onFinalResult = onFinalResult
    manager.onErrorCallback = onError

    DisposableEffect(manager) {
        onDispose {
            manager.destroy()
        }
    }

    return manager
}
