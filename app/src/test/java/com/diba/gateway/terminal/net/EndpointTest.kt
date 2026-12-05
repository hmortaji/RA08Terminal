package com.diba.gateway.terminal.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EndpointTest {
    @Test fun dropsTrailingSlash() = assertEquals("https://diba-dev.azurewebsites.net", Endpoint.normalise("https://diba-dev.azurewebsites.net/"))
    @Test fun trimsSpaces() = assertEquals("https://api.example.com/base", Endpoint.normalise("  https://api.example.com/base/ "))
    @Test fun allowsHttp() = assertEquals("http://10.0.0.5:8080", Endpoint.normalise("http://10.0.0.5:8080"))
    @Test fun rejectsEmptyAndNull() { assertNull(Endpoint.normalise("")); assertNull(Endpoint.normalise("null")); assertNull(Endpoint.normalise(null)) }
    @Test fun rejectsOtherSchemes() { assertNull(Endpoint.normalise("ftp://x.com")); assertNull(Endpoint.normalise("javascript:alert(1)")) }
    @Test fun rejectsNoHost() { assertNull(Endpoint.normalise("https://")); assertNull(Endpoint.normalise("not a url")) }
}
