package com.band10tema.hub.cloud

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale

sealed class CloudLoginResult {
    data class Success(val devices: List<CloudWearableDevice>) : CloudLoginResult()
    data class Needs2Fa(
        val context: String,
        val message: String,
        val availableFlags: List<Int> = listOf(4, 8),
        val preferredFlag: Int = 4,
    ) : CloudLoginResult()
    data class NeedsCaptcha(
        val captchaImageBytes: ByteArray,
        val message: String,
        val isFor2FaSend: Boolean = false,
    ) : CloudLoginResult()
    data class Error(val message: String) : CloudLoginResult()
}

sealed class Send2FaResult {
    data class Success(val message: String) : Send2FaResult()
    data class NeedsCaptcha(val captchaImageBytes: ByteArray, val message: String) : Send2FaResult()
    data class Error(val message: String) : Send2FaResult()
}

/**
 * In-app Xiaomi Mi Fitness Cloud client (`sid=miothealth`) aligned with
 * the verified `hass-xiaomi-miot` 2FA flow:
 * - Preserves the full raw query string of `notificationUrl` when querying `/identity/list`
 * - Runs the mandatory channel probe `GET /identity/auth/verify{Phone|Email}?_flag=...&_json=true`
 *   inside the same `identity_session` before `POST /identity/auth/send{Phone|Email}Ticket?_dc=...`
 * - Verifies tickets via `POST /identity/auth/verify{Phone|Email}?_dc=...`
 * - Handles `code == 87001` captcha during login AND during 2FA code sending
 * - Completes post-2FA via `extension-pragma` OR official `/pass/serviceLogin` re-check with `passToken`
 *   (including `/fe/...?skipUrl=...` handling)
 * - Manual redirect following so every intermediate 302 `Set-Cookie` and header is preserved
 *
 * Never logs or persists passwords, phone numbers, or tokens.
 */
class XiaomiCloudAuthClient(
    private val onLog: ((String) -> Unit)? = null,
) {
    private val cookies = linkedMapOf<String, String>()
    private var deviceId = ""
    private var username = ""
    private var ssecurity = ""
    private var serviceToken = ""
    private var cUserId = ""
    private var userId = ""
    private var twoFaContext = ""
    private var notificationUrl = ""
    private var identitySession = ""
    private var available2FaFlags: List<Int> = emptyList()
    private var preferred2FaFlag = 0
    private var active2FaFlag = 0
    private var pending2FaSms = true
    private var captchaIck = ""

    private data class HttpResp(
        val code: Int,
        val bytes: ByteArray,
        val headers: Map<String, List<String>>,
    ) {
        val text: String get() = String(bytes, Charsets.UTF_8)
        fun header(name: String): String? =
            headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()
    }

    private data class FollowResult(
        val resp: HttpResp,
        val finalUrl: String,
        val capturedExtensionPragma: String,
    )

    fun getCookiesSnapshot(): Map<String, String> = LinkedHashMap(cookies)

    fun getNotificationUrl(): String = notificationUrl

    private fun storeCookies(headers: Map<String, List<String>>) {
        val setCookies = headers.entries
            .filter { it.key.equals("Set-Cookie", ignoreCase = true) }
            .flatMap { it.value }
        applySetCookies(cookies, setCookies)
    }

    private fun encodeForm(params: Map<String, String>): String {
        return params.entries.joinToString("&") {
            "${URLEncoder.encode(it.key, "UTF-8")}=${URLEncoder.encode(it.value, "UTF-8")}"
        }
    }

    private fun request(
        method: String,
        urlStr: String,
        formParams: Map<String, String>? = null,
        extraHeaders: Map<String, String> = emptyMap(),
        extraCookies: Map<String, String> = emptyMap(),
    ): HttpResp {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            instanceFollowRedirects = false // ALWAYS manual so intermediate 302 Set-Cookie/headers are never lost
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("User-Agent", UA_LOGIN)
            val ckMap = linkedMapOf<String, String>()
            ckMap.putAll(cookies)
            ckMap.putAll(extraCookies)
            if (ckMap.isNotEmpty()) {
                setRequestProperty("Cookie", ckMap.entries.joinToString("; ") { "${it.key}=${it.value}" })
            }
            for ((k, v) in extraHeaders) setRequestProperty(k, v)
        }
        if (method.equals("POST", ignoreCase = true) && formParams != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            conn.outputStream.use { it.write(encodeForm(formParams).toByteArray(Charsets.UTF_8)) }
        }
        val code = conn.responseCode
        val hdrs = conn.headerFields.filterKeys { it != null }
        storeCookies(hdrs)
        val ins = if (code in 200..399) conn.inputStream else conn.errorStream
        val bos = ByteArrayOutputStream()
        ins?.use { it.copyTo(bos) }
        conn.disconnect()
        return HttpResp(code, bos.toByteArray(), hdrs)
    }

    private fun getFollowManual(
        startUrl: String,
        maxHops: Int = 10,
        extraHeaders: Map<String, String> = emptyMap(),
        extraCookies: Map<String, String> = emptyMap(),
    ): FollowResult {
        var cur = startUrl
        var last = HttpResp(0, ByteArray(0), emptyMap())
        var capturedEp = ""
        repeat(maxHops) {
            last = request("GET", cur, extraHeaders = extraHeaders, extraCookies = extraCookies)
            val ep = last.header("extension-pragma").orEmpty()
            if (ep.isNotBlank()) capturedEp = ep
            val loc = last.header("Location")
            if (last.code in 300..399 && !loc.isNullOrBlank()) {
                cur = if (loc.startsWith("http")) loc else URI(cur).resolve(loc).toString()
            } else {
                return FollowResult(last, cur, capturedEp)
            }
        }
        return FollowResult(last, cur, capturedEp)
    }

    private fun logSafe(msg: String) {
        onLog?.invoke(msg)
    }

    private fun cookieKeysSummary(): String {
        val interesting = listOf("identity_session", "ick", "passToken", "serviceToken", "userId", "cUserId")
        val present = interesting.filter { cookies.containsKey(it) }
        return if (present.isEmpty()) "yok" else present.joinToString(",")
    }

    private fun resetChallengeState() {
        notificationUrl = ""
        twoFaContext = ""
        identitySession = ""
        available2FaFlags = emptyList()
        preferred2FaFlag = 0
        active2FaFlag = 0
        pending2FaSms = true
        captchaIck = ""
    }

    @Suppress("UNCHECKED_CAST")
    private fun refreshIdentityList(fullNotif: String): Pair<List<Int>, Int> {
        val listUrl = buildIdentityListUrl(fullNotif)
        val listResp = request("GET", listUrl)
        val idSess = cookies["identity_session"].orEmpty()
        if (idSess.isNotBlank()) identitySession = idSess

        val listJsonStr = XiaomiCloudCrypto.parseXiaomiJson(listResp.text)
        val parsed = if (listJsonStr.startsWith("{")) MiniJson.parse(listJsonStr) as? Map<String, Any?> else null
        val pref = (parsed?.get("flag") as? Number)?.toInt() ?: 0
        val rawOptions = parsed?.get("options") as? List<*>
        val opts = rawOptions
            ?.mapNotNull { (it as? Number)?.toInt() }
            ?.filter { it == 4 || it == 8 }
            ?.distinct()
            .orEmpty()

        val resolvedOptions = when {
            opts.isNotEmpty() -> opts
            pref == 4 || pref == 8 -> listOf(pref)
            else -> listOf(4, 8)
        }
        val resolvedPreferred = if (pref in resolvedOptions) pref else resolvedOptions.first()
        available2FaFlags = resolvedOptions
        preferred2FaFlag = resolvedPreferred
        logSafe("☁️ 2FA hazır (flag=$pref, options=$resolvedOptions, idSess=${identitySession.isNotBlank()}, çerezler=${cookieKeysSummary()})")
        return resolvedOptions to resolvedPreferred
    }

    @Suppress("UNCHECKED_CAST")
    fun startLogin(user: String, password: String, captchaCode: String? = null): CloudLoginResult {
        return try {
            username = normalizeUsername(user)
            if (username.isBlank() || password.isBlank()) {
                return CloudLoginResult.Error("Xiaomi ID/E-posta ve şifre boş olamaz.")
            }
            if (captchaCode.isNullOrBlank()) {
                cookies.clear()
                ssecurity = ""
                serviceToken = ""
                cUserId = ""
                userId = ""
                resetChallengeState()
                deviceId = XiaomiCloudCrypto.generateDeviceId(username)
                cookies["deviceId"] = deviceId
                cookies["sdkVersion"] = "accountsdk-18.8.15"
            }

            // Step 1: GET serviceLogin params
            val s1 = request(
                "GET",
                "https://account.xiaomi.com/pass/serviceLogin?_json=true&sid=$SID&_locale=en_US",
                extraCookies = mapOf("userId" to username, "deviceId" to deviceId),
            )
            if (s1.code != 200) {
                return CloudLoginResult.Error("Xiaomi sunucusu yanıt vermedi (HTTP ${s1.code}).")
            }
            val d1 = MiniJson.parse(XiaomiCloudCrypto.parseXiaomiJson(s1.text)) as? Map<String, Any?> ?: emptyMap()
            val sign = d1["_sign"]?.toString().orEmpty()
            val qs = d1["qs"]?.toString().orEmpty()
            val callback = d1["callback"]?.toString().orEmpty()
            if (sign.isBlank() || qs.isBlank() || callback.isBlank()) {
                return CloudLoginResult.Error("Xiaomi giriş parametreleri alınamadı.")
            }

            // Step 2: POST serviceLoginAuth2
            val payload = linkedMapOf(
                "qs" to qs,
                "callback" to callback,
                "_json" to "true",
                "_sign" to sign,
                "user" to username,
                "hash" to XiaomiCloudCrypto.md5UpperHex(password),
                "sid" to SID,
                "_locale" to "en_US",
            )
            val s2Url = if (!captchaCode.isNullOrBlank()) {
                payload["captCode"] = captchaCode.trim()
                "https://account.xiaomi.com/pass/serviceLoginAuth2?_json=true&_dc=${System.currentTimeMillis()}"
            } else {
                "https://account.xiaomi.com/pass/serviceLoginAuth2?_json=true"
            }
            val s2Cookies = if (!captchaCode.isNullOrBlank() && captchaIck.isNotBlank()) {
                mapOf("ick" to captchaIck)
            } else {
                emptyMap()
            }
            val s2 = request("POST", s2Url, formParams = payload, extraCookies = s2Cookies)
            val d2 = MiniJson.parse(XiaomiCloudCrypto.parseXiaomiJson(s2.text)) as? Map<String, Any?> ?: emptyMap()

            val sec = d2["ssecurity"]?.toString().orEmpty()
            val loc = d2["location"]?.toString().orEmpty()
            if (sec.isNotBlank() && loc.isNotBlank()) {
                captchaIck = ""
                ssecurity = sec
                val nonce = d2["nonce"]?.toString().orEmpty()
                userId = d2["userId"]?.toString() ?: username
                cUserId = d2["cUserId"]?.toString().orEmpty()
                val tokUrl = appendClientSignIfNeeded(loc, nonce, ssecurity)
                getFollowManual(tokUrl)
                serviceToken = cookies["serviceToken"].orEmpty()
                if (serviceToken.isBlank()) {
                    return CloudLoginResult.Error("serviceToken alınamadı. Tekrar deneyin.")
                }
                return probeAllRegions()
            }

            val capUrl = d2["captchaUrl"]?.toString().orEmpty()
            if (capUrl.isNotBlank()) {
                val fullCapUrl = absolutizeAccountUrl(capUrl)
                val imgRes = getFollowManual(fullCapUrl)
                captchaIck = cookies["ick"].orEmpty()
                if (imgRes.resp.bytes.isNotEmpty()) {
                    return CloudLoginResult.NeedsCaptcha(
                        captchaImageBytes = imgRes.resp.bytes,
                        message = "Xiaomi güvenlik doğrulaması (görsel kod) istedi. Görseldeki kodu yazın.",
                        isFor2FaSend = false,
                    )
                }
                return CloudLoginResult.Error("Xiaomi görsel doğrulama istedi ancak görsel indirilemedi.")
            }

            val notifUrl = d2["notificationUrl"]?.toString().orEmpty()
            if (notifUrl.isNotBlank()) {
                captchaIck = ""
                val fullNotif = absolutizeAccountUrl(notifUrl)
                notificationUrl = fullNotif
                twoFaContext = extractQueryParam(fullNotif, "context")
                val (opts, pref) = refreshIdentityList(fullNotif)
                return CloudLoginResult.Needs2Fa(
                    context = twoFaContext,
                    message = "Xiaomi 2 adımlı doğrulama istiyor. SMS veya E-posta kodu gönderip girin.",
                    availableFlags = opts,
                    preferredFlag = pref,
                )
            }

            val desc = d2["description"]?.toString() ?: d2["desc"]?.toString() ?: "E-posta/telefon veya şifre hatalı."
            CloudLoginResult.Error("Giriş başarısız: $desc")
        } catch (e: Exception) {
            CloudLoginResult.Error("Bağlantı hatası: ${e.message ?: "bilinmiyor"}")
        }
    }

    private fun twoFaHeaders(): Map<String, String> = linkedMapOf(
        "Origin" to "https://account.xiaomi.com",
        "X-Requested-With" to "XMLHttpRequest",
    ).apply {
        if (notificationUrl.isNotBlank()) put("Referer", notificationUrl)
    }

    @Suppress("UNCHECKED_CAST")
    fun send2FaTicket(useSms: Boolean, captchaCode: String? = null): Send2FaResult {
        return try {
            pending2FaSms = useSms
            if (identitySession.isBlank() && notificationUrl.isNotBlank()) {
                refreshIdentityList(notificationUrl)
            }
            if (identitySession.isBlank()) {
                return Send2FaResult.Error(
                    "Xiaomi 2FA oturumu (identity_session) alınamadı. Resmi Xiaomi Sayfasında Doğrula'yı kullanın."
                )
            }

            val flag = if (useSms) 4 else 8
            val channel = if (useSms) "Phone" else "Email"
            active2FaFlag = flag

            // Step A: Mandatory channel-selection probe inside the same identity_session
            val probe = request(
                "GET",
                "https://account.xiaomi.com/identity/auth/verify$channel?_flag=$flag&_json=true",
                extraCookies = mapOf("identity_session" to identitySession),
                extraHeaders = twoFaHeaders(),
            )
            val probeCleaned = XiaomiCloudCrypto.parseXiaomiJson(probe.text)
            val probeJson = if (probeCleaned.startsWith("{")) MiniJson.parse(probeCleaned) as? Map<String, Any?> else null
            val probeCode = (probeJson?.get("code") as? Number)?.toInt() ?: -1
            logSafe("☁️ probe verify$channel HTTP ${probe.code}, code=$probeCode")
            if (probeCode != 0) {
                return Send2FaResult.Error(
                    "Doğrulama kanalı (${if (useSms) "SMS" else "E-posta"}) kullanılamıyor (kod=$probeCode). " +
                        "Diğer kanalı veya Resmi Sayfayı deneyin."
                )
            }

            // Step B: Request the verification ticket
            val sendUrl = "https://account.xiaomi.com/identity/auth/send${channel}Ticket?_dc=${System.currentTimeMillis()}"
            val sendCookies = linkedMapOf("identity_session" to identitySession).apply {
                if (captchaIck.isNotBlank()) put("ick", captchaIck)
            }
            val resp = request(
                "POST",
                sendUrl,
                formParams = mapOf(
                    "_flag" to flag.toString(),
                    "retry" to "0",
                    "_json" to "true",
                    "icode" to captchaCode?.trim().orEmpty(),
                ),
                extraCookies = sendCookies,
                extraHeaders = twoFaHeaders(),
            )
            val cleaned = XiaomiCloudCrypto.parseXiaomiJson(resp.text)
            val parsed = if (cleaned.startsWith("{")) MiniJson.parse(cleaned) as? Map<String, Any?> else null
            val code = (parsed?.get("code") as? Number)?.toInt() ?: -1
            logSafe("☁️ send${channel}Ticket HTTP ${resp.code}, code=$code, çerezler=${cookieKeysSummary()}")
            if (code == 0) {
                captchaIck = ""
                return Send2FaResult.Success(
                    if (useSms) "SMS doğrulama kodu gönderildi." else "E-posta doğrulama kodu gönderildi."
                )
            }
            val capUrl = parsed?.get("captchaUrl")?.toString().orEmpty()
            if (code == 87001 && capUrl.isNotBlank()) {
                val absCap = absolutizeAccountUrl(capUrl)
                val imgRes = getFollowManual(absCap)
                captchaIck = cookies["ick"].orEmpty()
                if (imgRes.resp.bytes.isNotEmpty()) {
                    return Send2FaResult.NeedsCaptcha(
                        captchaImageBytes = imgRes.resp.bytes,
                        message = "Xiaomi ${if (useSms) "SMS" else "E-posta"} göndermeden önce görsel doğrulama istedi.",
                    )
                }
            }
            captchaIck = ""
            val tips = parsed?.get("tips")?.toString()
                ?: parsed?.get("description")?.toString()
                ?: parsed?.get("desc")?.toString()
                ?: "kod=$code"
            Send2FaResult.Error("Kod gönderilemedi (kod=$code): $tips")
        } catch (e: Exception) {
            Send2FaResult.Error("Kod gönderme hatası: ${e.message ?: "bilinmiyor"}")
        }
    }

    @Suppress("UNCHECKED_CAST")
    fun verify2FaCode(useSms: Boolean, ticketCode: String): CloudLoginResult {
        return try {
            val code = ticketCode.trim()
            if (code.isBlank()) return CloudLoginResult.Error("Doğrulama kodunu girin.")
            if (identitySession.isBlank()) {
                return CloudLoginResult.Error(
                    "2FA oturumu süresi doldu. Yeniden SMS/E-posta gönderin veya Resmi Sayfayı kullanın."
                )
            }
            val flag = if (active2FaFlag == 4 || active2FaFlag == 8) active2FaFlag else if (useSms) 4 else 8
            val channel = if (flag == 4) "Phone" else "Email"
            val verifyUrl = "https://account.xiaomi.com/identity/auth/verify$channel?_dc=${System.currentTimeMillis()}"
            val resp = request(
                "POST",
                verifyUrl,
                formParams = mapOf(
                    "_flag" to flag.toString(),
                    "ticket" to code,
                    "trust" to "false",
                    "_json" to "true",
                ),
                extraCookies = mapOf("identity_session" to identitySession),
                extraHeaders = twoFaHeaders(),
            )

            var finishUrl = ""
            val cleaned = XiaomiCloudCrypto.parseXiaomiJson(resp.text)
            val jr = if (cleaned.startsWith("{")) MiniJson.parse(cleaned) as? Map<String, Any?> else null
            if (jr != null) {
                val c = (jr["code"] as? Number)?.toInt() ?: -1
                logSafe("☁️ verify$channel HTTP ${resp.code}, code=$c, çerezler=${cookieKeysSummary()}")
                if (c != 0) {
                    val tip = jr["tips"]?.toString()?.takeIf { it.isNotBlank() }
                        ?: jr["description"]?.toString()?.takeIf { it.isNotBlank() }
                        ?: jr["desc"]?.toString()?.takeIf { it.isNotBlank() }
                        ?: "kod hatalı"
                    return CloudLoginResult.Error(
                        "Kod reddedildi (kod=$c): $tip. İsterseniz 'Resmi Xiaomi Sayfasında Doğrula' düğmesini kullanın."
                    )
                }
                finishUrl = jr["location"]?.toString().orEmpty()
            } else {
                logSafe("☁️ verify$channel HTTP ${resp.code} (non-JSON), çerezler=${cookieKeysSummary()}")
            }
            if (finishUrl.isBlank()) {
                finishUrl = resp.header("Location").orEmpty()
            }
            if (finishUrl.isBlank()) {
                finishUrl = Regex("""https://account\.xiaomi\.com/identity/result/check\?[^"']+""")
                    .find(resp.text)?.value.orEmpty()
            }
            completeFinishChain(finishUrl.ifBlank { null })
        } catch (e: Exception) {
            CloudLoginResult.Error("2FA doğrulama hatası: ${e.message ?: "bilinmiyor"}")
        }
    }

    /**
     * Completes login after the user verifies inside Xiaomi's official WebView page.
     * Supports nullable `finishOrCheckUrl` so the user's "Tamamla" button or `passToken`
     * auto-detection can finish directly via `/pass/serviceLogin`.
     */
    fun completeFromWebView(finishOrCheckUrl: String?, webViewCookieHeader: String?): CloudLoginResult {
        return try {
            if (!webViewCookieHeader.isNullOrBlank()) {
                for (pair in webViewCookieHeader.split(';')) {
                    val eq = pair.indexOf('=')
                    if (eq > 0) {
                        val k = pair.substring(0, eq).trim()
                        val v = pair.substring(eq + 1).trim()
                        if (k.isNotEmpty() && v.isNotEmpty() &&
                            !v.equals("EXPIRED", ignoreCase = true) &&
                            !v.equals("deleted", ignoreCase = true)
                        ) {
                            cookies[k] = v
                        }
                    }
                }
            }
            logSafe("☁️ WebView 2FA tamamlandı, oturum alınıyor (çerezler=${cookieKeysSummary()})")
            completeFinishChain(finishOrCheckUrl)
        } catch (e: Exception) {
            CloudLoginResult.Error("WebView doğrulama tamamlanamadı: ${e.message ?: "bilinmiyor"}")
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun extractSsecurityFromExtensionPragma(epRaw: String): String {
        if (!epRaw.startsWith("{")) return ""
        val epMap = MiniJson.parse(epRaw) as? Map<String, Any?> ?: return ""
        return epMap["ssecurity"]?.toString().orEmpty()
    }

    private fun appendClientSignIfNeeded(loc: String, nonce: String, sec: String): String {
        if (nonce.isBlank() || sec.isBlank() || loc.contains("clientSign=")) return loc
        val cSign = XiaomiCloudCrypto.clientSign(nonce, sec)
        val sep = if (loc.contains('?')) '&' else '?'
        return "$loc${sep}clientSign=${URLEncoder.encode(cSign, "UTF-8")}"
    }

    @Suppress("UNCHECKED_CAST")
    private fun completeFinishChain(finishUrl: String?): CloudLoginResult {
        if (!finishUrl.isNullOrBlank()) {
            var follow = getFollowManual(finishUrl)
            if (follow.capturedExtensionPragma.isNotBlank()) {
                val sec = extractSsecurityFromExtensionPragma(follow.capturedExtensionPragma)
                if (sec.isNotBlank()) ssecurity = sec
            }
            val skipUrl = extractConfirmPhoneSkipUrl(follow.finalUrl)
            if (skipUrl != null) {
                logSafe("☁️ /fe/ skipUrl takip ediliyor")
                follow = getFollowManual(skipUrl)
                if (ssecurity.isBlank() && follow.capturedExtensionPragma.isNotBlank()) {
                    val sec = extractSsecurityFromExtensionPragma(follow.capturedExtensionPragma)
                    if (sec.isNotBlank()) ssecurity = sec
                }
            }
            if (ssecurity.isBlank() && cookies["serviceToken"].isNullOrBlank() &&
                follow.resp.code == 200 && follow.resp.text.contains("Tips")
            ) {
                follow = getFollowManual(follow.finalUrl)
                if (follow.capturedExtensionPragma.isNotBlank()) {
                    val sec = extractSsecurityFromExtensionPragma(follow.capturedExtensionPragma)
                    if (sec.isNotBlank()) ssecurity = sec
                }
            }
            if (ssecurity.isBlank()) {
                val stsUrl = Regex("""https://sts[^"']+""").find(follow.resp.text)?.value.orEmpty()
                if (stsUrl.isNotBlank() && cookies["serviceToken"].isNullOrBlank()) {
                    getFollowManual(stsUrl)
                }
            }
        }

        serviceToken = cookies["serviceToken"].orEmpty()

        // Official hass-xiaomi-miot Step 1 re-check: fetch ssecurity (and optional STS location) using passToken
        if (ssecurity.isBlank() || serviceToken.isBlank()) {
            val recheck = request(
                "GET",
                "https://account.xiaomi.com/pass/serviceLogin?_json=true&sid=$SID&_locale=en_US",
            )
            val recheckStr = XiaomiCloudCrypto.parseXiaomiJson(recheck.text)
            val auth = if (recheckStr.startsWith("{")) MiniJson.parse(recheckStr) as? Map<String, Any?> else null
            val rCode = (auth?.get("code") as? Number)?.toInt() ?: -1
            logSafe("☁️ serviceLogin re-check HTTP ${recheck.code}, code=$rCode, çerezler=${cookieKeysSummary()}")
            if (auth != null) {
                val sec = auth["ssecurity"]?.toString().orEmpty()
                if (sec.isNotBlank()) ssecurity = sec
                val uid = auth["userId"]?.toString().orEmpty()
                if (uid.isNotBlank()) userId = uid
                val cuid = auth["cUserId"]?.toString().orEmpty()
                if (cuid.isNotBlank()) cUserId = cuid
                val loc = auth["location"]?.toString().orEmpty()
                if (loc.isNotBlank()) {
                    val nonce = auth["nonce"]?.toString().orEmpty()
                    val targetLoc = appendClientSignIfNeeded(loc, nonce, ssecurity)
                    getFollowManual(targetLoc)
                }
            }
        }

        serviceToken = cookies["serviceToken"].orEmpty()
        userId = cookies["userId"] ?: userId.ifBlank { username }
        cUserId = cookies["cUserId"] ?: cUserId
        logSafe("☁️ 2FA sonrası oturum: ssec=${ssecurity.isNotBlank()}, svcTok=${serviceToken.isNotBlank()}, cUid=${cUserId.isNotBlank()}")

        if (ssecurity.isBlank() || serviceToken.isBlank()) {
            return CloudLoginResult.Error(
                "2FA sonrası oturum anahtarları alınamadı (ssec=${ssecurity.isNotBlank()}, tok=${serviceToken.isNotBlank()}). " +
                    "Lütfen 'Resmi Xiaomi Sayfasında Doğrula' ile tekrar deneyin."
            )
        }
        return probeAllRegions()
    }

    private fun probeAllRegions(): CloudLoginResult {
        val found = mutableListOf<CloudWearableDevice>()
        val seen = mutableSetOf<String>()
        val regions = listOf("de", "ru", "sg", "us", "i2", "cn")
        val signingPath = "/app/v1/source/get_source_list"

        for (status in listOf(1, 2)) {
            for (region in regions) {
                val hosts = listOf("hlth.io.mi.com", "$region.hlth.io.mi.com")
                for (host in hosts) {
                    try {
                        val url = "https://$host$signingPath"
                        val dataJson = """{"page_size":50,"status":$status}"""
                        val nonceB64 = XiaomiCloudCrypto.generateNonce()
                        val encParams = XiaomiCloudCrypto.miEncryptParams(
                            method = "POST",
                            signingPath = signingPath,
                            params = mapOf("data" to dataJson),
                            nonceB64 = nonceB64,
                            ssecurityB64 = ssecurity,
                        )
                        val resp = request(
                            method = "POST",
                            urlStr = url,
                            formParams = encParams,
                            extraHeaders = mapOf(
                                "User-Agent" to UA_HEALTH,
                                "region_tag" to region,
                            ),
                            extraCookies = mapOf(
                                "cUserId" to cUserId,
                                "serviceToken" to serviceToken,
                                "locale" to "en_us",
                            ),
                        )
                        if (resp.code != 200 || resp.text.isBlank()) continue
                        val dec = XiaomiCloudCrypto.miDecryptResponse(resp.text, nonceB64, ssecurity)
                        val devs = XiaomiCloudCrypto.extractWearablesFromSourceList(dec, region)
                        for (d in devs) {
                            val key = "${d.mac.uppercase(Locale.ROOT)}|${d.authKey}"
                            if (seen.add(key)) found.add(d)
                        }
                    } catch (_: Exception) {
                        continue
                    }
                }
            }
            if (found.isNotEmpty()) break
        }

        return if (found.isNotEmpty()) {
            CloudLoginResult.Success(found)
        } else {
            CloudLoginResult.Error(
                "Giriş başarılı ancak Mi Fitness bulutunda 32 haneli AuthKey bulunamadı. " +
                    "Bilekliğin bu Xiaomi hesabıyla Mi Fitness'te eşleşmiş olduğundan emin olun."
            )
        }
    }

    private fun extractQueryParam(urlStr: String, key: String): String {
        val q = urlStr.substringAfter('?', "").substringBefore('#')
        for (part in q.split('&')) {
            val eq = part.indexOf('=')
            if (eq > 0 && part.substring(0, eq) == key) {
                return URLDecoder.decode(part.substring(eq + 1), "UTF-8")
            }
        }
        return ""
    }

    companion object {
        private const val SID = "miothealth"
        private const val UA_LOGIN =
            "Mozilla/5.0 (Linux; Android 12; Pixel 4 Build/SP1A.210812.016.C1; wv) " +
                "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.6778.200 Mobile Safari/537.36"
        const val UA_WEBVIEW =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.6778.200 Mobile Safari/537.36"
        private const val UA_HEALTH = "Android-12-9.8.348i-google-Pixel 4"

        private val PHONE_LIKE_REGEX = Regex("^[+]?[0-9\\s-]{7,}$")

        fun absolutizeAccountUrl(urlStr: String): String {
            return if (urlStr.startsWith("http://", ignoreCase = true) ||
                urlStr.startsWith("https://", ignoreCase = true)
            ) {
                urlStr
            } else {
                val sep = if (urlStr.startsWith('/')) "" else "/"
                "https://account.xiaomi.com$sep$urlStr"
            }
        }

        /**
         * Preserves the full raw query string from `notificationUrl` while replacing only
         * the path with `/identity/list` (exact match to `hass-xiaomi-miot` `check_identity_list`).
         */
        fun buildIdentityListUrl(notificationUrl: String): String {
            return try {
                val uri = URI(notificationUrl)
                val query = uri.rawQuery
                val scheme = uri.scheme?.takeIf { it.isNotBlank() } ?: "https"
                val host = uri.host?.takeIf { it.isNotBlank() } ?: "account.xiaomi.com"
                if (!query.isNullOrBlank()) {
                    "$scheme://$host/identity/list?$query"
                } else {
                    "$scheme://$host/identity/list"
                }
            } catch (_: Exception) {
                val rawQuery = notificationUrl.substringAfter('?', "").substringBefore('#')
                if (rawQuery.isNotBlank()) {
                    "https://account.xiaomi.com/identity/list?$rawQuery"
                } else {
                    "https://account.xiaomi.com/identity/list"
                }
            }
        }

        /**
         * Extracts and absolutizes `skipUrl` if Xiaomi redirects post-2FA to a `/fe/...` prompt.
         */
        fun extractConfirmPhoneSkipUrl(urlStr: String): String? {
            return try {
                val uri = URI(urlStr)
                val path = uri.path.orEmpty()
                if (!path.startsWith("/fe/")) return null
                val rawQuery = uri.rawQuery ?: return null
                for (part in rawQuery.split('&')) {
                    val eq = part.indexOf('=')
                    if (eq > 0 && part.substring(0, eq) == "skipUrl") {
                        val decoded = URLDecoder.decode(part.substring(eq + 1), "UTF-8")
                        if (decoded.isNotBlank()) return absolutizeAccountUrl(decoded)
                    }
                }
                null
            } catch (_: Exception) {
                null
            }
        }

        fun normalizeUsername(raw: String): String {
            val trimmed = raw.trim()
            return if (PHONE_LIKE_REGEX.matches(trimmed)) {
                trimmed.replace(Regex("[\\s-]"), "")
            } else {
                trimmed
            }
        }

        fun applySetCookies(target: MutableMap<String, String>, setCookieHeaders: List<String>) {
            for (sc in setCookieHeaders) {
                val parts = sc.split(';')
                val first = parts.firstOrNull()?.trim().orEmpty()
                val eq = first.indexOf('=')
                if (eq <= 0) continue
                val k = first.substring(0, eq).trim()
                val v = first.substring(eq + 1).trim().trim('"')
                val expiredByAttr = parts.drop(1).any {
                    val low = it.trim().lowercase(Locale.ROOT)
                    low == "max-age=0" || low.startsWith("max-age=-")
                }
                if (expiredByAttr || v.isEmpty() || v.equals("EXPIRED", ignoreCase = true) || v.equals("deleted", ignoreCase = true)) {
                    target.remove(k)
                } else {
                    target[k] = v
                }
            }
        }
    }
}
