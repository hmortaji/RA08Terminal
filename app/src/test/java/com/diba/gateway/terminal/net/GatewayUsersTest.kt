package com.diba.gateway.terminal.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GatewayUsersTest {
    @Test fun bareArray() {
        val u = GatewayUsers.parse("""[{"id":7,"firstName":"Jane","lastName":"Doe","photoUrl":"https://b/f/7.jpg?sig=a"}]""")
        assertEquals(1, u.size)
        assertEquals("7", u[0].personId); assertEquals("Jane Doe", u[0].name); assertEquals("active", u[0].status)
        assertEquals("7-0", u[0].photos[0].photoId); assertEquals("https://b/f/7.jpg", u[0].photos[0].version)
    }

    @Test fun wrappedWithPhotoList() {
        val u = GatewayUsers.parse("""{"data":[{"userId":"u1","name":"Ali","isActive":false,"photos":[{"photoId":"ph1","uri":"https://x/1.jpg","version":"v2"}]}]}""")
        assertEquals("u1", u[0].personId); assertEquals("suspended", u[0].status)
        assertEquals(GatewayUsers.Photo("ph1", "https://x/1.jpg", "v2"), u[0].photos[0])
    }

    @Test fun nestedData() = assertEquals(2, GatewayUsers.parse("""{"data":{"users":[{"id":"a"},{"id":"b"}]}}""").size)

    @Test fun emptyListIsNoUsers() = assertTrue(GatewayUsers.parse("""{"users":[]}""").isEmpty())

    @Test fun skipsEntriesWithoutId() = assertEquals(1, GatewayUsers.parse("""[{"name":"x"},{"id":"y"}]""").size)

    @Test(expected = IllegalStateException::class) fun unknownShapeFails() { GatewayUsers.parse("""{"message":"ok"}""") }
}
