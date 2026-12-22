package com.rinnai.g56scheduler.rinnai

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.reflect.TypeToken
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

class RinnaiApiException(
    message: String,
    val code: Int? = null,
    val isAuthError: Boolean = false
) : IOException(message)

class RinnaiHttpClient(
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val client: OkHttpClient = defaultOkHttpClient()
) {
    private val gson = Gson()
    private val normalizedBaseUrl = if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/"

    fun login(phone: String, rawPassword: String): LoginResult {
        val passwordMd5 = RinnaiCrypto.md5UpperHex(rawPassword)
        return loginWithMd5(phone, passwordMd5)
    }

    fun loginWithMd5(phone: String, passwordMd5Upper: String): LoginResult {
        val url = (normalizedBaseUrl + "V1/login").toHttpUrl().newBuilder()
            .addQueryParameter("username", phone.trim())
            .addQueryParameter("password", passwordMd5Upper)
            .addQueryParameter("identityLevel", DEFAULT_IDENTITY_LEVEL)
            .addQueryParameter("accessKey", ACCESS_KEY)
            .addQueryParameter("appType", APP_TYPE.toString())
            .addQueryParameter("appVersion", APP_VERSION)
            .build()

        val request = Request.Builder().url(url).get().build()
        val type = object : TypeToken<RinnaiBean<LoginData>>() {}.type
        val bean: RinnaiBean<LoginData> = executeAndParse(request, type)
        val token = bean.data?.token
        if (!bean.success || token.isNullOrBlank()) {
            throw RinnaiApiException(
                bean.message ?: "登录失败 (code=${bean.code})",
                code = bean.code,
                isAuthError = true
            )
        }
        return LoginResult(
            token = token,
            passwordMd5Upper = passwordMd5Upper,
            userId = bean.data.id.orEmpty(),
            nickName = bean.data.nickName.orEmpty()
        )
    }

    fun getDeviceList(token: String): List<DeviceItem> {
        val url = (normalizedBaseUrl + "V1/device/list").toHttpUrl()
        val request = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Basic $token")
            .get()
            .build()
        val type = object : TypeToken<RinnaiBean<DeviceListData>>() {}.type
        val bean: RinnaiBean<DeviceListData> = executeAndParse(request, type)
        if (!bean.success) {
            throw apiError("获取设备列表失败", bean)
        }
        return bean.data?.list.orEmpty()
    }

    fun getProcessParameterMap(token: String, deviceId: String): Map<String, String> {
        val url = (normalizedBaseUrl + "V1/device/processParameter").toHttpUrl().newBuilder()
            .addQueryParameter("deviceId", deviceId)
            .build()
        val request = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Basic $token")
            .get()
            .build()
        val type = object : TypeToken<RinnaiBean<JsonObject>>() {}.type
        val bean: RinnaiBean<JsonObject> = executeAndParse(request, type)
        if (!bean.success) {
            throw apiError("获取设备实时参数失败", bean)
        }
        val dataObj = bean.data ?: return emptyMap()
        val result = linkedMapOf<String, String>()
        for ((key, value) in dataObj.entrySet()) {
            if (value != null && !value.isJsonNull && value.isJsonPrimitive) {
                result[key] = value.asString
            }
        }
        return result
    }

    fun getScheduleInfo(
        token: String,
        mac: String,
        scheduleType: String = ProductIds.SCHEDULE_TYPE_G56
    ): ScheduleInfoData? {
        val url = (normalizedBaseUrl + "V1/device/schedule/getScheduleInfo").toHttpUrl().newBuilder()
            .addQueryParameter("mac", mac)
            .addQueryParameter("type", scheduleType)
            .build()
        val request = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Basic $token")
            .get()
            .build()
        val type = object : TypeToken<RinnaiBean<ScheduleInfoData>>() {}.type
        val bean: RinnaiBean<ScheduleInfoData> = executeAndParse(request, type)
        if (!bean.success) {
            throw apiError("获取采暖预约信息失败", bean)
        }
        return bean.data
    }

    fun saveScheduleHour(
        token: String,
        mac: String,
        byteStr: String,
        scheduleType: String = ProductIds.SCHEDULE_TYPE_G56
    ) {
        val body = FormBody.Builder()
            .add("mac", mac)
            .add("type", scheduleType)
            .add("byteStr", byteStr)
            .build()
        val request = Request.Builder()
            .url(normalizedBaseUrl + "V1/device/schedule/saveScheduleHour")
            .addHeader("Authorization", "Basic $token")
            .post(body)
            .build()
        val type = object : TypeToken<RinnaiBean<Any>>() {}.type
        val bean: RinnaiBean<Any> = executeAndParse(request, type)
        if (!bean.success) {
            throw apiError("保存采暖预约开关失败", bean)
        }
    }

    private fun <T> executeAndParse(request: Request, type: java.lang.reflect.Type): RinnaiBean<T> {
        client.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (response.code == 401 || response.code == 403) {
                throw RinnaiApiException("登录已过期 (${response.code})", response.code, isAuthError = true)
            }
            if (!response.isSuccessful) {
                throw RinnaiApiException("网络请求失败 HTTP ${response.code}: $raw", response.code)
            }
            return try {
                gson.fromJson(raw, type)
            } catch (e: Exception) {
                throw RinnaiApiException("响应解析失败: ${e.message}")
            }
        }
    }

    private fun <T> apiError(prefix: String, bean: RinnaiBean<T>): RinnaiApiException {
        val msg = bean.message ?: "code=${bean.code}"
        val authErr = bean.code == 401 || bean.code == 403 ||
            msg.contains("token", ignoreCase = true) ||
            msg.contains("登录") ||
            msg.contains("失效")
        return RinnaiApiException("$prefix: $msg", bean.code, isAuthError = authErr)
    }

    data class LoginResult(
        val token: String,
        val passwordMd5Upper: String,
        val userId: String,
        val nickName: String
    )

    companion object {
        const val DEFAULT_BASE_URL = "https://iot.rinnai.com.cn/app/"
        const val ACCESS_KEY = "A39C66706B83CCF0C0EE3CB23A39454D"
        const val DEFAULT_IDENTITY_LEVEL = "0"
        const val APP_TYPE = 1
        const val APP_VERSION = "3.13.0"

        fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }
}
