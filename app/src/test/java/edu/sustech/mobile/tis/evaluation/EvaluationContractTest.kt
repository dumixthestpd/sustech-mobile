package edu.sustech.mobile.tis.evaluation

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EvaluationContractTest {
    @Test fun `backend provides the UI contract with read only question answers`() {
        val names = listOf("EvaluationTask", "EvaluationOption", "EvaluationKind", "EvaluationQuestion",
            "EvaluationForm", "EvaluationApi", "EvaluationException", "EvaluationProblem")
        for (name in names) {
            val type = runCatching { Class.forName("edu.sustech.mobile.tis.evaluation.$name") }.getOrNull()
            assertNotNull("Missing evaluation backend class $name", type)
        }
        val question = Class.forName("edu.sustech.mobile.tis.evaluation.EvaluationQuestion")
        assertTrue("Answers must only change through form.answer", question.methods.none { it.name == "setAnswer" })
    }
}
