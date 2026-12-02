package com.wisprflow.core

import com.wisprflow.core.audio.SAMPLE_RATE
import com.wisprflow.core.audio.Wav
import com.wisprflow.core.audio.quietestSplit
import com.wisprflow.core.models.Archive
import com.wisprflow.core.models.ArchiveType
import com.wisprflow.core.models.ModelCatalog
import com.wisprflow.core.models.ModelKind
import com.wisprflow.core.stt.RecognizerProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ModelsTest {
    private val sep = File.separator

    @Test fun stripTopHandlesDotSlashAndPlainArchives() {
        assertEquals("tokens.txt", Archive.stripTop("./sherpa-onnx-nemo-x/tokens.txt"))
        assertEquals("test_wavs${sep}0.wav", Archive.stripTop("sherpa-onnx-moonshine/test_wavs/0.wav"))
        assertNull(Archive.stripTop("./sherpa-onnx-nemo-x/"))
        assertNull(Archive.stripTop("README"))
    }

    @Test fun matchStemPicksExactStemAndPrefersInt8() {
        val parakeet = listOf("tokens.txt", "joiner.int8.onnx", "decoder.int8.onnx", "encoder.int8.onnx", "encoder.onnx")
        assertEquals("encoder.int8.onnx", RecognizerProvider.matchStem(parakeet, "encoder"))
        assertEquals("joiner.int8.onnx", RecognizerProvider.matchStem(parakeet, "joiner"))

        val moonshineV2 = listOf("encoder_model.ort", "decoder_model_merged.ort", "tokens.txt")
        assertEquals("encoder_model.ort", RecognizerProvider.matchStem(moonshineV2, "encoder_model"))
        assertNull(RecognizerProvider.matchStem(moonshineV2, "encoder"))

        val moonshineV1 = listOf("preprocess.onnx", "encode.int8.onnx", "uncached_decode.int8.onnx", "cached_decode.int8.onnx")
        assertEquals("cached_decode.int8.onnx", RecognizerProvider.matchStem(moonshineV1, "cached_decode"))
        assertEquals("encode.int8.onnx", RecognizerProvider.matchStem(moonshineV1, "encode"))
    }

    @Test fun bundledCatalogIsValid() {
        val f = listOf(File("src/main/assets/model_catalog.json"), File("core/src/main/assets/model_catalog.json")).first { it.exists() }
        val cat = ModelCatalog.parse(f.readText())
        assertTrue(cat.models.map { it.id }.toSet().size == cat.models.size)
        cat.models.forEach { m ->
            assertTrue("${m.id} sha", Regex("[0-9a-f]{64}").matches(m.sha256))
            assertTrue("${m.id} https", m.url.startsWith("https://"))
            m.requires.forEach { assertNotNull("${m.id} requires $it", cat.byId(it)) }
            if (m.archive == ArchiveType.NONE) assertNotNull("${m.id} fileName", m.fileName)
        }
        assertEquals(1, cat.ofKind(ModelKind.STT).count { it.recommended })
        assertNotNull(cat.byId("silero-vad"))
    }

    @Test fun wavRoundTrip() {
        val pcm = ShortArray(1600) { (it * 20).toShort() }
        val decoded = Wav.read(Wav.encodePcm16(pcm))
        assertEquals(SAMPLE_RATE, decoded.sampleRate)
        assertEquals(pcm.size, decoded.samples.size)
        assertEquals(pcm[100] / 32768f, decoded.samples[100], 1e-6f)
    }

    @Test fun quietestSplitFindsThePause() {
        val n = 20 * SAMPLE_RATE
        val x = FloatArray(n) { if (it in (15 * SAMPLE_RATE) until (15 * SAMPLE_RATE + SAMPLE_RATE / 2)) 0f else 0.3f }
        val split = quietestSplit(x, n, 12f, 20f)
        assertTrue(split in (15 * SAMPLE_RATE) until (15 * SAMPLE_RATE + SAMPLE_RATE / 2))
    }
}
