package com.cleo.cleos.ai

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The OpenAI shape is not the only shape: a relay that translates to another provider's own
 * format can turn a whole request down over `content: null` or `reasoning_content` and say only
 * that the upstream rejected it. What is checked here is that a tool turn goes out without what
 * the model cannot use, and that a refusal walks [ChatShape]'s ladder instead of being handed to
 * the person.
 */
class ChatShapeTest {
    private val tool = ToolSpecs.addTodo

    private fun called(reasoning: String? = null) = listOf(
        ApiMessage("system", "sys"),
        ApiMessage("user", "记一下"),
        ApiMessage("assistant", "", toolCalls = listOf(ToolCall("call_1", tool.name, "{}")), reasoning = reasoning),
        ApiMessage("tool", "记下了", toolCallId = "call_1"),
    )

    private fun body(model: String, messages: List<ApiMessage> = called("想过一下"), thinking: Boolean? = null, shape: Int = ChatShape.FULL) =
        requestBody(model, messages, listOf(tool), thinking = thinking, shape = shape)

    @Test
    fun aToolTurnNoLongerCarriesThinkingTheModelCannotUse() {
        val anthropic = body("claude-opus-5-5").assistant()
        assertFalse("reasoning_content" in anthropic)
        // Whatever else is left of the canonical shape: the call itself, with nothing said.
        assertEquals(tool.name, anthropic["tool_calls"]!!.jsonArray.single().jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content)
    }

    @Test
    fun aModelThatAsksForItsThinkingBackStillGetsIt() {
        val deepseek = body("deepseek-v4-flash", thinking = true).assistant()
        assertEquals("想过一下", deepseek["reasoning_content"]!!.jsonPrimitive.content)
    }

    @Test
    fun aReasoningFieldOnlyGoesBackToAModelThatAsksForIt() {
        // Anthropic 形状的中转会把 reasoning_content 当成不支持的输入，整条请求退回。
        assertFalse("reasoning_content" in body("claude-opus-5-5").assistant())
    }

    @Test
    fun anEmptyToolResultStillSaysSomething() {
        val out = requestBody("m", listOf(ApiMessage("tool", "", toolCallId = "c")), emptyList())
        assertTrue((out["messages"]!!.jsonArray.single().jsonObject["content"]!!.jsonPrimitive.content).isNotBlank())
    }

    @Test
    fun theLeanShapeStatesAnEmptyTurnAsEmptyWordsInsteadOfNull() {
        assertEquals("", body("claude-opus-5-5", shape = ChatShape.LEAN).assistant()["content"]!!.jsonPrimitive.content)
    }

    @Test
    fun theFlatShapeWritesToolTurnsAsPlainWords() {
        val flat = ChatShape.flatToolTurn(called())
        assertTrue(flat.none { it.role == "tool" })
        assertTrue(flat.none { it.toolCalls.isNotEmpty() })
        // The call is still readable, and the result follows in the person's own turn.
        assertTrue(flat.any { it.role == "assistant" && tool.name in it.content })
        assertTrue(flat.any { it.role == "user" && "记下了" in it.content })
        // Two turns of one role in a row would be the next thing such a relay refused.
        assertTrue(flat.zipWithNext().none { (a, b) -> a.role == b.role && a.role != "system" })
    }

    @Test
    fun theLeanShapeLeavesThinkingsSwitchOutToo() {
        // A relay that refuses one part of the shape usually refuses the switch that asks for
        // thinking as well; asking again with it is asking the same question.
        val lean = body("deepseek-v4-flash", thinking = true, shape = ChatShape.LEAN)
        assertFalse(lean.containsKey("thinking"))
        assertFalse("reasoning_content" in lean.assistant())
    }

    @Test
    fun onceTheToolTurnsAreWordsTheToolsAreNotOffered() {
        // Handing a tool list to a relay that cannot read a tool turn is what it declined.
        assertFalse(body("claude-opus-5-5", shape = ChatShape.FLAT).containsKey("tools"))
        assertFalse(body("claude-opus-5-5", shape = ChatShape.BARE).containsKey("tools"))
        assertTrue(body("claude-opus-5-5", shape = ChatShape.LEAN).containsKey("tools"))
    }

    @Test
    fun theBareShapeKeepsOnlyTheSystemPromptAndTheLastWord() {
        val bare = ChatShape.bare(called())
        assertEquals(listOf("system", "user"), bare.map { it.role })
        assertEquals("记一下", bare.last().content)
    }

    @Test
    fun aDeclineThatNeverLetsUpWalksToTheBarestShapeAndThenGivesUp() = runBlocking {
        val bodies = mutableListOf<JsonObject>()
        val logs = mutableListOf<String>()
        val c = client(mutableListOf(
            400 to opaqueRefusal, 400 to opaqueRefusal, 400 to opaqueRefusal, 400 to opaqueRefusal,
        ), bodies, logs)
        val route = ApiEndpoint("https://relay.invalid", "synthetic-key", "claude-opus-5-5")
        runCatching { c.stream(route, called("想过一下"), listOf(tool)).toList() }

        assertEquals(4, bodies.size)
        assertTrue(logs.any { "shapeRetry=flat" in it })
        assertTrue(logs.any { "shapeRetry=bare" in it })
        // The last one is what any endpoint can read: the system prompt and the last words.
        assertEquals(2, bodies.last()["messages"]!!.jsonArray.size)
        assertFalse(bodies.last().containsKey("tools"))
    }

    private fun JsonObject.assistant() =
        (this["messages"] as kotlinx.serialization.json.JsonArray).map { it.jsonObject }
            .single { it["role"]!!.jsonPrimitive.content == "assistant" }

    private fun client(responses: MutableList<Pair<Int, String>>, bodies: MutableList<JsonObject>, logs: MutableList<String>) = ChatClient(
        OkHttpClient.Builder().addInterceptor { chain ->
            val buffer = okio.Buffer()
            chain.request().body!!.writeTo(buffer)
            bodies += Json.parseToJsonElement(buffer.readUtf8()).jsonObject
            val (code, content) = responses.removeAt(0)
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
                .body(content.toResponseBody()).build()
        }.build(),
        diagnostic = { logs += it },
    )

    /** The relay's own words when it declines a shape: no field, no part, nothing to act on but less. */
    private val opaqueRefusal = """{"detail":{"code":"upstream_invalid_request","message":"The upstream rejected the request. Check the configured provider/model supports the submitted inputs and try again."}}"""

    @Test
    fun aRefusedToolTurnIsAskedAgainWithLessOfTheShape() = runBlocking {
        val bodies = mutableListOf<JsonObject>()
        val logs = mutableListOf<String>()
        val c = client(mutableListOf(400 to opaqueRefusal, 200 to "data: [DONE]\n\n"), bodies, logs)
        val route = ApiEndpoint("https://relay.invalid", "synthetic-key", "claude-opus-5-5")
        c.stream(route, called("想过一下"), listOf(tool)).toList()

        assertEquals(2, bodies.size)
        assertTrue(bodies[0].assistant().containsKey("reasoning_content").not())
        assertEquals("", bodies[1].assistant()["content"]!!.jsonPrimitive.content)
        assertTrue(logs.any { "shapeRetry=lean" in it })
        assertTrue(logs.any { "status=400" in it })
    }

    @Test
    fun aPlainTurnWithNothingToDropIsAskedAgainAsItWasExactlyOnce() = runBlocking {
        // What 0.43.53's diagnostics show: the same request, tools and thinking refused at
        // 14:36 and answered at 14:40. A refusal that names nothing gets one more ask, and the
        // second no is the person's answer to hear.
        val bodies = mutableListOf<JsonObject>()
        val logs = mutableListOf<String>()
        val c = client(mutableListOf(400 to opaqueRefusal, 400 to opaqueRefusal), bodies, logs)
        val route = ApiEndpoint("https://relay.invalid", "synthetic-key", "claude-opus-5-5")
        runCatching { c.stream(route, listOf(ApiMessage("user", "你好")), emptyList()).toList() }

        assertEquals(2, bodies.size)
        assertEquals("the same bytes, not a smaller request", bodies[0], bodies[1])
        assertTrue(logs.any { "sameRetry=once" in it })
        assertTrue("nothing to step down from", logs.none { "shapeRetry" in it })
    }

    @Test
    fun theSecondAskIsTheOneThatCanSucceed() = runBlocking {
        val bodies = mutableListOf<JsonObject>()
        val logs = mutableListOf<String>()
        val c = client(mutableListOf(400 to opaqueRefusal, 200 to "data: [DONE]\n\n"), bodies, logs)
        val route = ApiEndpoint("https://relay.invalid", "synthetic-key", "claude-opus-5-5")
        c.stream(route, listOf(ApiMessage("user", "你好")), emptyList()).toList()

        assertEquals(2, bodies.size)
        assertTrue(logs.any { "status=400" in it })
    }

    @Test
    fun aPlainTurnThatCarriesThinkingIsAskedWithoutItFirst() = runBlocking {
        // The switch is the first thing a relay in front of Claude turns down, and dropping it
        // is cheaper than asking the same question twice.
        val bodies = mutableListOf<JsonObject>()
        val logs = mutableListOf<String>()
        val c = client(mutableListOf(400 to opaqueRefusal, 200 to "data: [DONE]\n\n"), bodies, logs)
        val route = ApiEndpoint("https://relay.invalid", "synthetic-key", "claude-opus-5-5")
        c.stream(route, listOf(ApiMessage("user", "你好")), emptyList(), thinking = true).toList()

        assertEquals(2, bodies.size)
        assertTrue(bodies[0].containsKey("thinking"))
        assertFalse("the switch is gone", bodies[1].containsKey("thinking"))
        assertTrue(logs.any { "shapeRetry=lean" in it })
    }

    @Test
    fun aRefusalThatNamesItsTroubleIsNotAskedAgain() = runBlocking {
        // "invalid request" with a reason attached: a smaller request would fail the same way,
        // and the wait would be the only thing added.
        val named = """{"error":{"message":"invalid request: the model `gpt-9` does not exist","type":"invalid_request_error"}}"""
        val bodies = mutableListOf<JsonObject>()
        val logs = mutableListOf<String>()
        val c = client(mutableListOf(400 to named, 400 to named), bodies, logs)
        val route = ApiEndpoint("https://relay.invalid", "synthetic-key", "gpt-9")
        runCatching { c.stream(route, listOf(ApiMessage("user", "你好")), emptyList()).toList() }

        assertEquals(1, bodies.size)
        assertTrue(logs.none { "shapeRetry" in it || "sameRetry" in it })
    }
}
