package com.nexbox.app.view.list

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostLoadRequestsTest {
    @Test
    fun replacedRequestCannotPublishOrClearTheLatestLoadingState() {
        val requests = HostLoadRequests()
        val old = requests.begin(false)
        val current = requests.begin(false)

        assertFalse(requests.isCurrent(old))
        assertTrue(requests.isCurrent(current))
    }

    @Test
    fun forcedRefreshSurvivesCancellationByANormalResumeRequest() {
        val requests = HostLoadRequests()
        val oldForce = requests.begin(true)
        val resumed = requests.begin(false)
        requests.scanCompleted(oldForce)

        assertTrue(resumed.forceHostRefresh)
        assertTrue(requests.begin(false).forceHostRefresh)
    }

    @Test
    fun onlyCurrentCompletedRefreshConsumesThePendingForce() {
        val requests = HostLoadRequests()
        val current = requests.begin(true)
        requests.scanCompleted(current)

        assertFalse(requests.begin(false).forceHostRefresh)
    }

    @Test
    fun failedRefreshStaysPendingForTheNextRequest() {
        val requests = HostLoadRequests()
        requests.begin(true)
        // A failed or cancelled scan does not call scanCompleted.
        assertTrue(requests.begin(false).forceHostRefresh)
    }
}
