package edu.sustech.mobile.tis.evaluation

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.round

enum class EvaluationProblem { AUTH, UNSUPPORTED, READ_ONLY, ACCOUNT_CHANGED, SAVE_UNCONFIRMED, SERVER }

open class EvaluationException(val problem: EvaluationProblem, message: String) : Exception(message)

/** Identity includes the evaluated subject and teaching section, not just the course code. */
data class EvaluationTask(val raw: JSONObject, val category: String, val deadline: String) {
    val key: String = JSONArray(listOf(raw.string("xnxq"), raw.string("rwid"), raw.string("wjid"),
        raw.string("bpdm").ifEmpty { raw.string("bprdm") }, raw.string("rwh"))).toString()
    val name: String = raw.string("kcmc")
    val code: String = raw.string("kcdm")
    val teacher: String = raw.string("skjsmc").ifEmpty { raw.string("bpmc") }
    val status: String = raw.string("lsjgzt")
    val editable: Boolean = status in setOf("0", "3") && !raw.isProxy()

    internal fun requireEditable() {
        if (!editable || raw.string("lsjgzt") !in setOf("0", "3") || raw.isProxy()) {
            throw EvaluationException(EvaluationProblem.READ_ONLY, "This evaluation cannot be edited; use the official page.")
        }
        if (key != EvaluationTask(raw, category, deadline).key) {
            throw EvaluationException(EvaluationProblem.ACCOUNT_CHANGED, "Evaluation identity changed; reload the evaluation.")
        }
    }
}

data class EvaluationOption(val id: String, val label: String)
enum class EvaluationKind { RATING, CHOICE, TEXT }

/** Answers are owned by the form so callers cannot bypass its validation. */
class EvaluationQuestion internal constructor(
    val key: String,
    val id: String,
    val text: String,
    val kind: EvaluationKind,
    val page: Int,
    val maximum: Int,
    val required: Boolean,
    val options: List<EvaluationOption>,
    val labelLeft: String,
    val labelRight: String,
    internal val raw: JSONObject,
    internal val optionId: String,
    private val readAnswer: () -> Any?,
) {
    val answer: Any? get() = readAnswer()
}

/** All page indices are zero based, including question.page and draftBody(page). */
class EvaluationForm(val task: EvaluationTask, val owner: String, pages: List<JSONObject>) {
    private val source = pages.map { JSONObject(it.toString()) }
    val pages: List<JSONObject> get() = source.map { JSONObject(it.toString()) }
    private val answers = linkedMapOf<String, Any?>()
    val questions: List<EvaluationQuestion>
    val titles: List<String>
    internal var accountSid: String? = null
    internal var accountRevision: Any? = null
    internal var confirmedReceipts: JSONArray = JSONArray()
    @Volatile internal var uncertain: Boolean = false

    init {
        if (owner.isBlank() || task.raw.string("pjrdm") != owner) {
            throw EvaluationException(EvaluationProblem.ACCOUNT_CHANGED, "Evaluation belongs to another account.")
        }
        unsupportedIf(source.isEmpty() || source.size > 12, "Unsupported evaluation page count.")
        val parsed = mutableListOf<EvaluationQuestion>()
        val seenPages = mutableSetOf<String>()
        titles = source.mapIndexed { pageIndex, page ->
            val entity = page.optJSONObject("pjxtWjWjbReturnEntity") ?: unsupported("Missing evaluation questionnaire.")
            val meta = page.optJSONArray("pjxtPjjgPjjgckb")?.optJSONObject(0) ?: unsupported("Missing evaluation target.")
            if (meta.string("pjrdm") != owner) {
                throw EvaluationException(EvaluationProblem.ACCOUNT_CHANGED, "Evaluation page belongs to another account.")
            }
            unsupportedIf(entity.string("wjfs") != "1" || (entity.optJSONArray("yxwjzblist")?.length() ?: 0) > 0,
                "This evaluation layout requires the official page.")
            unsupportedIf(!seenPages.add(entity.string("wjid")) || entity.string("wjid").isBlank(), "Repeated evaluation page.")
            val exactSubject = meta.string("kcdm") == task.code && meta.string("rwh") == task.raw.string("rwh")
            val courses = meta.string("kcdm").split(',').map { it.trim() }
            val groupedSections = meta.string("rwh").split(',').map { it.trim() }
            val context = page.optJSONObject("onesjmap")
            // Lab teacher forms group several sections of the same course. Preserve
            // the server's full group only when its original context binds our selection.
            val groupedTeacher = meta.string("pjlx") == "2" && courses.size > 1 && courses.size == groupedSections.size &&
                courses.all { it == task.code } && task.raw.string("rwh") in groupedSections &&
                context != null && context.string("KCDM") == task.code && context.string("RWH") == task.raw.string("rwh") &&
                context.string("PJRDM") == owner
            unsupportedIf(entity.string("rwid") != task.raw.string("rwid") ||
                meta.string("wjssrwid") != entity.string("rwid") || meta.string("wjid") != entity.string("wjid") ||
                meta.string("xnxq") != task.raw.string("xnxq") || !(exactSubject || groupedTeacher) || (pageIndex == 0 && entity.string("wjid") != task.raw.string("wjid")),
                "Evaluation page identity does not match the selected task.")
            if (listOf(meta, entity, page).any { it.isProxy() ||
                    (it.has("lsjgzt") && !it.isNull("lsjgzt") && it.string("lsjgzt") !in setOf("0", "3")) }) {
                throw EvaluationException(EvaluationProblem.READ_ONLY, "This evaluation page cannot be edited; use the official page.")
            }
            unsupportedIf(page.optJSONObject("pjmap") == null || page.optJSONObject("onesjmap") == null,
                "Missing evaluation page context.")
            val sections = entity.optJSONArray("wjzblist") ?: unsupported("Missing evaluation sections.")
            for (section in sections.objects()) {
                val rows = section.optJSONArray("tklist") ?: unsupported("Missing evaluation questions.")
                for (raw in rows.objects()) {
                    unsupportedIf(raw.string("sfyct") == "2" || raw.string("sfzjt") == "1",
                        "Conditional questions require the official page.")
                    val kind = when (raw.string("tmlx")) {
                        "5" -> EvaluationKind.RATING
                        "1" -> EvaluationKind.CHOICE
                        "6" -> EvaluationKind.TEXT
                        else -> unsupported("Unknown evaluation question type.")
                    }
                    val maximum = if (kind == EvaluationKind.RATING) when (raw.string("txlx")) {
                        "2" -> 5
                        "3" -> 100
                        "4" -> 10
                        else -> unsupported("Unknown rating scale.")
                    } else 0
                    val rawOptions = raw.optJSONArray("tmxxlist")?.objects().orEmpty()
                    val options = rawOptions.map { EvaluationOption(it.string("tmxxid"), it.string("xxmc")) }
                    unsupportedIf(options.any { it.id.isEmpty() } || options.map { it.id }.distinct().size != options.size ||
                        (kind != EvaluationKind.RATING && options.isEmpty()), "Unsupported evaluation options.")
                    val labels = raw.optJSONObject("jsonContent") ?: runCatching {
                        JSONObject(raw.string("jsonContent"))
                    }.getOrNull()
                    for (option in if (kind == EvaluationKind.TEXT) rawOptions else listOf(JSONObject())) {
                        val id = raw.string("tmid")
                        val optionId = if (kind == EvaluationKind.TEXT) option.string("tmxxid") else ""
                        val key = "$pageIndex:$id:$optionId"
                        unsupportedIf(id.isEmpty() || answers.containsKey(key), "Missing or duplicate question identity.")
                        val saved = if (kind == EvaluationKind.TEXT) option.optJSONArray("xxda") else raw.optJSONArray("tmxxda")
                        unsupportedIf(saved != null && saved.length() > 1, "Multiple answers require the official page.")
                        var answer = saved?.opt(0)?.takeUnless { it == JSONObject.NULL || it == "" }
                        if (kind == EvaluationKind.CHOICE) answer = answer?.toString()
                        // JSON numbers on readback may use a different numeric JVM representation.
                        if (kind == EvaluationKind.RATING && answer != null) {
                            val score = answer.toString().trim()
                            if (score.matches(Regex("[0-9]+([.]0+)?"))) answer = score.substringBefore('.').toIntOrNull() ?: answer
                        }
                        answers[key] = answer
                        val text = listOf(raw.string("tgmc"), if (kind == EvaluationKind.TEXT) option.string("xxmc") else "")
                            .filter { it.isNotBlank() }.joinToString("\n")
                        parsed += EvaluationQuestion(key, id, text, kind, pageIndex, maximum, raw.string("sfbd") == "1", options,
                            labels?.string("leftDegree").orEmpty().trim(), labels?.string("rightDegree").orEmpty().trim(),
                            raw, optionId) { answers[key] }
                    }
                }
            }
            entity.string("wjmc")
        }
        questions = parsed.toList()
        unsupportedIf(questions.isEmpty(), "Evaluation contains no supported questions.")
        for (question in questions) {
            try { validate(question, question.answer) } catch (_: IllegalArgumentException) {
                unsupported("The saved evaluation answer cannot be represented safely.")
            }
        }
    }

    private val initialAnswers = answers.toMap()

    internal fun matchesRemote(remote: EvaluationForm) = initialAnswers == remote.initialAnswers

    fun answer(key: String, value: Any?) {
        task.requireEditable()
        val question = questions.firstOrNull { it.key == key } ?: throw IllegalArgumentException("Unknown evaluation question.")
        validate(question, value)
        answers[key] = value
    }

    fun quickScore(score: Int, replace: Boolean = false, page: Int? = null) {
        require(page == null || page in source.indices)
        task.requireEditable()
        val selected = questions.filter { (page == null || it.page == page) && it.kind == EvaluationKind.RATING && (replace || it.answer == null) }
        selected.forEach { validate(it, score) }
        selected.forEach { answers[it.key] = score }
    }

    fun missingRequired() = questions.firstOrNull { it.required && it.answer?.toString().isNullOrBlank() }

    internal fun submissionBodies(): List<JSONObject> {
        require(missingRequired() == null)
        return source.indices.map { page ->
            draftBody(page).apply { if (page == source.lastIndex) put("pjzt", "1") }
        }
    }

    fun draftBody(page: Int, priorIds: JSONArray = JSONArray()): JSONObject {
        task.requireEditable()
        require(page in source.indices) { "Unknown evaluation page." }
        val data = source[page]
        val entity = data.getJSONObject("pjxtWjWjbReturnEntity")
        // The second server metadata row is a companion, not another evaluation target.
        val meta = data.getJSONArray("pjxtPjjgPjjgckb").getJSONObject(0)
        val row = JSONObject()
        for (field in ROW_FIELDS) row.put(field, meta.opt(field) ?: JSONObject.NULL)
        // The official UI explicitly assigns anonymity; metadata commonly contains null.
        row.put("sfnm", "1")
        row.put("pjmap", JSONObject(data.getJSONObject("pjmap").toString())).put("pjsx", 1)
            .put("sfxxpj", "1").put("zsxz", source.first().getJSONArray("pjxtPjjgPjjgckb").getJSONObject(0).opt("pjrjsdm") ?: JSONObject.NULL)
        val items = JSONArray()
        var score = 0.0
        for (question in questions.filter { it.page == page }) {
            val value = question.answer
            validate(question, value)
            val values = JSONArray()
            // The official page preserves the original wire type of saved ratings.
            val savedRating = question.raw.optJSONArray("tmxxda")?.opt(0) as? String
            if (value != null && value != "") {
                values.put(if (question.kind == EvaluationKind.RATING && initialAnswers[question.key] == value)
                    savedRating ?: value else value)
            }
            items.put(JSONObject().put("sjly", "1").put("stlx", question.raw.get("tmlx"))
                .put("wjid", entity.get("wjid")).put("wjssrwid", entity.get("rwid"))
                .put("wjstctid", question.optionId).put("wjstid", question.id).put("xxdalist", values).apply {
                    if (question.kind == EvaluationKind.CHOICE) put("wtjjy", question.raw.string("tmxxdaqt"))
                })
            if (value != null && question.kind == EvaluationKind.RATING) {
                score += (value as Int).toDouble() / question.maximum * question.raw.optDouble("tmfz", 0.0)
            } else if (value != null && question.kind == EvaluationKind.CHOICE) {
                score += question.raw.getJSONArray("tmxxlist").objects().first { it.string("tmxxid") == value }.optDouble("xxfz", 0.0)
            }
        }
        require(score.isFinite()) { "Invalid evaluation score." }
        row.put("pjxxlist", items).put("pjdf", round(score * 100000000.0) / 100000000.0)
        return JSONObject().put("pjidlist", anonymousReceipts(priorIds)).put("pjjglist", JSONArray().put(row)).put("pjzt", "2")
    }

    internal fun requireOwner(authenticatedOwner: String) {
        if (owner != authenticatedOwner || task.raw.string("pjrdm") != authenticatedOwner || source.any {
                it.getJSONArray("pjxtPjjgPjjgckb").getJSONObject(0).string("pjrdm") != authenticatedOwner
            }) {
            throw EvaluationException(EvaluationProblem.ACCOUNT_CHANGED, "Evaluation page belongs to another account.")
        }
    }

    private fun validate(question: EvaluationQuestion, value: Any?) {
        if (value == null) return
        require(when (question.kind) {
            EvaluationKind.RATING -> value is Int && value in 0..question.maximum
            EvaluationKind.CHOICE -> value is String && question.options.any { it.id == value }
            EvaluationKind.TEXT -> value is String
        }) { "Answer does not match the questionnaire's type, options or rating scale." }
    }

    private companion object {
        val ROW_FIELDS = ("bprdm bprmc kcdm kcmc pjfs pjid pjlx pjrdm pjrjsdm pjrxm rwh stzjid wjid wjssrwid " +
            "wtjjy xhgs xnxq sqzt yxfz sdrs skjc sfnm").split(" ")
    }
}

internal fun JSONObject.string(key: String): String = opt(key)?.takeUnless { it == JSONObject.NULL }?.toString().orEmpty()
internal fun JSONArray.objects(): List<JSONObject> = (0 until length()).map {
    optJSONObject(it) ?: unsupported("Malformed evaluation row.")
}
internal fun JSONObject.isProxy(): Boolean {
    val flag = string("proxyFlag").lowercase()
    return flag !in setOf("", "0", "false", "null") || string("proxyTargetCode") !in setOf("", "0", "null")
}
internal fun unsupported(message: String): Nothing = throw EvaluationException(EvaluationProblem.UNSUPPORTED, message)
internal fun anonymousReceipts(receipts: JSONArray): JSONArray = JSONArray().apply {
    for (receipt in JSONArray(receipts.toString()).objects()) put(receipt.put("sfnm", "1"))
}
private fun unsupportedIf(condition: Boolean, message: String) { if (condition) unsupported(message) }
