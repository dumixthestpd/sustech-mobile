package edu.sustech.mobile.tis.evaluation

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

internal fun fixturePages(): List<JSONObject> {
    val text = EvaluationModelsTest::class.java.getResource("/tis/evaluation/evaluation-pages.json")!!.readText()
    val array = JSONArray(text)
    return (0 until array.length()).map { array.getJSONObject(it) }
}

internal fun fixtureTask(status: String = "0"): EvaluationTask = EvaluationTask(
    JSONObject().put("id", "fixture-row").put("rwid", "fixture-task").put("wjid", "form-0")
        .put("xnxq", "2026-20271").put("pjrdm", "fixture-student").put("lsjgzt", status)
        .put("bpdm", "subject-0").put("rwh", "fixture-section").put("kcdm", "TEST101")
        .put("kcmc", "Fixture course").put("skjsmc", "Fixture teacher").put("ctyxdm", "fixture-department"),
    "Theory", "2026-12-26 00:00:00",
)

internal fun expectProblem(problem: EvaluationProblem, block: () -> Unit): EvaluationException {
    try { block() } catch (e: EvaluationException) {
        assertEquals(problem, e.problem)
        return e
    }
    throw AssertionError("Expected $problem")
}

class EvaluationModelsTest {
    @Test fun `page ratings stay local and full questionnaire preserves existing answers`() {
        val f = form()
        val first = f.questions.first()
        f.answer(first.key, 0)
        f.quickScore(7, page = 0)
        assertEquals(0, first.answer)
        assertTrue(f.questions.filter { it.page != 0 }.all { it.answer == null })
        f.quickScore(9, replace = true, page = 1)
        f.quickScore(5)
        assertTrue(f.questions.filter { it.page == 1 && it.kind == EvaluationKind.RATING }.all { it.answer == 9 })
        assertEquals(0, first.answer)
        assertTrue(f.questions.filter { it.kind != EvaluationKind.RATING }.all { it.answer == null })
    }

    private fun form(pages: List<JSONObject> = fixturePages(), task: EvaluationTask = fixtureTask()) =
        EvaluationForm(task, "fixture-student", pages)

    @Test fun `all three fixture pages and eighteen questions retain server scales and titles`() {
        val f = form()
        assertEquals(3, f.pages.size)
        assertEquals(listOf("Fixture page 1", "Fixture page 2", "Fixture page 3"), f.titles)
        assertEquals(18, f.questions.size)
        assertEquals(16, f.questions.count { it.kind == EvaluationKind.RATING })
        assertTrue(f.questions.filter { it.kind == EvaluationKind.RATING }.all { it.maximum == 10 && it.required })
        assertEquals("不同意 Disagree", f.questions.first().labelLeft)
        assertEquals("同意 Agree", f.questions.first().labelRight)
        assertEquals("76995", f.questions.single { it.kind == EvaluationKind.CHOICE }.options.first().id)
        assertEquals("1小时 1h", f.questions.single { it.kind == EvaluationKind.CHOICE }.options.first().label)
        assertTrue(f.questions.all { it.answer == null })
    }

    @Test fun `task keys include term task questionnaire subject and section without delimiter collisions`() {
        val task = fixtureTask()
        assertEquals("Fixture course", task.name)
        assertEquals("TEST101", task.code)
        assertEquals("Fixture teacher", task.teacher)
        for (field in listOf("xnxq", "rwid", "wjid", "bpdm", "rwh")) {
            val other = EvaluationTask(JSONObject(task.raw.toString()).put(field, "different"), task.category, task.deadline)
            assertNotEquals("Key omitted $field", task.key, other.key)
        }
        val left = EvaluationTask(JSONObject(task.raw.toString()).put("bpdm", "a:b").put("rwh", "c"), "", "")
        val right = EvaluationTask(JSONObject(task.raw.toString()).put("bpdm", "a").put("rwh", "b:c"), "", "")
        assertNotEquals(left.key, right.key)
    }

    @Test fun `quick score preserves existing zero and manual answers and never invents workload or text`() {
        val pages = fixturePages()
        pages[0].getJSONObject("pjxtWjWjbReturnEntity").getJSONArray("wjzblist").getJSONObject(0)
            .getJSONArray("tklist").getJSONObject(0).put("tmxxda", JSONArray().put(0))
        val f = form(pages)
        f.answer(f.questions[1].key, 6)
        f.quickScore(9)
        assertEquals(0, f.questions[0].answer)
        assertEquals(6, f.questions[1].answer)
        assertEquals(14, f.questions.count { it.answer == 9 })
        assertTrue(f.questions.filter { it.kind != EvaluationKind.RATING }.all { it.answer == null })
        f.quickScore(8, replace = true)
        assertEquals(16, f.questions.count { it.answer == 8 })
    }

    @Test fun `draft uses weighted sum and first metadata row with only the observed draft wire fields`() {
        val pages = fixturePages()
        pages[0].getJSONArray("pjxtPjjgPjjgckb").put(
            JSONObject(pages[0].getJSONArray("pjxtPjjgPjjgckb").getJSONObject(0).toString()).put("bprdm", "companion"),
        )
        val f = form(pages)
        f.quickScore(10)
        val prior = JSONArray().put(JSONObject().put("pjid", "previous"))
        val body = f.draftBody(0, prior)
        assertEquals("2", body.getString("pjzt"))
        assertEquals("previous", body.getJSONArray("pjidlist").getJSONObject(0).getString("pjid"))
        val row = body.getJSONArray("pjjglist").getJSONObject(0)
        assertEquals(70.0, row.getDouble("pjdf"), 0.000001)
        assertEquals("subject-0", row.getString("bprdm"))
        assertEquals("subject-0-fixture-student", row.getString("zsxz"))
        assertEquals(1, row.getInt("pjsx"))
        assertEquals("1", row.getString("sfxxpj"))
        val answer = row.getJSONArray("pjxxlist").getJSONObject(0)
        assertEquals(10, answer.getJSONArray("xxdalist").getInt(0))
        assertEquals("form-0", answer.getString("wjid"))
        assertEquals("fixture-task", answer.getString("wjssrwid"))
        assertFalse(answer.has("dalx"))
        assertFalse(answer.has("daz"))
        assertEquals(30.0, f.draftBody(1).getJSONArray("pjjglist").getJSONObject(0).getDouble("pjdf"), 0.000001)
    }

    @Test fun `anonymity is explicitly forced for null metadata and all prior receipt rows`() {
        val pages = fixturePages()
        pages.forEach { it.getJSONArray("pjxtPjjgPjjgckb").getJSONObject(0).put("sfnm", JSONObject.NULL) }
        val f = form(pages)
        val prior = JSONArray().put(JSONObject().put("pjid", "one").put("sfnm", JSONObject.NULL))
            .put(JSONObject().put("pjid", "two").put("sfnm", "0"))
        val body = f.draftBody(1, prior)
        assertEquals("1", body.getJSONArray("pjjglist").getJSONObject(0).getString("sfnm"))
        assertTrue(body.getJSONArray("pjidlist").objects().all { it.getString("sfnm") == "1" })
        assertTrue(prior.getJSONObject(0).isNull("sfnm"))
    }

    @Test fun `saved forms retain wire ratings and use the first role on later pages`() {
        val pages = fixturePages()
        pages[0].getJSONObject("pjxtWjWjbReturnEntity").getJSONArray("wjzblist")
            .getJSONObject(0).getJSONArray("tklist").getJSONObject(0).put("tmxxda", JSONArray().put("8.0"))
        pages[1].getJSONArray("pjxtPjjgPjjgckb").getJSONObject(0).put("pjrjsdm", "other")
        val f = form(pages)
        fun row(i: Int) = f.draftBody(i).getJSONArray("pjjglist").getJSONObject(0)
        fun rating() = row(0).getJSONArray("pjxxlist").getJSONObject(0).getJSONArray("xxdalist").get(0)
        assertEquals("8.0", rating())
        f.answer(f.questions.first().key, 7)
        assertEquals(7, rating())
        assertEquals(row(0).getString("pjrjsdm"), row(1).getString("zsxz"))
        assertEquals("other", row(1).getString("pjrjsdm"))
        assertEquals("", row(2).getJSONArray("pjxxlist").getJSONObject(1).getString("wtjjy"))
    }

    @Test fun `zero real choice ids and each text suboption serialize without changing source pages`() {
        val pages = fixturePages()
        val rawText = pages[2].getJSONObject("pjxtWjWjbReturnEntity").getJSONArray("wjzblist")
            .getJSONObject(2).getJSONArray("tklist").getJSONObject(0)
        rawText.getJSONArray("tmxxlist").put(JSONObject().put("tmxxid", "second-text").put("xxmc", "Other feedback")
            .put("xxda", JSONArray().put("Saved comment")))
        val f = form(pages)
        f.answer(f.questions.first().key, 0)
        val choice = f.questions.single { it.kind == EvaluationKind.CHOICE }
        f.answer(choice.key, choice.options[1].id)
        val texts = f.questions.filter { it.kind == EvaluationKind.TEXT }
        assertEquals("Saved comment", texts[1].answer)
        assertTrue(texts[1].text.contains("Other feedback"))
        f.answer(texts[0].key, "Specific feedback")
        assertEquals(0, f.draftBody(0).getJSONArray("pjjglist").getJSONObject(0)
            .getJSONArray("pjxxlist").getJSONObject(0).getJSONArray("xxdalist").getInt(0))
        val answers = f.draftBody(2).getJSONArray("pjjglist").getJSONObject(0).getJSONArray("pjxxlist")
        assertEquals("76996", answers.getJSONObject(1).getJSONArray("xxdalist").getString(0))
        assertEquals("77008", answers.getJSONObject(2).getString("wjstctid"))
        assertEquals("Specific feedback", answers.getJSONObject(2).getJSONArray("xxdalist").getString(0))
        assertEquals("second-text", answers.getJSONObject(3).getString("wjstctid"))
        assertEquals("Saved comment", answers.getJSONObject(3).getJSONArray("xxdalist").getString(0))
        assertEquals(0, rawText.getJSONArray("tmxxlist").getJSONObject(0).getJSONArray("xxda").length())
        f.answer(texts[0].key, "")
        assertEquals(0, f.draftBody(2).getJSONArray("pjjglist").getJSONObject(0).getJSONArray("pjxxlist")
            .getJSONObject(2).getJSONArray("xxdalist").length())
    }

    @Test fun `scales come from txlx and bad answers cannot partially apply a quick fill`() {
        val pages = fixturePages()
        val first = pages[0].getJSONObject("pjxtWjWjbReturnEntity").getJSONArray("wjzblist")
            .getJSONObject(0).getJSONArray("tklist")
        first.getJSONObject(1).put("txlx", "2")
        val f = form(pages)
        assertEquals(5, f.questions[1].maximum)
        assertThrows(IllegalArgumentException::class.java) { f.quickScore(9) }
        assertTrue(f.questions.all { it.answer == null })
        for (bad in listOf(-1, 11, true, 1.2, "9")) {
            assertThrows(IllegalArgumentException::class.java) { f.answer(f.questions[0].key, bad) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            f.answer(f.questions.single { it.kind == EvaluationKind.CHOICE }.key, "unknown")
        }
        assertThrows(IllegalArgumentException::class.java) {
            f.answer(f.questions.single { it.kind == EvaluationKind.TEXT }.key, 4)
        }
        assertThrows(IllegalArgumentException::class.java) { f.answer("missing", 1) }
    }

    @Test fun `completed withdrawn closed and proxy tasks never become draft bodies`() {
        for (status in listOf("1", "2", "4", "5", "unknown")) {
            val task = fixtureTask(status)
            assertFalse(task.editable)
            expectProblem(EvaluationProblem.READ_ONLY) { form(task = task).draftBody(0) }
        }
        for ((field, value) in listOf("proxyFlag" to "1", "proxyFlag" to "true", "proxyTargetCode" to "other")) {
            val base = fixtureTask()
            val task = EvaluationTask(JSONObject(base.raw.toString()).put(field, value), "", "")
            assertFalse(task.editable)
            expectProblem(EvaluationProblem.READ_ONLY) { form(task = task).draftBody(0) }
        }
        assertTrue(fixtureTask("3").editable)
    }

    @Test fun `conditional unknown and department sections require official fallback instead of dropping questions`() {
        for ((field, value) in listOf("sfyct" to "2", "sfzjt" to "1", "tmlx" to "99", "txlx" to "99")) {
            val pages = fixturePages()
            pages[0].getJSONObject("pjxtWjWjbReturnEntity").getJSONArray("wjzblist").getJSONObject(0)
                .getJSONArray("tklist").getJSONObject(0).put(field, value)
            expectProblem(EvaluationProblem.UNSUPPORTED) { form(pages) }
        }
        val pages = fixturePages()
        pages[0].getJSONObject("pjxtWjWjbReturnEntity").put("yxwjzblist", JSONArray().put(JSONObject().put("zmc", "Department")))
        expectProblem(EvaluationProblem.UNSUPPORTED) { form(pages) }
    }

    @Test fun `delegated or completed metadata on any page blocks editing`() {
        for ((field, value) in listOf("proxyFlag" to "1", "proxyTargetCode" to "other", "lsjgzt" to "2", "lsjgzt" to "5")) {
            val pages = fixturePages()
            pages[2].getJSONArray("pjxtPjjgPjjgckb").getJSONObject(0).put(field, value)
            expectProblem(EvaluationProblem.READ_ONLY) { form(pages) }
        }
    }

    @Test fun `mismatched owner term section or page identity fails before serialization`() {
        for ((field, value) in listOf("pjrdm" to "other", "xnxq" to "other", "rwh" to "other", "wjid" to "other")) {
            val pages = fixturePages()
            pages[1].getJSONArray("pjxtPjjgPjjgckb").getJSONObject(0).put(field, value)
            expectProblem(if (field == "pjrdm") EvaluationProblem.ACCOUNT_CHANGED else EvaluationProblem.UNSUPPORTED) { form(pages) }
        }
    }
    @Test fun `lab teacher questionnaire accepts grouped sections bound to the selected context`() {
        val pages = fixturePages()
        val teacher = pages[1]
        val meta = teacher.getJSONArray("pjxtPjjgPjjgckb").getJSONObject(0)
        val courses = "TEST101,TEST101,TEST101,TEST101"
        val sections = "other-1,fixture-section,other-2,other-3"
        meta.put("kcdm",courses).put("rwh",sections)
        teacher.put("onesjmap",JSONObject().put("PJRDM","fixture-student")
            .put("KCDM","TEST101").put("RWH","fixture-section"))
        val actual = form(pages)
        val row = actual.draftBody(1).getJSONArray("pjjglist").getJSONObject(0)
        assertEquals(courses,row.getString("kcdm"))
        assertEquals(sections,row.getString("rwh"))
        teacher.getJSONObject("onesjmap").put("PJRDM","another-student")
        expectProblem(EvaluationProblem.UNSUPPORTED) { form(pages) }
    }

}
