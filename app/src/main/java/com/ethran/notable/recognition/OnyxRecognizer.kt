package com.ethran.notable.recognition

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.MemoryFile
import android.os.ParcelFileDescriptor
import com.ethran.notable.data.db.Stroke
import com.ethran.notable.di.IoDispatcher
import com.ethran.notable.editor.utils.DeviceCompat
import com.onyx.android.sdk.hwr.service.HWRInputArgs
import com.onyx.android.sdk.hwr.service.HWROutputArgs
import com.onyx.android.sdk.hwr.service.HWROutputCallback
import com.onyx.android.sdk.hwr.service.IHWRService
import dagger.hilt.android.qualifiers.ApplicationContext
import io.shipbook.shipbooksdk.ShipBook
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.FileDescriptor
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.seconds

private val SERVICE = ComponentName("com.onyx.android.ksync", "com.onyx.android.ksync.service.KHwrService")

private val CONNECT_TIMEOUT = 5.seconds
private val INIT_TIMEOUT = 10.seconds
private val RECOGNIZE_TIMEOUT = 20.seconds

/** The view the recognizer is told about, a BOOX screen in page pixels, unless the ink needs a larger one. */
private const val VIEW_WIDTH = 1404f
private const val VIEW_HEIGHT = 1872f

/**
 * The MyScript engine in the firmware of BOOX tablets, a service reached over AIDL; nothing leaves the device.
 *
 * How to talk to it was worked out in github.com/jdkruzr/aragonite (GPL-3.0). Ported from there by way of
 * github.com/ivanlee1999/notable by Yifan Li (GPL-3.0). The service is not documented: a firmware update may change it.
 */
@Singleton
class OnyxRecognizer @Inject constructor(
    @param:ApplicationContext private val context: Context,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : HandwritingRecognizer {
    private val log = ShipBook.getLogger("OnyxRecognizer")

    /** What the service's one recognizer is set up for. */
    private data class Setup(val language: String, val viewWidth: Float, val viewHeight: Float)

    private class Connection : ServiceConnection {
        val service = CompletableDeferred<IHWRService?>()

        @Volatile
        var isLost = false

        /** Null until the service has a recognizer. */
        var setup: Setup? = null

        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            val _ = service.complete(IHWRService.Stub.asInterface(binder))
        }

        override fun onServiceDisconnected(name: ComponentName) {
            isLost = true
        }

        override fun onBindingDied(name: ComponentName) {
            isLost = true
        }

        override fun onNullBinding(name: ComponentName) {
            val _ = service.complete(null)
        }
    }

    // One page at a time: the service has a single recognizer. Also guards [connection].
    private val mutex = Mutex()
    private var connection: Connection? = null

    override val isAvailable: Boolean by lazy {
        try {
            DeviceCompat.isOnyxDevice &&
                    context.packageManager.resolveService(Intent().setComponent(SERVICE), 0) != null
        } catch (e: RuntimeException) {
            log.w("Could not look for the recognition service: ${e.message}")
            false
        }
    }

    override suspend fun recognize(strokes: List<Stroke>, language: String): String? {
        val chunks = InkChunks.of(strokes.filter { it.points.isNotEmpty() }, VIEW_HEIGHT)
        if (chunks.isEmpty()) return ""
        return mutex.withLock {
            attempt {
                val service = connect()
                chunks.map { recognize(service, it, language).trim() }.filter { it.isNotEmpty() }.joinToString("\n")
            }.also { if (it == null) disconnect() }
        }
    }

    override suspend fun release() = mutex.withLock { disconnect() }

    /** Null on any failure of the service, a stranger's code: it must not take the app down. */
    private suspend fun attempt(block: suspend () -> String): String? = try {
        withContext(ioDispatcher) { block() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log.w("Recognition failed: ${e.message}")
        null
    }

    private suspend fun connect(): IHWRService {
        connection?.let { if (it.isLost) disconnect() }
        val current = connection ?: Connection().also {
            connection = it
            val bound = context.bindService(Intent().setComponent(SERVICE), it, Context.BIND_AUTO_CREATE)
            if (!bound) throw IOException("the service can't be bound")
        }
        return withTimeoutOrNull(CONNECT_TIMEOUT) { current.service.await() } ?: throw IOException("no connection")
    }

    private fun disconnect() {
        val old = connection ?: return
        connection = null
        try {
            // Its recognizer is made anew for the next connection.
            if (old.setup != null && !old.isLost) old.service.getCompleted()?.closeRecognizer()
        } catch (e: Exception) {
            log.w("Could not close the recognizer: ${e.message}")
        }
        // To be done even if binding failed.
        try {
            context.unbindService(old)
        } catch (e: IllegalArgumentException) {
            log.w("Was not bound: ${e.message}")
        }
    }

    private suspend fun recognize(service: IHWRService, chunk: InkChunk, language: String): String {
        val setup = Setup(language, maxOf(VIEW_WIDTH, chunk.width), maxOf(VIEW_HEIGHT, chunk.height))
        val current = connection
        if (current?.setup != setup) {
            current?.setup = null
            RecognizerCalls.init(service, setup.language, setup.viewWidth, setup.viewHeight)
            current?.setup = setup
        }
        return RecognizerCalls.recognize(
            service, RecognizerInput.encode(chunk, setup.viewWidth, setup.viewHeight, language)
        )
    }
}

/** The calls to the service, each waiting for its answer. They throw if there is none, or it is an error. */
internal object RecognizerCalls {

    suspend fun init(service: IHWRService, language: String, viewWidth: Float, viewHeight: Float) {
        val args = HWRInputArgs().apply {
            lang = language
            recognizerType = RECOGNIZER_ON_SCREEN
            this.viewWidth = viewWidth
            this.viewHeight = viewHeight
        }
        val isActive = CompletableDeferred<Boolean>()
        service.init(args, true, answer(isActive) { it?.recognizerActivated == true })
        val result = withTimeoutOrNull(INIT_TIMEOUT) { isActive.await() } ?: throw IOException("no answer to init")
        if (!result) throw IOException("no recognizer for $language")
    }

    suspend fun recognize(service: IHWRService, input: ByteArray): String {
        val text = CompletableDeferred<String>()
        sharedMemory(input).use { memory ->
            service.batchRecognize(memory, answer(text, ::readText))
            return withTimeoutOrNull(RECOGNIZE_TIMEOUT) { text.await() } ?: throw IOException("no answer")
        }
    }

    private fun <T> answer(result: CompletableDeferred<T>, read: (HWROutputArgs?) -> T) =
        object : HWROutputCallback.Stub() {
            override fun read(args: HWROutputArgs?) {
                try {
                    val _ = result.complete(read(args))
                } catch (e: Exception) {
                    val _ = result.completeExceptionally(e)
                }
            }
        }

    /** Text comes as JSON in a file; what is in the answer itself is an error. */
    private fun readText(answer: HWROutputArgs?): String {
        val file = answer?.pfd
        val error = answer?.hwrResult
        if (!error.isNullOrBlank()) {
            file?.close()
            throw IOException("the service answered ${error.take(MAX_ERROR_LENGTH)}")
        }
        if (file == null) throw IOException("an empty answer")
        val json = JSONObject(ParcelFileDescriptor.AutoCloseInputStream(file).use { it.readBytes().decodeToString() })
        json.optJSONObject("exception")?.let {
            val cause = it.optJSONObject("cause") ?: it
            throw IOException("the service answered ${cause.optString("message").take(MAX_ERROR_LENGTH)}")
        }
        return (json.optJSONObject("result") ?: json).optString("label")
    }

    /** The service takes its input as shared memory only. */
    private fun sharedMemory(data: ByteArray): ParcelFileDescriptor {
        val file = MemoryFile("hwr_input", data.size)
        try {
            file.writeBytes(data, 0, 0, data.size)
            // Hidden. The Onyx SDK gets it the same way, and the app lifts the restriction for it (NotableApp).
            val descriptor = MemoryFile::class.java.getDeclaredMethod("getFileDescriptor").invoke(file)
            return ParcelFileDescriptor.dup(descriptor as FileDescriptor)
        } finally {
            file.close()
        }
    }

    private const val MAX_ERROR_LENGTH = 200
}
