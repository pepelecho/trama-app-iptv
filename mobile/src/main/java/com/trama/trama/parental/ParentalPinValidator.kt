package com.trama.trama.parental

object ParentalPinValidator {

    const val PIN_LENGTH = 4

    fun normalize(raw: String?): String? {
        val digits = raw?.filter { it.isDigit() }.orEmpty()
        if (digits.length != PIN_LENGTH) return null
        return digits
    }

    fun isValid(raw: String?): Boolean = normalize(raw) != null

    fun matches(storedPin: String?, enteredPin: String?): Boolean {
        val normalizedStored = normalize(storedPin) ?: return false
        val normalizedEntered = normalize(enteredPin) ?: return false
        return normalizedStored == normalizedEntered
    }
}
