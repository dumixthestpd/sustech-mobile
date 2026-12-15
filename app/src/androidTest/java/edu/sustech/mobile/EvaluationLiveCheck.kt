package edu.sustech.mobile

import android.app.Instrumentation
import android.os.Bundle
import edu.sustech.mobile.core.App
import edu.sustech.mobile.core.Credentials
import edu.sustech.mobile.tis.evaluation.EvaluationKind
import edu.sustech.mobile.tis.evaluation.EvaluationApi
import edu.sustech.mobile.tis.evaluation.EvaluationForm
import edu.sustech.mobile.tis.evaluation.EvaluationRejection
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import okio.Buffer

/** Only reads reach TIS. A separate mock client rejects final writes locally. */
class EvaluationLiveCheck(private val instrument: Instrumentation) {
    private fun simulate(form: EvaluationForm) {
        val flags = mutableListOf<String>()
        var path = ""
        // This client never proceeds down the network chain. Forward only GETs and the page navigation read to the signed-in client.
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            path = request.url.encodedPath.substringAfterLast('/')
            if (path == "stepUpAndDownEvaluationMessage" || (request.method == "GET" && path != "submitSaveEvaluation")) {
                return@addInterceptor App.httpNoRedirect.newCall(request).execute()
            }
            check(path == "submitSaveEvaluation")
            val buffer = Buffer()
            checkNotNull(request.body).writeTo(buffer)
            val body = JSONObject(buffer.readUtf8())
            flags += body.getString("pjzt")
            val reply = if (flags.last() == "1") """{"code":400,"msg":"local-only"}"""
                else """{"code":200,"result":[{"pjid":"mock-${flags.size}"}]}"""
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(reply.toResponseBody()).build()
        }.build()
        val failure = runCatching { EvaluationApi(client).submit(form) }.exceptionOrNull()
        check(failure is EvaluationRejection && failure.reason == "local-only") {
            "Stopped ${flags.size} $path ${failure?.message?.take(48)}"
        }
        check(flags == List(form.pages.size - 1) { "2" } + "1")
    }

    fun run() {
        val result = Bundle()
        var code = 0
        var phase = "account"
        var completed = 0
        try {
            App.init(instrument.targetContext)
            val attempt = checkNotNull(Credentials.snapshot())
            phase = "task list"
            val tasks = App.evaluations.tasks()
            check(tasks.isNotEmpty())
            val categories = tasks.filter { it.editable }.groupBy { it.category }
            check(categories.isNotEmpty())
            val observations = mutableListOf<String>()
            tasks.filter { it.status == "3" }.forEach { task ->
                phase = "saved draft"
                val saved = App.evaluations.load(task)
                if (saved.missingRequired() == null) {
                    val preview = saved.submissionBodies()
                    check(preview.last().getString("pjzt") == "1")
                    check(preview.dropLast(1).all { it.getString("pjzt") == "2" })
                    phase = "simulated submission"
                    simulate(saved)
                    observations += "saved ${saved.pages.size} pages/${saved.questions.size} answers simulated"
                }
            }
            categories.values.forEach { rows ->
                phase = "questionnaire ${completed+1}"
                val form = App.evaluations.load(rows.first())
                check(form.pages.isNotEmpty() && form.questions.isNotEmpty())
                val untouched = form.questions.filter { it.kind != EvaluationKind.RATING }.associate { it.key to it.answer }
                val rating = form.questions.first { it.kind == EvaluationKind.RATING }
                form.answer(rating.key, 6)
                form.quickScore(9)
                check(rating.answer == 6)
                check(form.questions.filter { it.kind != EvaluationKind.RATING }.all { it.answer == untouched[it.key] })
                repeat(form.pages.size) { page ->
                    val body = form.draftBody(page)
                    check(body.getString("pjzt") == "2")
                    check(body.getJSONArray("pjjglist").getJSONObject(0).getString("sfnm") == "1")
                }
                observations += "${form.pages.size}pages/${form.questions.size}questions"
                completed++
            }
            check(Credentials.isCurrent(attempt))
            result.putString("stream", "PASS: native signed-in evaluation reads: ${tasks.size} tasks, ${categories.size} categories; ${observations.joinToString()}. Manual rating preserved; workload/comments untouched; No writes reached TIS.\n")
            code = -1
        } catch(error: Throwable) {
            val problem = (error as? edu.sustech.mobile.tis.evaluation.EvaluationException)?.problem?.name ?: error.javaClass.simpleName
            result.putString("stream", "FAIL: native read-only evaluation check ($problem; $phase; $completed categories complete). ${error.message?.take(140).orEmpty()} No save or submission.\n")
        }
        instrument.finish(code, result)
    }
}
