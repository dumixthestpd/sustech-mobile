package edu.sustech.mobile.tis.evaluation

import edu.sustech.mobile.core.CredentialAttempt
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.time.LocalDateTime

/** An application interceptor answers every request: no socket, cookies or credentials leave the JVM. */
class EvaluationApiTest {
    private class Server {
        var pages = fixturePages()
        var uid = "fixture-student"
        var sid = uid
        var revision = Any()
        var status = "0"
        var categories = 1
        var failCategory = -1
        var failSave = 0
        var malformedReceipt = false
        var receiptOwner: String? = null
        var emptyReceiptId = false
        var confirmFinal = true
        var persist = true
        var staleMe = 0
        var authOnSave = false
        var changeAfterSave = 0
        var changeUserAfterSave = 0
        var cycle = false
        var paginated = false
        var networkSaves = false
        var saves = 0
        var relogins = 0
        var readbacks = 0
        val calls = mutableListOf<Request>()
        val bodies = mutableListOf<JSONObject>()
        val categoriesSeen = mutableListOf<String>()
        var hook: ((Request) -> Unit)? = null

        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            calls += req
            hook?.invoke(req)
            val path = req.url.encodedPath.substringAfterLast('/')
            val content = when (path) {
                "me" -> {
                    if (staleMe-- > 0) return@addInterceptor response(req, 401, "{}")
                    JSONObject().put("content", JSONObject().put("yhdm", uid))
                }
                "listObtainPersonnelEvaluationTasks" -> {
                    val list = JSONArray()
                    val categoryPage = req.url.queryParameter("pageNum")!!.toInt()
                    for (i in 0 until categories) {
                        if (paginated && i != categoryPage - 1) continue
                        list.put(JSONObject().put("rwid", if (i == 0) "fixture-task" else "fixture-task-$i")
                        .put("firstwjid", "form-0").put("rwxnxq", "2026-20271").put("rwmc", "Category $i")
                        .put("rwjssj", "2026-12-26 00:00:00"))
                    }
                    ok(JSONObject().put("list", list).put("total", categories))
                }
                "listEcaluationRalationshipEnriry" -> {
                    val category = req.url.queryParameter("rwid")!!
                    categoriesSeen += category
                    if (category.endsWith("-$failCategory")) return@addInterceptor response(req, 500, "{}")
                    val raw = JSONObject(fixtureTask(status).raw.toString()).put("rwid", category)
                    val coursePage = req.url.queryParameter("pageNum")!!.toInt()
                    if (paginated && coursePage == 2) raw.put("rwh", "second-section")
                    ok(JSONObject().put("list", JSONArray().put(raw)).put("total", if (paginated) 2 else 1))
                }
                "getQuestionnaireTopic" -> {
                    readbacks++
                    ok(JSONArray().put(pages[0]))
                }
                "stepUpAndDownEvaluationMessage" -> {
                    val body = body(req)
                    val index = body.getString("wjid").substringAfterLast('-').toInt()
                    val page = JSONObject(pages[index].toString())
                    if (cycle) page.getJSONObject("pjxtWjWjbReturnEntity").put("nextid", "form-1")
                    ok(JSONArray().put(page))
                }
                "submitSaveEvaluation" -> {
                    saves++
                    val body = body(req)
                    bodies += body
                    if (confirmFinal && body.getString("pjzt") == "1") status = "2"
                    if (networkSaves) return@addInterceptor chain.proceed(req)
                    if (persist && saves != failSave) applyAnswers(body)
                    if (saves == changeAfterSave) revision = Any()
                    if (saves == changeUserAfterSave) uid = "different-account"
                    if (saves == failSave) throw IOException("Synthetic timeout after sending draft")
                    if (authOnSave) return@addInterceptor response(req, 401, "{}")
                    val receipt = JSONObject().put("pjid", if (emptyReceiptId) "" else "receipt-$saves")
                    receiptOwner?.let { receipt.put("pjrdm", it) }
                    ok(if (malformedReceipt) JSONObject() else JSONArray().put(receipt))
                }
                else -> throw AssertionError("Unexpected endpoint ${req.url}")
            }
            response(req, 200, content.toString())
        }.build()

        fun api(baseUrl: String = "https://evaluation.invalid") = EvaluationApi(http, baseUrl, captureAccount = {
            CredentialAttempt(sid, "synthetic-only", revision)
        }, relogin = { relogins++; true }, currentTerm = { "2026-20271" },
            now = { LocalDateTime.of(2026, 12, 12, 12, 0) })

        fun load(api: EvaluationApi): EvaluationForm = api.load(api.tasks().first())

        private fun applyAnswers(body: JSONObject) {
            val row = body.getJSONArray("pjjglist").getJSONObject(0)
            val page = pages.single { it.getJSONObject("pjxtWjWjbReturnEntity").getString("wjid") == row.getString("wjid") }
            val answers = row.getJSONArray("pjxxlist")
            val sections = page.getJSONObject("pjxtWjWjbReturnEntity").getJSONArray("wjzblist")
            for (i in 0 until answers.length()) {
                val answer = answers.getJSONObject(i)
                for (j in 0 until sections.length()) {
                    val questions = sections.getJSONObject(j).getJSONArray("tklist")
                    for (k in 0 until questions.length()) {
                        val question = questions.getJSONObject(k)
                        if (question.getString("tmid") != answer.getString("wjstid")) continue
                        if (answer.getString("wjstctid").isEmpty()) question.put("tmxxda", answer.getJSONArray("xxdalist"))
                        else {
                            val options = question.getJSONArray("tmxxlist")
                            for (n in 0 until options.length()) if (options.getJSONObject(n).getString("tmxxid") == answer.getString("wjstctid"))
                                options.getJSONObject(n).put("xxda", answer.getJSONArray("xxdalist"))
                        }
                    }
                }
            }
        }

        private fun body(req: Request): JSONObject {
            val buffer = Buffer()
            req.body!!.writeTo(buffer)
            return JSONObject(buffer.readUtf8())
        }
        private fun response(req: Request, code: Int, text: String) = Response.Builder().request(req)
            .protocol(Protocol.HTTP_1_1).code(code).message("Synthetic")
            .body(text.toResponseBody("application/json".toMediaType())).build()
        private fun ok(value: Any) = JSONObject().put("code", "200").put("result", value)
    }

    @Test fun `reads use actual user current term all categories three pages and no saves`() {
        val server = Server().apply { categories = 4 }
        val api = server.api()
        val tasks = api.tasks()
        assertEquals(4, tasks.size)
        assertEquals(4, server.categoriesSeen.distinct().size)
        val form = api.load(tasks.first())
        assertEquals(3, form.pages.size)
        assertEquals(18, form.questions.size)
        assertEquals(0, server.saves)
        val list = server.calls.first { it.url.encodedPath.endsWith("listObtainPersonnelEvaluationTasks") }
        assertEquals(server.uid, list.url.queryParameter("yhdm"))
        val courses = server.calls.first { it.url.encodedPath.endsWith("listEcaluationRalationshipEnriry") }
        assertEquals(server.uid, courses.url.queryParameter("pjrdm"))
        assertEquals("2026-20271", courses.url.queryParameter("xnxq"))
        val topic = server.calls.first { it.url.encodedPath.endsWith("getQuestionnaireTopic") }
        assertEquals("fixture-department", topic.url.queryParameter("yxdm"))
        assertTrue(topic.header("User-Agent")!!.contains("Macintosh"))
    }

    @Test fun `failed category is surfaced instead of a plausible incomplete list`() {
        val server = Server().apply { categories = 4; failCategory = 2 }
        expectProblem(EvaluationProblem.SERVER) { server.api().tasks() }
        assertEquals(0, server.saves)
    }

    @Test fun `category and course pagination accumulate tasks instead of dropping later pages`() {
        val server = Server().apply { categories = 4; paginated = true }
        val tasks = server.api().tasks()
        assertEquals(8, tasks.size)
        assertEquals(8, tasks.map { it.key }.distinct().size)
        assertEquals(4, server.calls.count { it.url.encodedPath.endsWith("listObtainPersonnelEvaluationTasks") })
        assertEquals(8, server.calls.count { it.url.encodedPath.endsWith("listEcaluationRalationshipEnriry") })
    }

    @Test fun `one stale read may use existing relogin but never loops`() {
        val server = Server().apply { staleMe = 1 }
        assertEquals(1, server.api().tasks().size)
        assertEquals(1, server.relogins)
        val broken = Server().apply { staleMe = 5 }
        expectProblem(EvaluationProblem.AUTH) { broken.api().tasks() }
        assertEquals(1, broken.relogins)
    }

    @Test fun `draft saves each page once with chained receipts and returns readback answers`() {
        val server = Server()
        val api = server.api()
        val form = server.load(api)
        form.quickScore(8)
        val choice = form.questions.single { it.kind == EvaluationKind.CHOICE }
        form.answer(choice.key, choice.options.first().id)
        val comment = form.questions.single { it.kind == EvaluationKind.TEXT }
        form.answer(comment.key, "Concrete feedback")
        val verified = api.saveDraft(form)
        assertNotSame(form, verified)
        assertEquals(form.questions.map { it.answer }, verified.questions.map { it.answer })
        assertEquals(3, server.saves)
        assertEquals(2, server.readbacks)
        assertEquals(0, server.bodies[0].getJSONArray("pjidlist").length())
        for (i in 1..2) assertEquals("receipt-$i", server.bodies[i].getJSONArray("pjidlist").getJSONObject(0).getString("pjid"))
        assertTrue(server.bodies.all { it.getString("pjzt") == "2" })
        assertEquals(0, server.relogins)
    }

    @Test fun `success receipts without persisted answers are unconfirmed and preserve edits`() {
        val server = Server().apply { persist = false }
        val api = server.api()
        val form = server.load(api)
        form.quickScore(7)
        expectProblem(EvaluationProblem.SAVE_UNCONFIRMED) { api.saveDraft(form) }
        assertEquals(3, server.saves)
        assertEquals(2, server.readbacks)
        assertEquals(7, form.questions.first().answer)
    }

    @Test fun `partial timeout stops sequence never replays and reads back without discarding edits`() {
        val server = Server().apply { failSave = 2 }
        val api = server.api()
        val form = server.load(api)
        form.quickScore(9)
        val error = expectProblem(EvaluationProblem.SAVE_UNCONFIRMED) { api.saveDraft(form) }
        assertTrue(error.message!!.contains("1"))
        assertEquals(2, server.saves)
        assertEquals(2, server.readbacks)
        assertEquals(9, form.questions.first().answer)
        assertEquals(0, server.relogins)
        expectProblem(EvaluationProblem.SAVE_UNCONFIRMED) { api.saveDraft(form) }
        assertEquals("A second click must require a fresh load", 2, server.saves)
    }

    private fun fill(form: EvaluationForm) {
        form.quickScore(8)
        form.questions.forEach {
            when (it.kind) {
                EvaluationKind.CHOICE -> form.answer(it.key, it.options.first().id)
                EvaluationKind.TEXT -> form.answer(it.key, "Feedback")
                else -> Unit
            }
        }
    }

    @Test fun `submit chains anonymous receipts and locks the completed form`() {
        val server = Server()
        val api = server.api()
        val form = server.load(api)
        fill(form)
        api.submit(form)
        assertEquals(listOf("2", "2", "1"), server.bodies.map { it.getString("pjzt") })
        val last = server.bodies.last()
        assertEquals("receipt-2", last.getJSONArray("pjidlist").getJSONObject(0).getString("pjid"))
        assertEquals("1", last.getJSONArray("pjjglist").getJSONObject(0).getString("sfnm"))
        expectProblem(EvaluationProblem.SAVE_UNCONFIRMED) { api.submit(form) }
        assertEquals(3, server.saves)
    }

    @Test fun `final timeout or missing completion never reports success or retries`() {
        for (failure in listOf(0, 3)) {
            val server = Server().apply { confirmFinal = false; failSave = failure }
            val api = server.api()
            val form = server.load(api)
            fill(form)
            repeat(2) { expectProblem(EvaluationProblem.SAVE_UNCONFIRMED) { api.submit(form) } }
            assertEquals(3, server.saves)
        }
    }

    @Test fun `submission after saving starts a fresh receipt chain`() {
        val server = Server()
        val api = server.api()
        val form = server.load(api)
        fill(form)
        val saved = api.saveDraft(form)
        api.submit(saved)
        assertEquals(0, server.bodies[3].getJSONArray("pjidlist").length())
        assertEquals("receipt-5", server.bodies.last().getJSONArray("pjidlist").getJSONObject(0).getString("pjid"))
    }

    @Test fun `concurrent remote edits stop submission before the first write`() {
        val server = Server()
        val api = server.api()
        val form = server.load(api)
        fill(form)
        server.pages.first().getJSONObject("pjxtWjWjbReturnEntity").getJSONArray("wjzblist")
            .getJSONObject(0).getJSONArray("tklist").getJSONObject(0).put("tmxxda", JSONArray().put("7"))
        expectProblem(EvaluationProblem.SAVE_UNCONFIRMED) { api.submit(form) }
        assertEquals(0, server.saves)
    }

    @Test fun `saved string ratings round trip without rounding`() {
        val server = Server()
        val raw = server.pages.first().getJSONObject("pjxtWjWjbReturnEntity").getJSONArray("wjzblist")
            .getJSONObject(0).getJSONArray("tklist").getJSONObject(0)
        raw.put("tmxxda", JSONArray().put("8.0")).put("sfbd","1")
        val api = server.api()
        val form = server.load(api)
        assertEquals(8, form.questions.first().answer)
        form.answer(form.questions.first().key, null)
        assertThrows(IllegalArgumentException::class.java) { api.submit(form) }
        assertEquals(0, server.saves)
        raw.put("tmxxda", JSONArray().put("8.5"))
        expectProblem(EvaluationProblem.UNSUPPORTED) { server.load(api) }
    }

    @Test fun `successful saves preserve anonymous receipts across a second known save`() {
        val server = Server()
        val api = server.api()
        val original = server.load(api)
        original.quickScore(8)
        val verified = api.saveDraft(original)
        assertTrue(server.bodies.all { body ->
            body.getJSONArray("pjjglist").getJSONObject(0).getString("sfnm") == "1" &&
                body.getJSONArray("pjidlist").objects().all { it.getString("sfnm") == "1" }
        })
        verified.answer(verified.questions.first().key, 6)
        api.saveDraft(verified)
        assertEquals("receipt-3", server.bodies[3].getJSONArray("pjidlist").getJSONObject(0).getString("pjid"))
        assertEquals(6, server.saves)
    }

    @Test fun `receipt from a different account or without a usable id stops before the next page`() {
        for (badOwner in listOf(false, true)) {
            val server = Server().apply { if (badOwner) receiptOwner = "someone-else" else emptyReceiptId = true }
            val api = server.api()
            val form = server.load(api)
            expectProblem(EvaluationProblem.SAVE_UNCONFIRMED) { api.saveDraft(form) }
            assertEquals(1, server.saves)
            expectProblem(EvaluationProblem.SAVE_UNCONFIRMED) { api.saveDraft(form) }
            assertEquals(1, server.saves)
        }
    }

    @Test fun `malformed receipt and stale write response are ambiguous without authentication or replay`() {
        for (auth in listOf(false, true)) {
            val server = Server().apply { malformedReceipt = !auth; authOnSave = auth }
            val api = server.api()
            val form = server.load(api)
            form.quickScore(8)
            expectProblem(EvaluationProblem.SAVE_UNCONFIRMED) { api.saveDraft(form) }
            assertEquals(1, server.saves)
            assertEquals(2, server.readbacks)
            assertEquals(0, server.relogins)
        }
    }

    @Test fun `real okhttp transport never replays a draft on retry-after-zero or a disconnected response`() {
        for (disconnect in listOf(false, true)) {
            MockWebServer().use { wire ->
                wire.start()
                wire.enqueue(if (disconnect) MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
                    else MockResponse().setResponseCode(503).addHeader("Retry-After", "0"))
                wire.enqueue(MockResponse().setBody("{\"code\":200,\"result\":[{\"pjid\":\"unexpected-retry\"}]}"))
                val server = Server().apply { networkSaves = true }
                val api = server.api(wire.url("/").toString())
                val form = server.load(api)
                form.quickScore(8)
                expectProblem(EvaluationProblem.SAVE_UNCONFIRMED) { api.saveDraft(form) }
                assertEquals("OkHttp must not replay a draft", 1, wire.requestCount)
                assertEquals(1, server.saves)
                assertEquals(2, server.readbacks)
                assertEquals(0, server.relogins)
                expectProblem(EvaluationProblem.SAVE_UNCONFIRMED) { api.saveDraft(form) }
                assertEquals(1, wire.requestCount)
            }
        }
    }

    @Test fun `account sid or revision replacement even for same sid blocks writes`() {
        for (change in listOf("sid", "revision", "user")) {
            val server = Server()
            val api = server.api()
            val form = server.load(api)
            when (change) {
                "sid" -> server.sid = "other"
                "revision" -> server.revision = Any()
                "user" -> server.uid = "other"
            }
            expectProblem(EvaluationProblem.ACCOUNT_CHANGED) { api.saveDraft(form) }
            assertEquals(0, server.saves)
        }
    }

    @Test fun `account changes between page saves stop further writes`() {
        for (userOnly in listOf(false, true)) {
            val server = Server().apply { if (userOnly) changeUserAfterSave = 1 else changeAfterSave = 1 }
            val api = server.api()
            val form = server.load(api)
            form.quickScore(8)
            expectProblem(EvaluationProblem.SAVE_UNCONFIRMED) { api.saveDraft(form) }
            assertEquals(1, server.saves)
            assertEquals(8, form.questions.first().answer)
        }
    }

    @Test fun `fresh completed status prevents stale open form from being saved`() {
        val server = Server()
        val api = server.api()
        val form = server.load(api)
        server.status = "2"
        expectProblem(EvaluationProblem.READ_ONLY) { api.saveDraft(form) }
        assertEquals(0, server.saves)
    }

    @Test fun `page cycles terminate and never write`() {
        val server = Server().apply { cycle = true }
        val api = server.api()
        expectProblem(EvaluationProblem.UNSUPPORTED) { server.load(api) }
        assertEquals(0, server.saves)
        assertTrue(server.calls.size < 15)
    }
}
