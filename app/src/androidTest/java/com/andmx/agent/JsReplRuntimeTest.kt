package com.andmx.agent

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class JsReplRuntimeTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val json = Json { ignoreUnknownKeys = true }

    @After
    fun tearDown() {
        JsReplRuntime.dispose("test-session")
        JsReplRuntime.dispose("test-session-2")
    }

    @Test fun programRunsBranchesAndCommitsOnlySuccessfulState() = runBlocking {
        val repo = com.andmx.data.ConversationRepository(context)
        val id = repo.createConversation("/root", "program test")
        try {
            kotlinx.coroutines.withTimeout(30000) {
                val calls = java.util.concurrent.ConcurrentLinkedQueue<String>()
                fun program() = ProgramTool(context, id) {
                    calls.add(it.function.name)
                    ToolResult(if (it.function.name == "Glob") "file" else "line")
                }
                fun input(body: String) = json.parseToJsonElement(body).jsonObject
                val source = """{"code":"let n=load('n')||0; if(await tool('Glob',{})){const rows=await Promise.all([1,2].map(i=>tool('Read',{i}))); for(const r of rows) if(r==='line') n++;} store('n',n); return n","save":"scan"}"""
                assertEquals("2", program().execute(input(source)).output)
                assertTrue(program().execute(input("""{"code":"store('n',90);throw Error('cancel')"}""")).isError)
                assertEquals("4", program().execute(input("""{"run":"scan"}""")).output)
                val denied = runCatching { program().execute(input("""{"code":"return await tool('Write',{})"}""")) }
                assertTrue(denied.isFailure || denied.getOrThrow().isError)
                assertEquals(listOf("Glob", "Read", "Read", "Glob", "Read", "Read"), calls.toList())
                assertEquals(null, kotlinx.coroutines.withTimeoutOrNull(400) {
                    program().execute(input("""{"code":"await new Promise(()=>{})"}"""))
                })
            }
        } finally {
            repo.delete(id)
        }
    }

    @Test
    fun evalCapturesConsoleLogs() = runBlocking {
        val out = JsReplRuntime.eval("test-session", context, "console.log('hi'); 40+2", 10_000)
        val obj = json.parseToJsonElement(out).jsonObject
        assertEquals("42", obj["result"]!!.jsonPrimitive.content)
        assertEquals(listOf("hi"), obj["logs"]!!.jsonArray.map { it.jsonPrimitive.content })
    }

    @Test
    fun windowStatePersistsAcrossCalls() = runBlocking {
        JsReplRuntime.eval("test-session", context, "window.__kept = 123; function addOne(x){return x+1}; 'ok'", 10_000)
        val out = JsReplRuntime.eval("test-session", context, "addOne(window.__kept)", 10_000)
        val obj = json.parseToJsonElement(out).jsonObject
        assertEquals("124", obj["result"]!!.jsonPrimitive.content)
    }

    @Test
    fun resetClearsWindowState() = runBlocking {
        JsReplRuntime.eval("test-session", context, "window.__kept = 123; 'ok'", 10_000)
        JsReplRuntime.reset("test-session")
        val out = JsReplRuntime.eval("test-session", context, "String(window.__kept)", 10_000)
        val obj = json.parseToJsonElement(out).jsonObject
        assertEquals("undefined", obj["result"]!!.jsonPrimitive.content)
    }

    @Test
    fun sessionsAreIsolated() = runBlocking {
        JsReplRuntime.eval("test-session", context, "window.__iso = 'a'; 'ok'", 10_000)
        val out = JsReplRuntime.eval("test-session-2", context, "String(window.__iso)", 10_000)
        val obj = json.parseToJsonElement(out).jsonObject
        assertEquals("undefined", obj["result"]!!.jsonPrimitive.content)
    }

    @Test
    fun exceptionsReturnNameMessageStackAndLogs() = runBlocking {
        val out = JsReplRuntime.eval("test-session", context, "console.warn('before'); throw new TypeError('boom')", 10_000)
        val obj = json.parseToJsonElement(out).jsonObject
        val err = obj["error"]!!.jsonObject
        assertEquals("TypeError", err["name"]!!.jsonPrimitive.content)
        assertEquals("boom", err["message"]!!.jsonPrimitive.content)
        assertTrue(err.containsKey("stack"))
        assertEquals(listOf("before"), obj["logs"]!!.jsonArray.map { it.jsonPrimitive.content })
    }

    @Test
    fun circularObjectsSerializeSafely() = runBlocking {
        val out = JsReplRuntime.eval(
            "test-session",
            context,
            "var a = {}; a.self = a; a",
            10_000,
        )
        val obj = json.parseToJsonElement(out).jsonObject
        assertTrue(obj["result"]!!.jsonPrimitive.content.contains("[Circular]"))
    }

    @Test
    fun promiseResultAndLogsAreCaptured() = runBlocking {
        val out = JsReplRuntime.eval(
            "test-session",
            context,
            "console.log('sync'); Promise.resolve().then(function(){console.log('micro'); return 7})",
            10_000,
        )
        val obj = json.parseToJsonElement(out).jsonObject
        assertEquals("7", obj["result"]!!.jsonPrimitive.content)
        val logs = obj["logs"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertTrue(logs.contains("sync"))
        assertTrue(logs.contains("micro"))
    }

    @Test
    fun timerLogsAreCapturedWithinGrace() = runBlocking {
        val out = JsReplRuntime.eval(
            "test-session",
            context,
            "setTimeout(function(){console.log('timer fired')}, 50); 'scheduled'",
            10_000,
        )
        val obj = json.parseToJsonElement(out).jsonObject
        assertEquals("scheduled", obj["result"]!!.jsonPrimitive.content)
        assertEquals(listOf("timer fired"), obj["logs"]!!.jsonArray.map { it.jsonPrimitive.content })
    }
}
