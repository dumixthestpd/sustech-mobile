package edu.sustech.mobile.tis.evaluation

import edu.sustech.mobile.core.App
import edu.sustech.mobile.core.CredentialAttempt
import edu.sustech.mobile.core.Credentials
import edu.sustech.mobile.core.Hosts
import edu.sustech.mobile.sso.CasLogin
import edu.sustech.mobile.sso.Session
import okhttp3.Authenticator
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal class EvaluationRejection(val reason: String) :
    EvaluationException(EvaluationProblem.SAVE_UNCONFIRMED, "TIS rejected the answers.")

/** Verified TIS REST reads and explicit draft or final writes. */
class EvaluationApi(
    http: OkHttpClient,
    private val baseUrl: String = Hosts.TIS,
    private val captureAccount: () -> CredentialAttempt? = { Credentials.snapshot() },
    private val relogin: () -> Boolean = { Session.reloginCourses() != null },
    private val currentTerm: () -> String = { App.tis.currentSemester().let { it.year + it.term } },
    private val now: () -> LocalDateTime = { LocalDateTime.now(ZoneId.of("Asia/Shanghai")) },
) {
    private val reads = http.newBuilder().followRedirects(false).followSslRedirects(false).build()
    // newBuilder retains App.http's cookie jar. No authentication or connection retry may replay a save.
    private val writes = http.newBuilder().retryOnConnectionFailure(false).followRedirects(false)
        .followSslRedirects(false).authenticator(Authenticator.NONE).proxyAuthenticator(Authenticator.NONE).build()

    private data class Account(val sid: String, val revision: Any)

    fun tasks(): List<EvaluationTask> = tasks(account(), retryAuth = true)

    fun load(task: EvaluationTask): EvaluationForm = load(task, account(), retryAuth = true)

    /** Returns a fresh form only after every saved answer has been read back and compared. */
    fun saveDraft(form: EvaluationForm): EvaluationForm = writePages(form, false)

    fun submit(form: EvaluationForm) { writePages(form, true) }

    @Synchronized
    private fun writePages(form: EvaluationForm, submit: Boolean): EvaluationForm {
        if (form.uncertain) throw EvaluationException(EvaluationProblem.SAVE_UNCONFIRMED,
            "A previous draft save is uncertain; load a fresh form before saving again. Your edits are retained.")
        form.task.requireEditable()
        val account = account()
        if (form.accountRevision !== account.revision || form.accountSid != account.sid) changed()
        ensureOwner(account, form.owner, retryAuth = false)
        form.requireOwner(form.owner)
        // A form left open can have been completed, delegated or closed in another client.
        val latest = tasks(account, retryAuth = false).filter { it.key == form.task.key }
        if (latest.size != 1) throw EvaluationException(EvaluationProblem.READ_ONLY, "Evaluation is no longer available; reload the task list.")
        val task = latest.single()
        checkEditable(task)
        if (submit) {
            val remote = load(task, account, retryAuth = false)
            if (!sameQuestionnaire(form, remote) || !form.matchesRemote(remote)) {
                throw EvaluationException(EvaluationProblem.SAVE_UNCONFIRMED, "Questionnaire changed. Reload before submitting.")
            }
        }
        val bodies = if (submit) form.submissionBodies() else form.pages.indices.map { form.draftBody(it) }
        val expected = form.questions.associate { it.key to it.answer }
        // Submission starts a new page sequence. Saved IDs are already in each page row.
        var receipts = if (submit) JSONArray() else anonymousReceipts(form.confirmedReceipts)
        validateReceipts(receipts, form.owner, allowEmpty = true)
        var confirmed = 0
        var attempted = false
        var readbackAttempted = false
        try {
            for (body in bodies) {
                ensureOwner(account, form.owner, retryAuth = false)
                form.requireOwner(form.owner)
                body.put("pjidlist", anonymousReceipts(receipts))
                attempted = true
                // Lock before transport, including interruption or failure after the server accepted it.
                form.uncertain = true
                val result = request(SAVE, account, body = body, write = true, retryAuth = false)
                if (submit && body.getString("pjzt") == "1") {
                    readbackAttempted = true
                    val completed = tasks(account, retryAuth = false).singleOrNull { it.key == task.key }
                    if (completed?.status !in setOf("2", "5")) server("Submission not confirmed.")
                    return form // Keep the old form locked, even on success.
                }
                receipts = result as? JSONArray ?: throw EvaluationException(EvaluationProblem.SAVE_UNCONFIRMED, "Missing draft save receipt.")
                validateReceipts(receipts, form.owner, allowEmpty = false)
                receipts = anonymousReceipts(receipts)
                form.confirmedReceipts = JSONArray(receipts.toString())
                confirmed++
            }
            readbackAttempted = true
            val verified = load(task, account, retryAuth = false)
            if (!sameQuestionnaire(form, verified) || expected.keys != verified.questions.map { it.key }.toSet() ||
                verified.questions.any { normalize(it.answer) != normalize(expected[it.key]) }) {
                throw EvaluationException(EvaluationProblem.SAVE_UNCONFIRMED, "The saved answers did not match readback.")
            }
            // Do not return a misleading verification if the caller edited the form during the save.
            if (form.questions.any { normalize(it.answer) != normalize(expected[it.key]) }) {
                throw EvaluationException(EvaluationProblem.SAVE_UNCONFIRMED, "Answers changed while saving; your edits are retained.")
            }
            verified.confirmedReceipts = JSONArray(receipts.toString())
            form.uncertain = false
            return verified
        } catch (error: Exception) {
            if (!attempted) throw error
            form.uncertain = true
            if (error is EvaluationRejection) throw error
            // A timeout may follow an accepted write. Never repeat it, even when readback looks complete.
            // Readback is diagnostic only on failure; leave all of the caller's answers untouched.
            val readback = if (readbackAttempted) null else runCatching {
                    ensureOwner(account, form.owner, retryAuth = false)
                    load(task, account, retryAuth = false)
                }
            val detail = if (readback?.isSuccess == true) " Readback is available; reload before retrying." else " Readback could not be verified."
            throw EvaluationException(EvaluationProblem.SAVE_UNCONFIRMED,
                "Draft save unconfirmed ($confirmed of ${bodies.size} page receipts). Your edits are retained.$detail")
                .apply { initCause(error); readback?.exceptionOrNull()?.let { addSuppressed(it) } }
        }
    }

    private fun tasks(account: Account, retryAuth: Boolean): List<EvaluationTask> {
        val owner = userId(account, retryAuth)
        val term = currentTerm()
        guard(account)
        val categories = list(TASKS, mapOf("yhdm" to owner, "rwmc" to "", "sfyp" to "0"), account, retryAuth)
        val result = mutableListOf<EvaluationTask>()
        for (category in categories) {
            if (category.string("rwxnxq") != term) continue
            val id = category.string("rwid")
            val first = category.string("firstwjid")
            if (id.isEmpty() || first.isEmpty()) unsupported("Missing evaluation category identity.")
            val rows = list(COURSES, mapOf("pjrdm" to owner, "wjid" to first, "rwid" to id,
                "xnxq" to term, "sfyp" to "0", "lsjgzt" to "", "sfcxqbwj" to "0", "bpmc" to ""), account, retryAuth)
            for (raw in rows) {
                if (raw.string("pjrdm") != owner) changed()
                if (raw.string("xnxq") != term || raw.string("rwid") != id || raw.string("wjid").isEmpty()) {
                    unsupported("Evaluation course identity is incomplete.")
                }
                if (category.isProxy()) raw.put("proxyFlag", "1")
                result += EvaluationTask(JSONObject(raw.toString()), category.string("rwmc"), category.string("rwjssj"))
            }
        }
        ensureOwner(account, owner, retryAuth)
        return result
    }

    private fun load(task: EvaluationTask, account: Account, retryAuth: Boolean): EvaluationForm {
        checkEditable(task)
        val owner = userId(account, retryAuth)
        if (task.raw.string("pjrdm") != owner) changed()
        val params = TOPIC_FIELDS.filter { !task.raw.isNull(it) && task.raw.has(it) }
            .associateWith { task.raw.string(it) }.toMutableMap()
        params["yxdm"] = task.raw.string("ctyxdm")
        var batch = request(TOPIC, account, params = params, retryAuth = retryAuth) as? JSONArray
            ?: unsupported("Missing evaluation pages.")
        val pages = mutableListOf<JSONObject>()
        val seen = mutableSetOf<String>()
        while (true) {
            if (batch.length() == 0) unsupported("Empty evaluation page response.")
            val current = batch.optJSONObject(0) ?: unsupported("Malformed evaluation page.")
            for (page in batch.objects()) {
                val entity = page.optJSONObject("pjxtWjWjbReturnEntity") ?: unsupported("Missing evaluation questionnaire.")
                val id = entity.string("wjid")
                if (id.isEmpty() || !seen.add(id) || pages.size >= 12) unsupported("Evaluation page cycle or page limit.")
                pages += page
            }
            val entity = current.getJSONObject("pjxtWjWjbReturnEntity")
            val next = entity.string("nextid")
            if (next.isEmpty()) break
            if (next in seen || pages.size >= 12) unsupported("Evaluation page cycle or page limit.")
            val meta = current.optJSONArray("pjxtPjjgPjjgckb")?.optJSONObject(0) ?: unsupported("Missing evaluation target.")
            if (meta.string("pjrdm") != owner) changed()
            val body = JSONObject().put("onesjmap", current.optJSONObject("onesjmap") ?: unsupported("Missing page context."))
                .put("pjmap", current.optJSONObject("pjmap") ?: unsupported("Missing page context."))
                .put("pjrdm", meta.get("pjrdm")).put("rwid", entity.get("rwid"))
                .put("wjid", next).put("xnxq", meta.get("xnxq"))
            batch = request(STEP, account, body = body, retryAuth = retryAuth) as? JSONArray
                ?: unsupported("Missing next evaluation page.")
        }
        val form = EvaluationForm(task, owner, pages)
        ensureOwner(account, owner, retryAuth)
        form.accountSid = account.sid
        form.accountRevision = account.revision
        return form
    }

    private fun list(path: String, params: Map<String, String>, account: Account, retryAuth: Boolean): List<JSONObject> {
        val rows = mutableListOf<JSONObject>()
        for (number in 1..100) {
            val result = request(path, account, params + mapOf("pageNum" to "$number", "pageSize" to "50"), retryAuth = retryAuth)
                as? JSONObject ?: server("Missing evaluation list.")
            val batch = result.optJSONArray("list") ?: server("Missing evaluation list rows.")
            rows += batch.objects()
            val total = if (result.has("total")) result.string("total").toIntOrNull()
                ?: server("Invalid evaluation list total.") else rows.size
            if (total < 0 || (batch.length() == 0 && rows.size < total)) server("Incomplete evaluation list.")
            if (rows.size >= total) return rows
        }
        server("Evaluation list exceeded the pagination limit.")
    }

    private fun account(): Account {
        val snapshot = captureAccount() ?: throw EvaluationException(EvaluationProblem.AUTH, "No school account is available.")
        return Account(snapshot.sid, snapshot.revision)
    }

    private fun guard(account: Account) {
        val snapshot = captureAccount()
        if (snapshot == null || snapshot.sid != account.sid || snapshot.revision !== account.revision) changed()
    }

    private fun userId(account: Account, retryAuth: Boolean): String {
        val user = request("/user/me", account, retryAuth = retryAuth, envelope = false) as JSONObject
        val id = (user.optJSONObject("content") ?: user).string("yhdm")
        if (id.isBlank()) throw EvaluationException(EvaluationProblem.AUTH, "TIS did not identify the signed-in user.")
        return id
    }

    private fun ensureOwner(account: Account, owner: String, retryAuth: Boolean) {
        guard(account)
        if (userId(account, retryAuth) != owner) changed()
    }

    private fun checkEditable(task: EvaluationTask) {
        task.requireEditable()
        val deadline = task.deadline.trim()
        val closing = runCatching {
            LocalDateTime.parse(deadline.replace(' ', 'T'), DateTimeFormatter.ISO_LOCAL_DATE_TIME)
        }.getOrNull() ?: runCatching { java.time.LocalDate.parse(deadline).atStartOfDay() }.getOrNull()
        if (closing != null && !now().isBefore(closing)) {
            throw EvaluationException(EvaluationProblem.READ_ONLY, "The evaluation window has closed.")
        }
    }

    private fun request(
        path: String,
        account: Account,
        params: Map<String, String> = emptyMap(),
        body: JSONObject? = null,
        write: Boolean = false,
        retryAuth: Boolean,
        envelope: Boolean = true,
    ): Any {
        try {
            return execute(path, account, params, body, write, envelope)
        } catch (error: EvaluationException) {
            if (write || !retryAuth || error.problem != EvaluationProblem.AUTH) throw error
            guard(account)
            val authenticated = relogin()
            guard(account)
            if (!authenticated) throw error
            return execute(path, account, params, body, false, envelope)
        }
    }

    private fun execute(path: String, account: Account, params: Map<String, String>, body: JSONObject?, write: Boolean, envelope: Boolean): Any {
        guard(account)
        val url = (baseUrl.trimEnd('/') + path).toHttpUrl().newBuilder()
        params.forEach { (key, value) -> url.addQueryParameter(key, value) }
        val builder = Request.Builder().url(url.build()).header("User-Agent", CasLogin.UA)
            .header("X-Requested-With", "XMLHttpRequest").header("Accept", "application/json")
            .header("Referer", baseUrl.trimEnd('/') + "/")
        if (body != null) {
            val jsonBody = body.toString().toRequestBody(JSON)
            builder.post(if (write) object : RequestBody() {
                override fun contentType() = jsonBody.contentType()
                override fun contentLength() = jsonBody.contentLength()
                override fun isOneShot() = true
                override fun writeTo(sink: BufferedSink) = jsonBody.writeTo(sink)
            } else jsonBody)
        }
        try {
            (if (write) writes else reads).newCall(builder.build()).execute().use { response ->
                guard(account)
                if (response.code in 300..399 || response.code in setOf(401, 403)) auth()
                if (!response.isSuccessful) server("TIS evaluation request failed (HTTP ${response.code}).")
                val text = response.body?.string().orEmpty()
                guard(account)
                if (!text.trimStart().startsWith("{")) {
                    if (text.contains("<html", ignoreCase = true) || STALE.any { text.contains(it) }) auth()
                    server("TIS returned a non-JSON evaluation response.")
                }
                val data = JSONObject(text)
                val code = data.string("code")
                if (code in setOf("401", "403") || STALE.any { data.string("msg").contains(it) || data.string("message").contains(it) }) auth()
                if (envelope || code.isNotEmpty()) {
                    if (code != "200") {
                        if (write) throw EvaluationRejection(data.string("msg").ifBlank { data.string("message") })
                        server("TIS rejected the evaluation request.")
                    }
                }
                if (write && body?.optString("pjzt") == "1") return data
                return if (envelope) data.opt("result")?.takeUnless { it == JSONObject.NULL }
                    ?: server("TIS returned no evaluation result.") else data
            }
        } catch (error: IOException) {
            guard(account)
            throw EvaluationException(EvaluationProblem.SERVER, "TIS evaluation request could not be confirmed.").apply { initCause(error) }
        } catch (error: JSONException) {
            throw EvaluationException(EvaluationProblem.SERVER, "TIS returned a malformed evaluation response.").apply { initCause(error) }
        }
    }

    private fun sameQuestionnaire(before: EvaluationForm, after: EvaluationForm): Boolean {
        if (before.task.key != after.task.key || before.owner != after.owner || before.titles != after.titles) return false
        if (before.questions.size != after.questions.size) return false
        return before.questions.zip(after.questions).all { (a, b) ->
            a.key == b.key && a.id == b.id && a.kind == b.kind && a.maximum == b.maximum && a.options == b.options && a.text == b.text
        } && before.pages.zip(after.pages).all { (a, b) ->
            val old = a.getJSONArray("pjxtPjjgPjjgckb").getJSONObject(0)
            val new = b.getJSONArray("pjxtPjjgPjjgckb").getJSONObject(0)
            listOf("bprdm", "pjrdm", "rwh", "xnxq", "wjid", "wjssrwid", "kcdm").all { old.string(it) == new.string(it) }
        }
    }

    private fun validateReceipts(receipts: JSONArray, owner: String, allowEmpty: Boolean) {
        if ((!allowEmpty && receipts.length() == 0) || (0 until receipts.length()).any { index ->
                val row = receipts.optJSONObject(index)
                val id = row?.opt("pjid")
                row == null || id !is String || id.isBlank() || row.isProxy() ||
                    (row.has("pjrdm") && row.string("pjrdm") != owner)
            }) {
            throw EvaluationException(EvaluationProblem.SAVE_UNCONFIRMED, "The draft receipt identity could not be confirmed.")
        }
    }

    private fun normalize(answer: Any?): Any? = if (answer == "") null else answer
    private fun changed(): Nothing = throw EvaluationException(EvaluationProblem.ACCOUNT_CHANGED, "The school account changed; reload the evaluation.")
    private fun auth(): Nothing = throw EvaluationException(EvaluationProblem.AUTH, "TIS authentication is required.")
    private fun server(message: String): Nothing = throw EvaluationException(EvaluationProblem.SERVER, message)

    private companion object {
        const val TASKS = "/personnelEvaluation/listObtainPersonnelEvaluationTasks"
        const val COURSES = "/personnelEvaluation/listEcaluationRalationshipEnriry"
        const val TOPIC = "/personnelEvaluation/getQuestionnaireTopic"
        const val STEP = "/personnelEvaluation/stepUpAndDownEvaluationMessage"
        const val SAVE = "/personnelEvaluation/submitSaveEvaluation"
        val TOPIC_FIELDS = ("id rwid wjid zdmc ypjcs xypjcs sxz pjrdm pjrmc bpdm bpmc kcdm kcmc rwh xn xq " +
            "xnxq pjlxid sfksqbpj sfscjrwj pjfs yxsfktjst").split(" ")
        val JSON = "application/json; charset=utf-8".toMediaType()
        val STALE = listOf("请用户重新登录", "重新登录", "无效会话", "未登录", "请登录", "用户未登录")
    }
}
