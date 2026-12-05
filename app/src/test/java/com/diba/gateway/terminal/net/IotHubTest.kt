package com.diba.gateway.terminal.net

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IotHubTest {
    private val host = "diba-hub.azure-devices.net"

    // reference value computed separately with Python's hmac and urllib
    @Test fun signsDeviceToken() = assertEquals(
        "SharedAccessSignature sr=diba-hub.azure-devices.net%2Fdevices%2F100010&sig=ITZ%2Bpv%2FtOMLhAb7dsGYCy8IAHD%2BVvMv9JxbdBfKQKZk%3D&se=1767225600",
        IotHub.sasToken(host, "100010", "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=", 1767225600))

    @Test fun usernameAndTopic() {
        assertEquals("$host/100010/?api-version=2021-04-12", IotHub.username(host, "100010"))
        assertEquals("devices/100010/messages/devicebound/#", IotHub.c2dTopic("100010"))
    }

    @Test fun keyMustBeBase64() {
        assertTrue(IotHub.isUsableKey("AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="))
        assertFalse(IotHub.isUsableKey("")); assertFalse(IotHub.isUsableKey("not base64!"))
    }

    @Test fun readsTopicProperties() {
        val p = IotHub.topicProperties("devices/100010/messages/devicebound/%24.mid=abc&%24.to=%2Fdevices%2F100010%2Fmessages%2Fdevicebound&%24.exp=2026-12-05T10%3A00%3A00.0000000Z&iothub-ack=negative")
        assertEquals("abc", p["\$.mid"]); assertEquals("/devices/100010/messages/devicebound", p["\$.to"])
        assertEquals("2026-12-05T10:00:00.0000000Z", p["\$.exp"]); assertEquals("negative", p["iothub-ack"])
        assertTrue(IotHub.topicProperties("devices/100010/messages/devicebound/").isEmpty())
    }

    @Test fun parsesCommands() {
        val c = IotHub.parseCommand("""{"command":"open_door","data":{}}""".toByteArray())!!
        assertEquals("open_door", c.name); assertEquals(0, c.data.length())
        val d = IotHub.parseCommand("""{"command":"delete_person","data":{"sn":["7i100010i0f8fad5bd9cb469fa16570867728950e"]}}""".toByteArray())!!
        assertEquals(listOf("7i100010i0f8fad5bd9cb469fa16570867728950e"), IotHub.sns(d.data))
        assertEquals("restart", IotHub.parseCommand("﻿{\"Command\":\"RESTART\"}".toByteArray())!!.name)
        assertNull(IotHub.parseCommand("hello".toByteArray())); assertNull(IotHub.parseCommand("{}".toByteArray()))
    }

    @Test fun matchesPersonSerialToUserId() {
        val id = IotHub.userIdFromSn("7i100010i0f8fad5bd9cb469fa16570867728950e")
        assertEquals("0f8fad5bd9cb469fa16570867728950e", id)
        assertEquals(id, IotHub.normaliseId("0F8FAD5B-D9CB-469F-A165-70867728950E"))
        assertNull(IotHub.userIdFromSn("7i100010i42")); assertNull(IotHub.userIdFromSn(""))
    }

    @Test fun emptyDataWhenMissing() = assertEquals(0, IotHub.sns(JSONObject()).size)
}
