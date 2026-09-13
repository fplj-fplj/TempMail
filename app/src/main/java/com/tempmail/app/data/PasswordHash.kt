package com.tempmail.app.data

import java.security.MessageDigest

/**
 * SHA-256 helpers.
 *
 * The backend does **not** hash passwords on two of its endpoints; it compares
 * and stores whatever the client sends:
 *
 *  - `POST /api/address_login`               compares `SHA-256(plaintext)` hex against the stored value
 *  - `POST /api/address_change_password`     stores the supplied value verbatim
 *  - `POST /api/address/:id/reset_password`  stores the supplied value verbatim
 *  - `POST /open_api/admin_login`            compares `SHA-256(plaintext)` hex
 *  - `POST /open_api/site_login`             compares `SHA-256(plaintext)` hex
 *
 * Meanwhile the `x-admin-auth` header carries the **raw** admin password.
 * Getting this wrong produces an unhelpful 401, so it is centralised here.
 *
 * Format is lowercase hex, 64 characters, unsalted, over UTF-8 bytes.
 */
object PasswordHash {

    fun sha256Hex(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest(value.toByteArray(Charsets.UTF_8))
        return buildString(bytes.size * 2) {
            for (b in bytes) {
                val i = b.toInt() and 0xFF
                append(HEX[i ushr 4])
                append(HEX[i and 0x0F])
            }
        }
    }

    private val HEX = "0123456789abcdef".toCharArray()
}
