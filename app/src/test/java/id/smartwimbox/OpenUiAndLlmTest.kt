package id.smartwimbox

import id.smartwimbox.data.llm.AnthropicClient
import id.smartwimbox.data.llm.EndpointPolicy
import id.smartwimbox.data.llm.LlmError
import id.smartwimbox.data.llm.LlmEvent
import id.smartwimbox.data.llm.LlmMessage
import id.smartwimbox.data.llm.OpenAiCompatClient
import id.smartwimbox.data.llm.Sse
import id.smartwimbox.domain.LocalScreens
import id.smartwimbox.ui.openui.OpenUIValidator
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LocalScreensTest {
    @Test fun allTemplatesParseWithoutErrors() {
        for ((name, src) in LocalScreens.all()) {
            val r = OpenUIValidator.check(src)
            assertTrue(r.ok, "$name: ${r.errors}\n$src")
        }
    }

    @Test fun promptExamplesParse() {
        val blocks = File("../prompts/examples.md").readText().split(Regex("""(?m)^---\s*$"""))
            .map { b -> b.lines().filterNot { it.trimStart().startsWith("#") }.joinToString("\n").trim() }
            .filter { it.isNotBlank() }
        assertTrue(blocks.size >= 6)
        for (b in blocks) assertTrue(OpenUIValidator.check(b).ok, "contoh prompt rusak: ${OpenUIValidator.check(b).errors}\n$b")
    }

    @Test fun quotingEscapes() {
        assertEquals("\"a\\\"b\\\\c\\n\"", LocalScreens.q("a\"b\\c\n"))
        assertTrue(OpenUIValidator.check(LocalScreens.clientDetail("x\") ; root = Notice(\"pwn")).ok)
    }

    @Test fun intentMatcher() {
        assertNotNull(LocalScreens.match("yg boros siapa"))
        assertNotNull(LocalScreens.match("Gimana kondisi router?"))
        assertTrue(LocalScreens.match("diagnosa sari")!!.contains("\"sari\""))
        assertNull(LocalScreens.match("batasi budi 30 mega sejam"))
    }
}

class PromptAssetTest {
    @Test fun promptHasNoMockDataInstruction() {
        for (f in listOf("openui-system-prompt.txt", "openui-system-prompt-edit.txt")) {
            val t = File("src/main/assets/$f").readText()
            assertFalse(t.contains("mock data", ignoreCase = true), "$f menyuruh model mengarang data")
            assertTrue(t.contains("plan_action"))
            assertTrue(t.length > 10_000)
        }
    }
}

class EndpointPolicyTest {
    @Test fun httpOnlyForPrivate() {
        assertNull(EndpointPolicy.validate("https://api.openai.com/v1"))
        assertNull(EndpointPolicy.validate("http://192.168.1.10:11434/v1"))
        assertNull(EndpointPolicy.validate("http://localhost:1234/v1"))
        assertNull(EndpointPolicy.validate("http://172.20.0.2/v1"))
        assertNotNull(EndpointPolicy.validate("http://api.example.com/v1"))
        assertNotNull(EndpointPolicy.validate("http://172.32.0.1/v1"))
        assertNotNull(EndpointPolicy.validate("bukan url"))
    }
}

class SseTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test fun splitsEvents() {
        val ev = Sse.events(sequenceOf(": ping", "data: a", "", "data: b", "data: c", "", "data: [DONE]", "")).toList()
        assertEquals(listOf("a", "b\nc", "[DONE]"), ev)
    }

    @Test fun openAiAndAnthropicDeltas() {
        assertEquals("hi", Sse.openAiDelta(json, """{"choices":[{"delta":{"content":"hi"}}]}"""))
        assertNull(Sse.openAiDelta(json, "[DONE]"))
        assertEquals("yo", Sse.anthropicDelta(json, """{"type":"content_block_delta","delta":{"type":"text_delta","text":"yo"}}"""))
        assertNull(Sse.anthropicDelta(json, """{"type":"message_start"}"""))
    }
}

class LlmClientTest {
    private val http = OkHttpClient()

    @Test fun openAiStreamsAndSendsBearer() = runBlocking<Unit> {
        MockWebServer().use { s ->
            s.enqueue(
                MockResponse.Builder().addHeader("Content-Type", "text/event-stream")
                    .body("data: {\"choices\":[{\"delta\":{\"content\":\"root = \"}}]}\n\ndata: {\"choices\":[{\"delta\":{\"content\":\"Answer([])\"}}]}\n\ndata: [DONE]\n\n").build(),
            )
            s.start()
            val c = OpenAiCompatClient(http, s.url("/v1").toString(), "sk-test", "m")
            val ev = c.stream("sys", listOf(LlmMessage("user", "hi"))).toList()
            val text = ev.filterIsInstance<LlmEvent.Delta>().joinToString("") { it.text }
            assertEquals("root = Answer([])", text)
            assertTrue(ev.last() is LlmEvent.Done)
            val req = s.takeRequest()
            assertEquals("/v1/chat/completions", req.url.encodedPath)
            assertEquals("Bearer sk-test", req.headers["Authorization"])
        }
    }

    @Test fun anthropicHeadersAndErrors() = runBlocking<Unit> {
        MockWebServer().use { s ->
            s.enqueue(MockResponse.Builder().code(401).body("{\"error\":\"bad key\"}").build())
            s.start()
            val c = AnthropicClient(http, s.url("/").toString(), "ak", "m")
            val e = assertFailsWith<LlmError> { c.stream("sys", listOf(LlmMessage("user", "hi"))).toList() }
            assertEquals(LlmError.Kind.Auth, e.kind)
            val req = s.takeRequest()
            assertEquals("/v1/messages", req.url.encodedPath)
            assertEquals("ak", req.headers["x-api-key"])
            assertNotNull(req.headers["anthropic-version"])
        }
    }

    @Test fun rateLimitAndModelNotFound() {
        assertEquals(LlmError.Kind.RateLimit, LlmError.fromHttp(429, "").kind)
        assertEquals(LlmError.Kind.ModelNotFound, LlmError.fromHttp(404, "").kind)
    }
}
