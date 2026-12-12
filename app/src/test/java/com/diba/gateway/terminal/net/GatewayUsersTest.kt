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

    // shape returned by diba-dev /api/gateway/edge/users (values made up)
    @Test fun dibaUserPhotos() {
        val u = GatewayUsers.parse("""{"gatewayId":100010,"totalCount":3,"users":[
            {"id":"u1","userId":"u1","firstName":"Jane","lastName":"Doe","isActive":true,"deleted":false,"encodingBlobUrl":null,
             "userPhotos":[{"blobId":"b1","blobUri":"https://acct.blob.core.windows.net/user-photos/b1.jpg?sv=1&sig=x","isDeleted":false},
                           {"blobId":"b0","blobUri":"https://acct.blob.core.windows.net/user-photos/b0.jpg?sig=y","isDeleted":true}]},
            {"id":"u2","userId":"u2","firstName":"Old","lastName":"User","isActive":true,"deleted":true,"userPhotos":[]},
            {"id":"u3","userId":"u3","firstName":"Sam","lastName":"Lee","isActive":false,"deleted":false,"userPhotos":[]}]}""")
        assertEquals(listOf("u1", "u3"), u.map { it.personId })
        assertEquals("Jane Doe", u[0].name)
        assertEquals(listOf(GatewayUsers.Photo("b1", "https://acct.blob.core.windows.net/user-photos/b1.jpg?sv=1&sig=x",
            "https://acct.blob.core.windows.net/user-photos/b1.jpg")), u[0].photos)
        assertEquals("suspended", u[1].status)
    }

    @Test(expected = IllegalStateException::class) fun unknownShapeFails() { GatewayUsers.parse("""{"message":"ok"}""") }

    @Test fun ruleIdAndPaging() {
        val p = GatewayUsers.parsePage("""{"totalCount":3,"page":1,"pageSize":2,"users":[{"userId":"a","effectiveAccessRuleId":"r1"},{"userId":"b","effectiveAccessRuleId":null}]}""")
        assertEquals(3, p.totalCount)
        assertEquals("r1", p.users[0].accessRuleId)
        assertEquals(null, p.users[1].accessRuleId)
        assertEquals(null, GatewayUsers.parsePage("""[{"id":"a"}]""").totalCount)
    }
}
