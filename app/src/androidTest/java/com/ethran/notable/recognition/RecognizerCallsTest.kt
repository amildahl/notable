package com.ethran.notable.recognition

import android.os.Parcel
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.onyx.android.sdk.hwr.service.HWRCommandArgs
import com.onyx.android.sdk.hwr.service.HWRInputArgs
import com.onyx.android.sdk.hwr.service.HWROutputArgs
import com.onyx.android.sdk.hwr.service.HWROutputCallback
import com.onyx.android.sdk.hwr.service.IHWRService
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

/** The calls against a stand-in for the firmware's service, which only a BOOX tablet has. */
@RunWith(AndroidJUnit4::class)
class RecognizerCallsTest {

    private class FakeService(private val respond: () -> HWROutputArgs) : IHWRService.Stub() {
        var input: ByteArray? = null

        override fun init(args: HWRInputArgs, forceReinit: Boolean, callback: HWROutputCallback) =
            callback.read(HWROutputArgs().apply { recognizerActivated = args.lang == "en_US" })

        override fun batchRecognize(pfd: ParcelFileDescriptor, callback: HWROutputCallback) {
            // The memory comes in whole pages, so with zeros after the input.
            input = ParcelFileDescriptor.AutoCloseInputStream(pfd.dup()).use { it.readBytes() }
            callback.read(respond())
        }

        override fun compileRecognizeText(text: String?, language: String?, callback: HWROutputCallback?) = Unit
        override fun openIncrementalRecognizer(args: HWRInputArgs?, callback: HWROutputCallback?) = Unit
        override fun execCommand(args: HWRInputArgs?, command: HWRCommandArgs?, callback: HWROutputCallback?) = Unit
        override fun closeRecognizer() = Unit
    }

    private fun answer(json: String) = HWROutputArgs().apply {
        val file = File.createTempFile("answer", ".json").apply { writeText(json) }
        pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val _ = file.delete()
    }

    @Test
    fun theServiceGetsTheInput_andItsTextIsReturned() = runBlocking {
        val input = ByteArray(10_000) { it.toByte() }
        val service = FakeService { answer("""{"result": {"label": "Zażółć\nmilk"}}""") }
        assertEquals("Zażółć\nmilk", RecognizerCalls.recognize(service, input))
        assertArrayEquals(input, service.input!!.copyOf(input.size))
    }

    /** An error must not pass for a page without text: that would be saved, and the page not read again. */
    @Test
    fun anErrorIsNotAnEmptyText() {
        val errors = listOf(
            { answer("""{"exception": {"cause": {"message": "no license"}}}""") },
            { HWROutputArgs().apply { hwrResult = "error" } },
            { HWROutputArgs() },
        )
        for (error in errors) {
            assertThrows(IOException::class.java) {
                runBlocking { RecognizerCalls.recognize(FakeService(error), byteArrayOf(1)) }
            }
        }
        assertThrows(IOException::class.java) { runBlocking { RecognizerCalls.init(FakeService(errors[2]), "xx", 1f, 1f) } }
    }

    /** The service reads these by position, with its own classes. */
    @Test
    fun theArgumentsAreParceledInTheServicesOrder() {
        val parcel = Parcel.obtain()
        try {
            HWRInputArgs().apply { lang = "pl_PL"; viewWidth = 3f; viewHeight = 4f }.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            assertEquals("com.onyx.android.sdk.hwr.bean.HWRInputData", parcel.readString())
            assertEquals(listOf("pl_PL", "Text", "Text"), List(3) { parcel.readString() })
            assertEquals(listOf(3f, 4f, 0f, 0f), List(4) { parcel.readFloat() })
            assertEquals("gesture, text, shape, incremental", listOf(0, 1, 0, 0), List(4) { parcel.readByte().toInt() })
            assertEquals(null, parcel.readString())
        } finally {
            parcel.recycle()
        }
    }
}
