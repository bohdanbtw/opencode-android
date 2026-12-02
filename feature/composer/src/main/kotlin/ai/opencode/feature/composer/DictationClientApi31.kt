package ai.opencode.feature.composer

import ai.opencode.core.log.AppLog
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.ModelDownloadListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.RequiresApi
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Languages the speech service reports, as strings so the code around it names no newer type. */
data class DictationLanguages(
    val installedOnDevice: List<String>,
    val pendingOnDevice: List<String>,
    val supportedOnDevice: List<String>,
    val online: List<String>,
)

/**
 * Speech-recognition calls newer than Android 9, in a class of its own: the runtime rejects a method
 * that names a type the device doesn't have when that method runs, guard or no guard, so
 * [SpeechSetup] and [LoadedSpeech] keep to types Android 9 has and read anything newer through here.
 * Nothing here may run before the API level its name gives, and [SpeechSetup] only reaches it under a
 * `Build.VERSION.SDK_INT` check.
 */
internal object DictationClientApi31 {
    private val mainExecutor = Executor(Handler(Looper.getMainLooper())::post)
    private val installing = Mutex()

    /** Whether the device offers an on-device recognizer (Android 12 and newer). */
    @RequiresApi(Build.VERSION_CODES.S)
    suspend fun isOnDeviceAvailable(context: Context): Boolean = withContext(Dispatchers.Main) {
        SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
    }

    /** The on-device recognizer. */
    @RequiresApi(Build.VERSION_CODES.S)
    suspend fun onDeviceRecognizer(context: Context): SpeechRecognizer = withContext(Dispatchers.Main) {
        SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
    }

    /** What the recognizer supports, or null when the device can't say (Android 13 and newer). */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    suspend fun languages(context: Context, onDevice: Boolean): DictationLanguages? =
        withContext(Dispatchers.Main) {
            val recognizer =
                if (onDevice) SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                else SpeechRecognizer.createSpeechRecognizer(context)
            try {
                suspendCancellableCoroutine { continuation ->
                    recognizer.checkRecognitionSupport(
                        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH),
                        mainExecutor,
                        object : RecognitionSupportCallback {
                            override fun onSupportResult(support: RecognitionSupport) {
                                if (continuation.isActive) continuation.resume(read(support))
                            }

                            override fun onError(error: Int) {
                                if (continuation.isActive) continuation.resume(null)
                            }
                        },
                    )
                }
            } finally {
                recognizer.destroy()
            }
        }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun read(support: RecognitionSupport) = DictationLanguages(
        installedOnDevice = support.installedOnDeviceLanguages.orEmpty(),
        pendingOnDevice = support.pendingOnDeviceLanguages.orEmpty(),
        supportedOnDevice = support.supportedOnDeviceLanguages.orEmpty(),
        online = support.onlineLanguages.orEmpty(),
    )

    /**
     * Downloads [language]'s on-device model: true installed, null scheduled (the system asked the
     * user, so poll [awaitInstalled]), false when it won't be there. Android 13 has no download
     * listener, so there the wait is [awaitInstalled]; Android 12 has no way to ask at all.
     */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    suspend fun install(context: Context, language: String): Boolean? = installing.withLock {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return@withLock false
        withContext(Dispatchers.Main) {
            val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            try {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    recognizer.triggerModelDownload(intent)
                    null
                } else {
                    awaitModelDownload { listener -> recognizer.triggerModelDownload(intent, mainExecutor, listener) }
                }
            } finally {
                recognizer.destroy()
            }
        }
    }

    /**
     * A scheduled download of [language]'s model (the system asked the user, then downloads it):
     * waits while dictation shows Preparing for it to be installed. False if it stops being pending
     * (declined or failed) after [INSTALL_GRACE].
     */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    suspend fun awaitInstalled(context: Context, language: String): Boolean {
        val started = SystemClock.uptimeMillis()
        while (true) {
            val elapsed = (SystemClock.uptimeMillis() - started).milliseconds
            delay(INSTALL_POLL)
            val languages = languages(context, onDevice = true) ?: break
            if (languages.installedOnDevice.any { it.equals(language, ignoreCase = true) }) {
                AppLog.voice.info("dictation_language_installed waited=${elapsed.inWholeMilliseconds}ms")
                return true
            }
            val pending = languages.pendingOnDevice.any { it.equals(language, ignoreCase = true) }
            if (!pending && elapsed > INSTALL_GRACE) break
        }
        AppLog.voice.notice("dictation_language_not_installed")
        return false
    }

    /** The install, then the wait for a scheduled one, bounded by [INSTALL_WAIT]. */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    suspend fun installAndSettle(context: Context, language: String): Boolean =
        withTimeoutOrNull(INSTALL_WAIT) { install(context, language) ?: awaitInstalled(context, language) } == true

    private val INSTALL_POLL: Duration = 1.seconds
    private val INSTALL_GRACE: Duration = 15.seconds
    private val INSTALL_WAIT: Duration = 5.minutes
}

/**
 * Waits for a model download the recognizer was asked for. The service can retain the listener after
 * `destroy()`: detach the waiting press even if it never calls back. Android 14 and newer.
 */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
internal suspend fun awaitModelDownload(trigger: (ModelDownloadListener) -> Unit): Boolean? {
    val result = CompletableDeferred<Boolean?>(currentCoroutineContext()[Job])
    try {
        trigger(object : ModelDownloadListener {
            override fun onProgress(completedPercent: Int) = Unit
            override fun onSuccess() { result.complete(true) }
            override fun onScheduled() { result.complete(null) }
            override fun onError(error: Int) {
                if (result.complete(false)) AppLog.voice.error("Couldn’t install the dictation language ($error)")
            }
        })
        return result.await()
    } finally {
        result.cancel()
    }
}
