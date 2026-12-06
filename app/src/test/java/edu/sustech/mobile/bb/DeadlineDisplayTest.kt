package edu.sustech.mobile.bb

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class DeadlineDisplayTest {
    private val now=Instant.parse("2026-11-23T00:00:00Z")
    private fun row(id:String,seconds:Long=3600)=BbApi.Deadline("Course",id,"11-23 09:00",now.plusSeconds(seconds),"course",id,"column-$id")
    private fun submitted(id:String,seconds:Long=3600,score:String?=null)=DeadlineEntry(row(id,seconds),BbAssessment("course",id,"column-$id",id,SubmissionState.SUBMITTED,
        listOf(BbAttempt("attempt","Completed",score,"Teacher feedback","2026-11-22")),"100",score,if(score==null)"" else "Graded"))

    @Test fun `off hides submitted work while preserving pending deadlines`() {
        val pending=row("pending")
        assertEquals(listOf(pending),DeadlineDisplay.select(listOf(pending),listOf(submitted("done")),false,now).map{it.deadline})
    }
    @Test fun `on appends upcoming then recently closed submitted work after pending`() {
        val pending=row("pending",7200)
        val rows=DeadlineDisplay.select(listOf(pending),listOf(submitted("old",-7200),submitted("future",3600),submitted("recent",-60)),true,now)
        assertEquals(listOf("pending","future","recent","old"),rows.map{it.deadline.title})
    }
    @Test fun `unknown or draft records never masquerade as submitted`() {
        val done=submitted("done")
        val unknown=done.copy(assessment=done.assessment!!.copy(state=SubmissionState.UNKNOWN))
        val draft=done.copy(assessment=done.assessment!!.copy(state=SubmissionState.DRAFT))
        assertTrue(DeadlineDisplay.select(emptyList(),listOf(unknown,draft),true,now).isEmpty())
    }
    @Test fun `submitted overrides duplicate pending identity and output is unique`() {
        val done=submitted("same")
        val rows=DeadlineDisplay.select(listOf(done.deadline,done.deadline),listOf(done,done),true,now)
        assertEquals(1,rows.size);assertTrue(rows.single().submitted)
    }
    @Test fun `past unsubmitted stays hidden but submitted past work can be reviewed`() {
        assertEquals(listOf("done"),DeadlineDisplay.select(listOf(row("missed",-60)),listOf(submitted("done",-60)),true,now).map{it.deadline.title})
    }
    @Test fun `published zero grade is graded while unpublished and pending grade are not`() {
        assertTrue(submitted("zero",score="0").graded)
        val plain=submitted("plain")
        assertFalse(plain.graded)
        assertFalse(plain.copy(assessment=plain.assessment!!.copy(attempts=listOf(BbAttempt("a","NeedsGrading","0","","")))).graded)
    }
    @Test fun `column identity distinguishes rows without a content id`() {
        val a=row("a").copy(contentId="")
        val b=row("b").copy(contentId="")
        assertEquals(2,DeadlineDisplay.select(listOf(a,b),emptyList(),false,now).size)
    }
}
