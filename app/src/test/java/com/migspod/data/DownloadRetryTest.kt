package com.migspod.data

import com.migspod.R
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketException

class DownloadRetryTest {

    private val connectionLost = SocketException("Software caused connection abort")

    @Test
    fun aLostConnectionIsRetried() {
        assertTrue(shouldRetryDownload(connectionLost, attemptsSoFar = 0, progressed = false))
    }

    @Test
    fun aFailureWithAMessageOfTheAppsOwnIsFinal() {
        val notFound = UserFacingException(R.string.error_http, 404)
        assertFalse(shouldRetryDownload(notFound, attemptsSoFar = 0, progressed = true))
    }

    @Test
    fun repeatedFailuresWithoutNewBytesEndTheDownload() {
        assertTrue(shouldRetryDownload(connectionLost, attemptsSoFar = 4, progressed = false))
        assertFalse(shouldRetryDownload(connectionLost, attemptsSoFar = 5, progressed = false))
    }

    @Test
    fun aRunThatAddedBytesIsRetriedHoweverManyRunsCameBefore() {
        assertTrue(shouldRetryDownload(connectionLost, attemptsSoFar = 40, progressed = true))
    }
}
