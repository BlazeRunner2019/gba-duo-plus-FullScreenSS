package com.khumam.gbaduo.update

import com.khumam.gbaduo.library.artwork.Http
import com.khumam.gbaduo.library.artwork.HttpResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class ForkUpdatesTest {

    private fun release(tag: String) = """
        {"tag_name":"$tag","draft":false,"prerelease":false,"body":"Build notes",
         "assets":[{"name":"GBA-Duo-Plus-SS-Full.apk","browser_download_url":"https://x/GBA-Duo-Plus-SS-Full.apk","size":42}]}
    """.trimIndent()

    private fun http(code: Int = 200, body: String = "", fail: Boolean = false) = object : Http {
        override fun get(url: String, headers: Map<String, String>): HttpResponse {
            if (fail) throw IOException("offline")
            return HttpResponse(code, body.toByteArray())
        }
    }

    @Test fun readsBuildNumberFromTag() {
        assertEquals(12, ForkUpdates.buildOf("ss-full-12"))
        assertNull(ForkUpdates.buildOf("ss-full"))
    }

    @Test fun offersOnlyHigherBuilds() {
        val newer = ForkUpdates.check(http(body = release("ss-full-7")), installed = 6, url = "u")
        assertTrue(newer is UpdateCheck.Available)
        assertEquals("7", (newer as UpdateCheck.Available).release.version)
        assertEquals("https://x/GBA-Duo-Plus-SS-Full.apk", newer.release.apkUrl)
        assertEquals(UpdateCheck.UpToDate, ForkUpdates.check(http(body = release("ss-full-7")), installed = 7, url = "u"))
        assertEquals(UpdateCheck.UpToDate, ForkUpdates.check(http(body = release("ss-full-3")), installed = 7, url = "u"))
    }

    @Test fun reportsFailures() {
        assertTrue(ForkUpdates.check(http(fail = true), installed = 1, url = "u") is UpdateCheck.Failed)
        assertTrue(ForkUpdates.check(http(code = 403), installed = 1, url = "u") is UpdateCheck.Failed)
    }
}
