package com.trama.trama.backup.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class BackupModuleRegistryTest {

    private class FakeHandler(override val moduleId: String) : BackupModuleHandler<String, String> {
        override val schemaVersion: Int = 1
        override val databaseScope: BackupDatabaseScope = BackupDatabaseScope.USER_SETTINGS_DATABASE
        override suspend fun export(): String = ""
        override fun toJson(raw: String): Any = raw
        override fun fromJson(value: Any): ValidationResult<String> = ValidationResult.Valid(value as String)
        override fun validate(raw: String): ValidationResult<String> = ValidationResult.Valid(raw)
        override suspend fun restore(data: String) {}
    }

    @Test
    fun registeredHandlerIsRetrievableById() {
        val registry = BackupModuleRegistry()
        val handler = FakeHandler("settings")

        registry.register(handler)

        assertEquals(handler, registry.get("settings"))
        assertEquals(listOf(handler), registry.all())
    }

    @Test
    fun unknownModuleIdReturnsNull() {
        val registry = BackupModuleRegistry()

        assertNull(registry.get("unknown"))
    }

    @Test
    fun duplicateModuleIdIsRejected() {
        val registry = BackupModuleRegistry()
        registry.register(FakeHandler("settings"))

        assertThrows(IllegalArgumentException::class.java) {
            registry.register(FakeHandler("settings"))
        }
    }

    @Test
    fun allPreservesRegistrationOrder() {
        val registry = BackupModuleRegistry()
        val first = FakeHandler("settings")
        val second = FakeHandler("favorites")

        registry.register(first)
        registry.register(second)

        assertEquals(listOf(first, second), registry.all())
    }
}
