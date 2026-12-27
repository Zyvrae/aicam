package io.github.zyvrae.aicam.engine.live

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import io.github.zyvrae.aicam.engine.Ears
import io.github.zyvrae.aicam.engine.Heard

/** The phone's own speech recognition. On the phone itself where it can, since Android 12. We never hold any sound. */
class PhoneEars(private val context: Context, private val ask: (then: (Boolean) -> Unit) -> Unit) : Ears {
    private var one: SpeechRecognizer? = null
    /** On-device was offered, but not for this language. */
    private var tooHard = false
    private val here get() = Build.VERSION.SDK_INT >= 31 && !tooHard && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    override val able get() = here || SpeechRecognizer.isRecognitionAvailable(context)
    override val private get() = here

    override fun allow(then: (Boolean) -> Unit) = if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) then(true) else ask(then)

    override fun listen(words: (String) -> Unit, end: (Heard) -> Unit) {
        drop()
        val local = here
        val ears = try { if (local && Build.VERSION.SDK_INT >= 31) SpeechRecognizer.createOnDeviceSpeechRecognizer(context) else SpeechRecognizer.createSpeechRecognizer(context) }
        catch (e: RuntimeException) { end(Heard.Nothing("The phone can't listen now")); return }
        one = ears
        var last = ""
        fun done(h: Heard) { if (one === ears) { drop(); end(h) } }
        fun best(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
        ears.setRecognitionListener(object : RecognitionListener {
            override fun onPartialResults(b: Bundle?) { best(b).takeIf { it.isNotEmpty() && one === ears }?.let { last = it; words(it) } }
            override fun onResults(b: Bundle?) { val text = best(b).ifEmpty { last }; done(if (text.isEmpty()) Heard.Nothing("I heard no words") else Heard.Said(text)) }
            override fun onError(error: Int) = done(
                when {
                    // The language is not on this phone.
                    local && error in listOf(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE) -> { tooHard = true; Heard.NotHere }
                    // What was understood until then still counts.
                    last.isNotEmpty() -> Heard.Said(last)
                    error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> Heard.Nothing("I heard no words")
                    error == SpeechRecognizer.ERROR_NETWORK || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> Heard.Nothing("No connection for listening")
                    error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> Heard.Nothing("The microphone is not allowed")
                    else -> Heard.Nothing("The phone can't listen now")
                },
            )
            override fun onReadyForSpeech(b: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(db: Float) = Unit
            override fun onBufferReceived(b: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(type: Int, b: Bundle?) = Unit
        })
        ears.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true).putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName),
        )
    }

    override fun stop() { one?.stopListening() }
    override fun drop() { val was = one ?: return; one = null; was.cancel(); was.destroy() }
}
