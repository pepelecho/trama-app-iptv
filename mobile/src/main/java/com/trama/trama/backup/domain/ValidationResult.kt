package com.trama.trama.backup.domain

sealed class ValidationResult<out T> {
    data class Valid<T>(val value: T) : ValidationResult<T>()
    data class Invalid(val errors: List<ValidationError>) : ValidationResult<Nothing>()
}

data class ValidationError(
    val moduleId: String,
    val field: String,
    val message: String
)
