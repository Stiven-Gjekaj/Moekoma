package io.github.stivengjekaj.moekoma

import io.github.stivengjekaj.moekoma.update.UpdateChecker
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test

/** The question about the newest version, with answers that the test gives. */
class UpdateCheckerTest {
    private var asked = 0
    private var status = 200
    private val checker = UpdateChecker(
        OkHttpClient.Builder().addInterceptor { chain ->
            asked++
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(status).message("")
                .body("""{"tag_name":"v9.0.0"}""".toResponseBody()).build()
        }.build(),
    )

    @Test fun asksOneTimeForTheScreensThatOpenOneAfterTheOther() = runBlocking {
        repeat(3) { assertEquals("9.0.0", checker.newerVersion("1.0.0")) }
        assertEquals(1, asked)
        assertEquals(null, checker.newerVersion("9.0.0"))
        assertEquals(1, asked)
    }

    @Test fun asksAgainAfterAFault() = runBlocking {
        status = 500
        assertEquals(null, checker.newerVersion("1.0.0"))
        status = 200
        assertEquals("9.0.0", checker.newerVersion("1.0.0"))
        assertEquals(2, asked)
    }
}
