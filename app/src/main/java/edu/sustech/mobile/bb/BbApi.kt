package edu.sustech.mobile.bb

import android.util.Log
import edu.sustech.mobile.core.ApiException
import edu.sustech.mobile.core.memory.MemoryFile
import edu.sustech.mobile.core.Cache
import edu.sustech.mobile.core.Hosts
import edu.sustech.mobile.sso.CasLogin
import edu.sustech.mobile.sso.Session
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Blackboard Learn — the same REST surface the Python `sustech_survival.bb`
 * module uses, ported to OkHttp.
 *
 *   1. GET /learn/api/public/v1/users/me            → user id
 *   2. GET /learn/api/public/v1/users/{uid}/courses → enrollments, with the
 *      course object inlined (`expand=course`) so names and terms arrive in
 *      one round trip — never one request per course
 *   3. GET /learn/api/public/v1/courses/{id}/gradebook/columns → assignment
 *      columns; the ones with a `due` date feed the Deadlines tab
 *
 * Auth is the school CAS via [CasLogin] with Blackboard's service URL; the
 * cookies land in the shared host-scoped CookieStore, so the REST calls ride
 * the same session a browser would have. BB answers a dead session with a
 * plain 401 — that maps to `signInRequired`, which [withRelogin] turns into a
 * silent re-login instead of an error screen.
 */
class BbApi(private val http: OkHttpClient) {

    /** Same cookie jar, redirects followed — only for one attachment hop. */
    private val httpFollow: OkHttpClient by lazy { http.newBuilder().followRedirects(true).build() }

    /** Ceiling for one attachment: a lab manual is ~2–30 MB. */
    private val maxAttachmentBytes = 128L * 1024 * 1024

    /** One enrolled course, as the app displays it. */
    data class Course(
        val id: String,
        val name: String,
        val term: String,
        val lastAccessed: String,
    )

    /**
     * One assignment column with a due date.
     *
     * [due] is display-ready (local time); [at] is kept for ordering —
     * `null` when the server sent something unparseable.
     */
    data class Deadline(
        val courseName: String,
        val title: String,
        val due: String,
        val at: Instant?,
        val courseId: String = "",
        val contentId: String = "",
        val columnId: String = "",
    )

    /** All enrolled courses, cached like the TIS lists. */
    fun courses(allowRelogin: Boolean = true): List<Course> = Cache.get("bb.courses", Cache.TTL_LIST) {
        withRelogin(allowRelogin) { coursesUncached() }
    }

    private fun coursesUncached(): List<Course> {
        val uid = getJson("/learn/api/public/v1/users/me").optString("id")
        if (uid.isEmpty()) throw ApiException("Blackboard did not report a user id")
        // Term ids are opaque (`_58_1`); the site's own term table is what
        // turns them into "2026秋" — one extra call, same as the Python client.
        val terms: Map<String, String> = runCatching {
            val results = getJson("/learn/api/public/v1/terms?limit=200")
                .optJSONArray("results") ?: return@runCatching emptyMap()
            val map = HashMap<String, String>()
            for (i in 0 until results.length()) {
                val term = results.optJSONObject(i) ?: continue
                val id = term.optString("id")
                if (id.isNotEmpty()) map[id] = term.optString("name")
            }
            map
        }.getOrDefault(emptyMap())
        val enrollments = getJson(
            "/learn/api/public/v1/users/$uid/courses?expand=course&limit=200",
        ).optJSONArray("results") ?: return emptyList()
        val out = ArrayList<Course>(enrollments.length())
        for (i in 0 until enrollments.length()) {
            val enrollment = enrollments.optJSONObject(i) ?: continue
            val courseId = enrollment.optString("courseId")
            if (courseId.isEmpty()) continue
            val course = enrollment.optJSONObject("course") ?: JSONObject()
            val termId = course.optString("termId")
            out += Course(
                id = courseId,
                name = course.optString("name").ifEmpty { "(unnamed course)" },
                term = terms[termId] ?: termId,
                lastAccessed = enrollment.optString("lastAccessed").take(10),
            )
        }
        // De-duplicate by course id, latest access first — mirrors the
        // Python `scrape_enrolled_courses` seen-ids pass.
        return out.distinctBy { it.id }.sortedByDescending { it.lastAccessed }
    }

    /**
     * Assignment columns that carry a due date, across all enrolled courses.
     *
     * `due` lives **inside** `grading`, not at the column's top level
     * (verified live 2026-09-14: `{"grading":{"type":"Attempts","due":
     * "2026-10-15T23:59:00.000Z"}}`) — reading it off the column silently
     * matched nothing.
     *
     * One request per course (the same shape as the Python deadline flow);
     * a course whose gradebook cannot be read is skipped, not fatal — one
     * locked course must not blank the whole list.
     */
    private data class DeadlineReport(val items: List<Deadline>, val complete: Boolean)
    fun deadlines(allowRelogin: Boolean = true): List<Deadline> = deadlineReport(allowRelogin).items
    private fun deadlineReport(allowRelogin: Boolean = true): DeadlineReport = Cache.get("bb.deadlines.report", Cache.TTL_LIST) {
        withRelogin(allowRelogin) {
            var complete = true
            val all = courses(allowRelogin).flatMap { course ->
                try {
                    assessmentColumns(course.id).mapNotNull { column ->
                        val title = column.optString("name")
                        val raw = column.optJSONObject("grading")?.optString("due").orEmpty()
                        if (title.isEmpty() || raw.isEmpty()) null
                        else Deadline(course.name, title, formatDue(raw), parseDue(raw), course.id, column.optString("contentId"), column.optString("id"))
                    }
                } catch (_: ApiException) {
                    complete = false
                    emptyList()
                }
            }
            // What is still due comes first (soonest on top); what already
            // passed trails behind, most recent first — a stale spring
            // assignment must not bury the deadline that is tomorrow.
            val now = Instant.now()
            val (open, closed) = all.partition { it.at == null || it.at >= now }
            DeadlineReport(open.sortedBy { it.at ?: Instant.MAX } +
                closed.sortedByDescending { it.at ?: Instant.MIN }, complete)
        }
    }

    private fun parseDue(raw: String): Instant? = runCatching {
        OffsetDateTime.parse(raw).toInstant()
    }.getOrNull()

    /** BB sends ISO-8601 UTC (`2026-10-15T23:59:00.000Z`) → local `10-16 07:59`. */
    private fun formatDue(raw: String): String = parseDue(raw)
        ?.atZone(ZoneId.of("Asia/Shanghai"))
        ?.format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
        ?: raw.take(16).replace("T", " ")

    /** True when a live session answers — the Account tab's session probe. */
    private val assessmentReader by lazy { BbAssessmentReader(::getJson) }
    private fun assessmentColumns(course: String) = Cache.get("bb.columns.${BbWire.coreId(course)}", Cache.TTL_LIST) { assessmentReader.columns(course) }
    private fun currentUser() = Cache.get("bb.user", Cache.TTL_LIST) {
        getJson("/learn/api/public/v1/users/me").optString("id").also { if (it.isBlank()) throw ApiException("Blackboard user unavailable") }
    }
    private fun gradeCells(course: String, me: String): List<JSONObject>? = runCatching {
        Cache.get("bb.grades.${BbWire.coreId(course)}", Cache.TTL_LIVE) {
            assessmentReader.pages("/learn/api/public/v1/courses/${BbWire.bracket(course)}/gradebook/users/$me?limit=200").also { rows ->
                if (rows.any { it.optString("userId") != me || it.optString("columnId").isBlank() }) throw ApiException("Blackboard grade ownership unavailable")
            }
        }
    }.getOrNull()

    fun assessment(course: String, content: String, columnId: String = ""): BbAssessment =
        Cache.get("bb.assessment.${BbWire.coreId(course)}.${BbWire.coreId(content.ifBlank { columnId })}", Cache.TTL_LIVE) {
            withRelogin {
                val column = assessmentColumns(course).firstOrNull {
                    if (columnId.isNotBlank()) it.optString("id") == columnId else BbWire.coreId(it.optString("contentId")) == BbWire.coreId(content)
                } ?: throw ApiException("Blackboard assignment column unavailable")
                val me = currentUser()
                assessmentReader.assessment(course, column, me, gradeCells(course, me))
            }
        }

    data class Pending(val items: List<Deadline>, val unknown: Int, val complete: Boolean = true)
    fun pendingDeadlines(): Pending = Cache.get("bb.pending", Cache.TTL_LIVE) {
        var unknown = 0
        val report = deadlineReport()
        var complete = report.complete
        val pending = report.items.filter { it.at == null || !it.at.isBefore(Instant.now()) }.filter { row ->
            var state = runCatching { assessment(row.courseId, row.contentId, row.columnId).state }.getOrElse { complete = false; SubmissionState.UNKNOWN }
            if (state == SubmissionState.UNSUBMITTED || state == SubmissionState.DRAFT) {
                state = runCatching {
                    val item = withRelogin { getJson("/learn/api/public/v1/courses/${BbWire.bracket(row.courseId)}/contents/${BbWire.bracket(row.contentId)}") }
                    if (row.contentId.isBlank() || item.optJSONObject("contentHandler")?.optBoolean("groupContent") == true ||
                        Regex("请勿在此处提交|仅做通知提醒|notification only|do not submit here", RegexOption.IGNORE_CASE).containsMatchIn(row.title)) SubmissionState.UNKNOWN else state
                }.getOrElse { complete = false; SubmissionState.UNKNOWN }
            }
            if (state == SubmissionState.UNKNOWN) unknown++
            state == SubmissionState.UNSUBMITTED || state == SubmissionState.DRAFT
        }
        Pending(pending, unknown, complete && unknown == 0)
    }

    fun submittedAssessments(course: String): List<BbAssessment> = withRelogin {
        assessmentColumns(course).filter { it.optJSONObject("grading")?.optString("type") == "Attempts" }
            .map { column -> assessment(course, column.optString("contentId"), column.optString("id")) }
            .filter { it.state == SubmissionState.SUBMITTED }
    }

    /** Optional submitted-work projection; it never changes Pending or notification eligibility. */
    fun deadlineFeed(showSubmitted: Boolean): DeadlineFeed {
        val pending = pendingDeadlines()
        if (!showSubmitted) return DeadlineFeed(DeadlineDisplay.select(pending.items, emptyList(), false, Instant.now()), pending.complete)
        val cachedSubmitted = Cache.get("bb.deadlineFeed.submitted", Cache.TTL_LIVE) {
            val report = deadlineReport()
            var complete = pending.complete && report.complete
            val pendingIds = pending.items.map { it.courseId to it.contentId.ifBlank { it.columnId } }.toSet()
            val submitted = report.items.filter { (it.courseId to it.contentId.ifBlank { it.columnId }) !in pendingIds }.mapNotNull { row ->
                try {
                    val item = assessment(row.courseId, row.contentId, row.columnId)
                    when (item.state) {
                        SubmissionState.SUBMITTED -> DeadlineEntry(row, item)
                        SubmissionState.UNKNOWN -> { complete = false; null }
                        else -> null
                    }
                } catch (_: Exception) { complete = false; null }
            }
            DeadlineFeed(submitted, complete)
        }
        // Reconcile with fresh pending rows every time; never replay a cached pending status.
        return DeadlineFeed(DeadlineDisplay.select(pending.items, cachedSubmitted.items, true, Instant.now()),
            pending.complete && cachedSubmitted.complete)
    }

    fun isSignedIn(): Boolean = runCatching {
        getJson("/learn/api/public/v1/users/me?_fields=id").has("id")
    }.getOrElse { error ->
        Log.w("BbApi", "session probe failed: ${error.message}")
        false
    }

    /**
     * Retries once after a silent CAS re-login when BB answers 401 — the same
     * contract `TisApi.withRelogin` gives the TIS screens.
     *
     * `allowRelogin = false` keeps the *widget* from driving a CAS sign-in: a
     * background card that re-authenticates on a timer gets throttled by CAS
     * and then reports failures the user cannot act on. Widgets show cached
     * data and ask the app to sign in instead.
     */
    private fun <T> withRelogin(allowRelogin: Boolean = true, block: () -> T): T = try {
        block()
    } catch (e: ApiException) {
        if (allowRelogin && e.signInRequired && Session.reloginBb()) block() else throw e
    }

    /**
     * One content item with its files — what the item screen renders.
     *
     * Attachments are a separate call and may legitimately be absent (a folder,
     * an inline-only page): that is an answer, not an error.
     */
    data class ItemDetail(
        val title: String,
        val kind: BbItem.Kind,
        val bodyText: String,
        val attachments: List<BbAttachment>,
    )

    /** One level of a course's content tree, cached per `(course, parent)`. */
    fun contents(courseId: String, parentId: String? = null, allowRelogin: Boolean = true): List<BbItem> =
        Cache.get("bb.tree.${BbWire.coreId(courseId)}.${parentId ?: "root"}", Cache.TTL_LIST) {
            withRelogin(allowRelogin) { contentsUncached(courseId, parentId) }
        }

    private fun contentsUncached(courseId: String, parentId: String?): List<BbItem> {
        val bid = BbWire.bracket(courseId)
        val fields = "?_fields=id,title,contentHandler,hasChildren,availability&limit=200"
        var path = "/learn/api/public/v1/courses/$bid/contents" +
            (parentId?.let { "/${BbWire.bracket(it)}/children" } ?: "") + fields
        val out = ArrayList<BbItem>()
        val seen = HashSet<String>()
        repeat(30) {
            if (!seen.add(path)) throw ApiException("Blackboard pagination looped")
            val page = getJson(path)
            out += BbWire.contents(page)
            val next = BbWire.nextPage(page) ?: return out
            path = when {
                next.startsWith("/") -> next
                next.startsWith(Hosts.BLACKBOARD) -> next.removePrefix(Hosts.BLACKBOARD)
                else -> throw ApiException("Blackboard pagination left the host")
            }
        }
        throw ApiException("Blackboard pagination exceeded 30 pages")
    }

    /** One course announcement — what Blackboard calls a notification. */
    data class Notice(val title: String, val date: String, val body: String)

    /**
     * A course's announcements, newest first.
     *
     * They are read from the course's own announcements collection rather than
     * from the content tree: an announcement is not a content item, and treating
     * it as one would put unopenable rows among the folders.
     */
    fun announcements(courseId: String, allowRelogin: Boolean = true): List<Notice> =
        Cache.get("bb.notices.${BbWire.coreId(courseId)}", Cache.TTL_LIST) {
            withRelogin(allowRelogin) {
                val results = getJson(
                    "/learn/api/public/v1/courses/${BbWire.bracket(courseId)}/announcements?limit=20",
                ).optJSONArray("results") ?: return@withRelogin emptyList()
                (0 until results.length()).mapNotNull { i ->
                    val item = results.optJSONObject(i) ?: return@mapNotNull null
                    Notice(
                        title = item.optString("title").ifEmpty { "(untitled)" },
                        date = item.optString("created").take(10),
                        body = BbWire.bodyText(item.optString("body"), limit = 4000),
                    )
                }
            }
        }

    /** One item: title, kind, flattened body, and every attachment. */
    fun item(courseId: String, contentId: String, allowRelogin: Boolean = true): ItemDetail =
        Cache.get("bb.item.${BbWire.coreId(courseId)}.${BbWire.coreId(contentId)}", Cache.TTL_LIST) {
            withRelogin(allowRelogin) {
                val bid = BbWire.bracket(courseId)
                val cid = BbWire.bracket(contentId)
                val json = getJson(
                    "/learn/api/public/v1/courses/$bid/contents/$cid?_fields=id,title,body,contentHandler,hasChildren",
                )
                val body = json.optString("body")
                val attachments = runCatching {
                    BbWire.attachments(
                        getJson("/learn/api/public/v1/courses/$bid/contents/$cid/attachments?_fields=id,fileName,mimeType"),
                    )
                }.getOrDefault(emptyList())
                ItemDetail(
                    title = json.optString("title").ifEmpty { "(untitled)" },
                    kind = BbWire.kindOf(json.optJSONObject("contentHandler")?.optString("id").orEmpty()),
                    bodyText = BbWire.bodyText(body),
                    attachments = attachments,
                )
            }
        }

    /**
     * The bytes of one attachment.
     *
     * [App.http] does not follow redirects on purpose (a 302 to CAS means the
     * session died), so the hop is handled here: CAS → sign-in required, any
     * other 302 → one follow with the shared cookie jar.
     */
    fun download(
        courseId: String,
        contentId: String,
        attachmentId: String,
        allowRelogin: Boolean = true,
    ): ByteArray = withRelogin(allowRelogin) {
        fetchBytes(
            "/learn/api/public/v1/courses/${BbWire.bracket(courseId)}/contents/" +
                "${BbWire.bracket(contentId)}/attachments/$attachmentId/download",
        )
    }

    /** Inline files a document body points at (`bbcswebdav/…`, root-relative). */
    fun downloadInline(path: String): ByteArray = fetchBytes("/" + path.trimStart('/'))

    private fun fetchBytes(path: String): ByteArray {
        val url = if (path.startsWith("http")) path else Hosts.BLACKBOARD + path
        val request = Request.Builder().url(url).get().header("User-Agent", CasLogin.UA).build()
        val first = try {
            http.newCall(request).execute()
        } catch (e: IOException) {
            throw ApiException(e.message ?: "network error")
        }
        first.use {
            if (it.code in intArrayOf(301, 302, 303, 307, 308)) {
                val location = it.header("Location").orEmpty()
                if (location.contains("cas.sustech.edu.cn")) {
                    throw ApiException("Blackboard session expired", signInRequired = true)
                }
                val resolved = if (location.startsWith("http")) location else Hosts.BLACKBOARD + location
                val second = try {
                    httpFollow.newCall(
                        Request.Builder().url(resolved).get().header("User-Agent", CasLogin.UA).build(),
                    ).execute()
                } catch (e: IOException) {
                    throw ApiException(e.message ?: "network error")
                }
                second.use { return readBytesOnce(it) }
            }
            if (it.code == 401) throw ApiException("Blackboard session expired", signInRequired = true)
            if (it.code >= 400) throw ApiException("Blackboard answered HTTP ${it.code}")
            return readBytesOnce(it)
        }
    }

    /** An OkHttp body is single-use: read it once, then measure what you read. */
    private fun readBytesOnce(response: okhttp3.Response): ByteArray {
        val body = response.body ?: throw ApiException("Blackboard sent an empty file")
        val declared = body.contentLength()
        if (declared > maxAttachmentBytes) throw ApiException("That file is too large to open in the app")
        val bytes = body.bytes()
        if (bytes.isEmpty()) throw ApiException("Blackboard sent an empty file")
        if (bytes.size > maxAttachmentBytes) throw ApiException("That file is too large to open in the app")
        return bytes
    }

    // -- Submission -----------------------------------------------------------

    /**
     * The assignment upload form, exactly as BB renders it.
     *
     * The nonce in it is session-bound and changes on every GET, so the form is
     * fetched immediately before it is used and never reused.
     */
    fun submissionForm(courseId: String, contentId: String, allowRelogin: Boolean = true): BbSubmit.Form =
        withRelogin(allowRelogin) {
            val html = getHtml(
                "/webapps/assignment/uploadAssignment?action=newAttempt" +
                    "&content_id=${BbWire.bracket(contentId)}&course_id=${BbWire.bracket(courseId)}",
            )
            val form = BbSubmit.parse(html)
            if (!BbSubmit.isUsable(form)) {
                throw ApiException("Blackboard did not return a usable submission form")
            }
            form
        }

    /** How many attempts this account already has on [contentId]'s column. */
    fun attemptCount(courseId: String, contentId: String, allowRelogin: Boolean = true): Int =
        withRelogin(allowRelogin) {
            Cache.invalidate("bb.assessment.")
            val result = assessment(courseId, contentId)
            if (result.state == SubmissionState.UNKNOWN) throw ApiException("Blackboard submission state unavailable")
            result.attempts.count { it.status in setOf("Completed", "NeedsGrading", "NeedsGradingAgain") }
        }

    /**
     * Posts one submission. **There is no retry and no redirect follow**: BB has
     * no way to withdraw an attempt, so a second POST after an ambiguous answer
     * could create exactly the mess this app must never make. The caller reports
     * the status and re-reads [attemptCount] to find out what actually happened.
     */
    fun postSubmission(
        form: BbSubmit.Form,
        file: MemoryFile,
        courseId: String,
        contentId: String,
    ): Int {
        val staged = BbSubmit.stage(form, file.name)
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
        staged.fields.forEach { (name, value) -> body.addFormDataPart(name, value) }
        body.addFormDataPart(
            staged.filePart,
            file.name,
            file.bytes.toRequestBody("application/octet-stream".toMediaTypeOrNull()),
        )
        val referer = Hosts.BLACKBOARD + "/webapps/assignment/uploadAssignment?content_id=" +
            "${BbWire.bracket(contentId)}&course_id=${BbWire.bracket(courseId)}&mode=view"
        val request = Request.Builder()
            .url(Hosts.BLACKBOARD + "/webapps/assignment/uploadAssignment?action=submit")
            .post(body.build())
            .header("User-Agent", CasLogin.UA)
            .header("Referer", referer)
            .build()
        return try {
            http.newCall(request).execute().use { it.code }
        } catch (e: IOException) {
            throw ApiException(e.message ?: "network error")
        }
    }

    // -- Transport ------------------------------------------------------------

    /** HTML body of a Blackboard page (the upload form is not JSON). */
    private fun getHtml(path: String): String {
        val request = Request.Builder()
            .url(Hosts.BLACKBOARD + path)
            .get()
            .header("User-Agent", CasLogin.UA)
            .build()
        val (code, text) = try {
            http.newCall(request).execute().use { it.code to it.body?.string().orEmpty() }
        } catch (e: IOException) {
            throw ApiException(e.message ?: "network error")
        }
        if (code == 401) throw ApiException("Blackboard session expired", signInRequired = true)
        if (code >= 400) throw ApiException("Blackboard answered HTTP $code")
        return text
    }

    private fun getJson(path: String): JSONObject {
        val request = Request.Builder()
            .url(Hosts.BLACKBOARD + path)
            .get()
            .header("User-Agent", CasLogin.UA)
            .header("Accept", "application/json")
            .build()
        val text = try {
            http.newCall(request).execute().use { response ->
                when {
                    // BB's only stale signal: a plain 401 on every REST call.
                    response.code == 401 -> throw ApiException(
                        "Blackboard session expired",
                        signInRequired = true,
                    )
                    response.code >= 400 -> throw ApiException(
                        "Blackboard answered HTTP ${response.code}",
                    )
                    else -> response.body?.string().orEmpty()
                }
            }
        } catch (e: IOException) {
            throw ApiException(e.message ?: "network error")
        }
        val trimmed = text.trimStart()
        // Blackboard's REST API only ever answers JSON. An HTML body at HTTP
        // 200 means SSO bounced us to the sign-in page — that is an expired
        // session, not a mystery failure, and the screens must say so.
        if (!trimmed.startsWith("{")) {
            throw ApiException("Blackboard session expired", signInRequired = true)
        }
        return try {
            JSONObject(trimmed)
        } catch (_: Exception) {
            throw ApiException("Blackboard returned malformed JSON")
        }
    }
}
