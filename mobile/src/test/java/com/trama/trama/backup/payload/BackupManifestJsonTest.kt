package com.trama.trama.backup.payload

import com.trama.trama.backup.domain.BackupManifest
import com.trama.trama.backup.domain.ValidationResult
import com.trama.trama.backup.format.BackupFormat
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupManifestJsonTest {

    private fun manifest() = BackupManifest(
        backupId = "b1f0b3f0-0000-4000-8000-000000000000",
        createdAtEpochMillis = 1_700_000_000_000L,
        formatVersion = BackupFormat.FORMAT_VERSION.toInt(),
        tramaVersionName = "1.4.2",
        moduleVersions = mapOf("settings" to 1, "playlists" to 1)
    )

    @Test
    fun deserializeReversesSerialize() {
        val original = manifest()

        val result = BackupManifestJson.deserialize(BackupManifestJson.serialize(original))

        assertTrue(result is ValidationResult.Valid)
        assertEquals(original, (result as ValidationResult.Valid).value)
    }

    @Test
    fun missingFieldIsInvalid() {
        val json = BackupManifestJson.serialize(manifest())
        json.remove("tramaVersionName")

        val result = BackupManifestJson.deserialize(json)

        assertTrue(result is ValidationResult.Invalid)
    }

    @Test
    fun blankBackupIdIsInvalid() {
        val json = BackupManifestJson.serialize(manifest())
        json.put("backupId", "")

        val result = BackupManifestJson.deserialize(json) as ValidationResult.Invalid

        assertTrue(result.errors.any { it.field == "backupId" })
    }

    @Test
    fun formatVersionFromTheFutureIsInvalid() {
        val json = BackupManifestJson.serialize(manifest())
        json.put("formatVersion", BackupFormat.FORMAT_VERSION + 1)

        val result = BackupManifestJson.deserialize(json) as ValidationResult.Invalid

        assertTrue(result.errors.any { it.field == "formatVersion" })
    }

    @Test
    fun formatVersionZeroIsInvalid() {
        val json = BackupManifestJson.serialize(manifest())
        json.put("formatVersion", 0)

        val result = BackupManifestJson.deserialize(json) as ValidationResult.Invalid

        assertTrue(result.errors.any { it.field == "formatVersion" })
    }

    @Test
    fun nonIntegerModuleVersionIsInvalid() {
        val json = BackupManifestJson.serialize(manifest())
        json.getJSONObject("moduleVersions").put("settings", "not-a-number")

        val result = BackupManifestJson.deserialize(json) as ValidationResult.Invalid

        assertTrue(result.errors.any { it.field == "moduleVersions.settings" })
    }

    @Test
    fun moduleVersionBelowOneIsInvalid() {
        val json = BackupManifestJson.serialize(manifest())
        json.getJSONObject("moduleVersions").put("settings", 0)

        val result = BackupManifestJson.deserialize(json) as ValidationResult.Invalid

        assertTrue(result.errors.any { it.field == "moduleVersions.settings" })
    }

    @Test
    fun malformedJsonTypeIsInvalid() {
        val json = JSONObject().put("backupId", 12345)

        val result = BackupManifestJson.deserialize(json)

        assertTrue(result is ValidationResult.Invalid)
    }
}
