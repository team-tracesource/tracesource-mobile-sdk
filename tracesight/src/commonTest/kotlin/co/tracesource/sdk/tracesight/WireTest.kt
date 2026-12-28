package co.tracesource.sdk.tracesight

import co.tracesource.sdk.internal.ApiClient
import co.tracesource.sdk.tracesight.internal.WireCheck
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WireTest {
    private fun check(result: String, region: String) = ApiClient.json.decodeFromString<WireCheck>(
        """{"checkId":"chk_8Ka1","productId":"p","version":1,"itemId":null,"status":"completed","result":"$result","finalResult":null,
        "mode":"live","createdAt":"2027-02-03T09:11:02Z","finishedAt":"2027-02-03T09:11:03Z","addedLater":{"a":1},"regions":[
        {"regionId":"a","name":"A","result":"$region","reason":"new_reason","message":"","box":{"x":0.2,"y":0.5,"width":0.1,"height":0.2},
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
    fun readsColoursAndOneLabel() = with(check("fail", "fail").regions.single()) {
        assertEquals(listOf("brown", null), expected)
        assertEquals(listOf<String?>("1"), seen)
    }
}
