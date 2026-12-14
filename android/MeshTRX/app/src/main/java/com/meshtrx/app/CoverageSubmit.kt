package com.meshtrx.app

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Locale

/**
 * Заявка на карту сети (meshtrx.ru/coverage). Подписывается ключом P-256,
 * который создаётся в защищённом хранилище Android и не покидает телефон:
 * сервер по подписи знает, что точку двигает её владелец, и чужую точку
 * подделать нельзя. Первую заявку ключа одобряет человек в админке сайта,
 * дальше обновления с этого телефона проходят сами.
 *
 * Подписываемая строка — часть протокола и собирается байт в байт как на
 * сервере (server/coverage/coverage_server.py, canonical). Координаты уходят
 * строками с шестью знаками: так сервер и телефон заведомо видят одно и то
 * же число, без расхождений в округлении double.
 */
object CoverageSubmit {

    private const val KEY_ALIAS = "meshtrx_coverage"
    private const val URL_SUBMIT = "https://meshtrx.ru/api/coverage/submit"

    data class Request(
        val nodeId: String,
        val name: String,
        val lat: Double,
        val lon: Double,
        val heightM: Int?,
        val place: String
    )

    sealed class Result {
        object Pending : Result()          // ждёт одобрения
        object Updated : Result()          // точка уже наша — обновлена
        data class Error(val message: String) : Result()
    }

    private fun keyPair(): Pair<PrivateKey, PublicKey> {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!ks.containsAlias(KEY_ALIAS)) {
            val gen = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
            gen.initialize(
                KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .build()
            )
            gen.generateKeyPair()
        }
        val priv = ks.getKey(KEY_ALIAS, null) as PrivateKey
        val pub = ks.getCertificate(KEY_ALIAS).publicKey
        return priv to pub
    }

    private fun f6(v: Double) = String.format(Locale.US, "%.6f", v)

    /** Отправить заявку. Блокирующий вызов — только не из главного потока. */
    fun send(r: Request): Result = try {
        val (priv, pub) = keyPair()
        val lat = f6(r.lat)
        val lon = f6(r.lon)
        val ts = System.currentTimeMillis() / 1000
        val nonce = ByteArray(8).also { SecureRandom().nextBytes(it) }
            .joinToString("") { "%02x".format(it) }
        val node = r.nodeId.uppercase(Locale.US)
        val canonical = listOf(
            "meshtrx-coverage-v1", "point", node, lat, lon,
            r.heightM?.toString() ?: "", r.name, r.place, ts.toString(), nonce
        ).joinToString("\n")
        val sig = Signature.getInstance("SHA256withECDSA").run {
            initSign(priv); update(canonical.toByteArray(Charsets.UTF_8)); sign()
        }
        val body = JSONObject().apply {
            put("kind", "point")
            put("node_id", node)
            put("lat", lat); put("lon", lon)
            if (r.heightM != null) put("height_m", r.heightM)
            put("name", r.name); put("place", r.place)
            put("ts", ts); put("nonce", nonce)
            put("consent", true)
            put("pubkey", Base64.encodeToString(pub.encoded, Base64.NO_WRAP))
            put("sig", Base64.encodeToString(sig, Base64.NO_WRAP))
        }
        val conn = (URL(URL_SUBMIT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000; readTimeout = 15000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val text = (if (code < 400) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.use { it.readText() } ?: ""
        conn.disconnect()
        when (code) {
            200 -> Result.Updated
            202 -> Result.Pending
            else -> Result.Error(
                runCatching { JSONObject(text).optString("error") }.getOrNull()
                    ?.takeIf { it.isNotBlank() } ?: "HTTP $code")
        }
    } catch (e: Exception) {
        Result.Error(e.message ?: e.javaClass.simpleName)
    }
}
