package co.tracesource.sdk.tracesight

import co.tracesource.sdk.internal.ApiClient
import co.tracesource.sdk.tracesight.internal.WireCamera
import co.tracesource.sdk.tracesight.internal.WireCheck
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WireTest {
    private fun check(result: String, region: String, x: String = "0.2") = ApiClient.json.decodeFromString<WireCheck>(
        """{"checkId":"chk_8Ka1","productId":"p","version":1,"itemId":null,"status":"completed","result":"$result","finalResult":null,
        "mode":"live","createdAt":"2027-02-03T09:11:02Z","finishedAt":"2027-02-03T09:11:03Z","addedLater":{"a":1},"regions":[
        {"regionId":"a","name":"A","result":"$region","reason":"new_reason","message":"","box":{"x":$x,"y":0.5,"width":0.1,"height":0.2},
        "expected":["brown",null],"seen":"1"}],"retake":null,"decision":null,"replaces":null,"photo":null,"failure":null}""",
    ).read()

    @Test
    fun aWordFromLaterNeverBecomesAPass() {
        val check = check("almost", "nearly")
        assertEquals(CheckResult.Unknown, check.result)
        assertTrue(check.needsPerson)
        assertEquals(RegionResult.Unsure, check.regions.single().result)
        assertNull(check.regions.single().reason)
    }

    @Test
    fun aDecisionNeedNotSayWho() {
        val text = """{"checkId":"c","productId":"p","version":1,"itemId":"i","status":"completed","result":"review","finalResult":"pass","mode":"test",
            "createdAt":"2027-02-03T09:11:02Z","decision":{"decision":"pass","decidedBy":null,"decidedAt":"2027-02-03T09:12:02Z","note":null},
            "earlierChecks":{"fail":2,"review":1}}"""
        val check = ApiClient.json.decodeFromString<WireCheck>(text).read()
        assertEquals(Decision.Pass to null, check.decision?.let { it.decision to it.decidedBy })
        assertEquals(EarlierChecks(fail = 2, review = 1), check.earlierChecks)
    }

    @Test
    fun readsColoursAndOneLabel() = with(check("fail", "fail").regions.single()) {
        assertEquals(listOf("brown", null), expected)
        assertEquals(listOf<String?>("1"), seen)
    }

    @Test
    fun aPhotoSizeTheContractForbidsIsABrokenAnswer() {
        fun camera(width: Int) = ApiClient.json.decodeFromString<WireCamera>(
            """{"version":1,"photoSize":{"width":$width,"height":1200},"limits":{"blurMinVariance":100,"glareLevel":250,"glareMaxShare":0.01,
            "exposureMin":25,"exposureMax":230,"framingContrast":25,"framingMinMargin":0.01,"framingMinIou":0.5,"guide":null}}""",
        )
        assertEquals(1600, camera(1600).photoSize.width)
        listOf(0, 2049, Int.MAX_VALUE).forEach { assertFailsWith<IllegalArgumentException>("$it") { camera(it) } }
    }

    /** A frame far outside the photo could keep a phone drawing for ever. */
    @Test
    fun aRegionStaysInsideThePhoto() = listOf("-3", "1e300").forEach {
        val box = check("fail", "fail", x = it).regions.single().box
        assertTrue(box.x in 0.0..1.0 && box.x + box.width <= 1.0, "$box")
    }
}
