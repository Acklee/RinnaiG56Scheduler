package com.rinnai.g56scheduler.rinnai

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RinnaiHttpClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: RinnaiHttpClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = RinnaiHttpClient(baseUrl = server.url("/app/").toString())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun login_sendsExactQueryParamsAndNoAuthHeader() {
        server.enqueue(
            MockResponse().setBody(
                """{"success":true,"code":200,"data":{"id":"u1","token":"tok_abc","nickName":"Tester"}}"""
            )
        )
        val res = client.login("13800138000", "123456")
        assertEquals("tok_abc", res.token)
        assertEquals("E10ADC3949BA59ABBE56E057F20F883E", res.passwordMd5Upper)

        val req = server.takeRequest()
        assertNull(req.getHeader("Authorization"))
        val url = req.requestUrl!!
        assertEquals("/app/V1/login", url.encodedPath)
        assertEquals("13800138000", url.queryParameter("username"))
        assertEquals("E10ADC3949BA59ABBE56E057F20F883E", url.queryParameter("password"))
        assertEquals("0", url.queryParameter("identityLevel"))
        assertEquals(RinnaiHttpClient.ACCESS_KEY, url.queryParameter("accessKey"))
        assertEquals("1", url.queryParameter("appType"))
        assertEquals("3.13.0", url.queryParameter("appVersion"))
    }

    @Test
    fun deviceListAndScheduleEndpoints_sendBasicAuthHeader() {
        server.enqueue(
            MockResponse().setBody(
                """{
                    "success":true,
                    "data":{
                        "list":[
                            {"id":"1","classID":"0F06000C","name":"客厅G56","mac":"AA11BB22CC33","authCode":"9999","online":"1","parameter":{"operationMode":"3","heatingTempSettingNM":"2D","hotWaterTempSetting":"2A"}}
                        ]
                    }
                }""".trimIndent()
            )
        )
        val devices = client.getDeviceList("tok_abc")
        assertEquals(1, devices.size)
        assertTrue(devices.first().isG56Series())
        val req1 = server.takeRequest()
        assertEquals("Basic tok_abc", req1.getHeader("Authorization"))

        server.enqueue(
            MockResponse().setBody(
                """{"success":true,"data":{"byteStr":"01010000FF0000FF0000FF0000FF0000FF"}}"""
            )
        )
        val info = client.getScheduleInfo("tok_abc", "AA11BB22CC33")
        assertEquals("01010000FF0000FF0000FF0000FF0000FF", info?.byteStr)
        val req2 = server.takeRequest()
        assertEquals("/app/V1/device/schedule/getScheduleInfo", req2.requestUrl?.encodedPath)
        assertEquals("G56_HEAT_OVEN", req2.requestUrl?.queryParameter("type"))

        server.enqueue(MockResponse().setBody("""{"success":true}"""))
        client.saveScheduleHour("tok_abc", "AA11BB22CC33", "00010000FF0000FF0000FF0000FF0000FF")
        val req3 = server.takeRequest()
        assertEquals("/app/V1/device/schedule/saveScheduleHour", req3.requestUrl?.encodedPath)
        val body = req3.body.readUtf8()
        assertTrue(body.contains("type=G56_HEAT_OVEN"))
        assertTrue(body.contains("byteStr=00010000FF0000FF0000FF0000FF0000FF"))
    }

    @Test
    fun getProcessParameterMap_fetchesLiveParamsAndFeedsG56LiveStatus() {
        server.enqueue(
            MockResponse().setBody(
                """{
                    "success":true,
                    "code":200,
                    "data":{
                        "operationMode":"B",
                        "faultCode":"0",
                        "heatingBurningControl":"31",
                        "heatingOutWaterTempControl":"31",
                        "heatingTempSettingNM":"2D",
                        "heatingTempSettingHES":"2A",
                        "hotWaterTempSetting":"2C",
                        "heatingOutletWaterTemp":"29",
                        "hotWaterOutletWaterTemp":"2B",
                        "online":1,
                        "unusedNull":null
                    }
                }""".trimIndent()
            )
        )

        val paramMap = client.getProcessParameterMap("tok_abc", "dev_123")
        val req = server.takeRequest()
        assertEquals("Basic tok_abc", req.getHeader("Authorization"))
        assertEquals("/app/V1/device/processParameter", req.requestUrl?.encodedPath)
        assertEquals("dev_123", req.requestUrl?.queryParameter("deviceId"))
        assertEquals("B", paramMap["operationMode"])
        assertEquals("1", paramMap["online"])
        assertNull(paramMap["unusedNull"])

        val rawDevice = DeviceItem(
            id = "dev_123",
            classID = ProductIds.G56,
            name = "RBS-**G56系列",
            mac = "AA11BB22CC33",
            authCode = "1234",
            online = "1",
            parameter = null,
            parameterMap = paramMap
        )
        val status = G56LiveStatus.fromDevice(rawDevice, "00010000FF0000FF0000FF0000FF0000FF")
        assertTrue(status.online)
        assertTrue(status.powerOn)
        assertTrue(status.heatingOn)
        assertTrue(status.ecoOn)
        assertEquals("节能采暖", status.describeOperationMode())
        assertEquals(45, status.heatingTempNm)
        assertEquals(42, status.heatingTempHes)
        assertEquals(44, status.hotWaterTemp)
        assertEquals(41, status.heatingOutletWaterTemp)
        assertEquals(43, status.hotWaterOutletWaterTemp)
    }
}
