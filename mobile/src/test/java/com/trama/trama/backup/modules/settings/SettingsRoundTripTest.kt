package com.trama.trama.backup.modules.settings

import com.trama.trama.backup.domain.ValidationResult
import com.trama.trama.data.local.entities.UserSettingsEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Modifier

/**
 * Red de seguridad: CADA campo de los ajustes del usuario debe sobrevivir a exportar y restaurar.
 * Se rellena la entidad por reflexión con valores distintos por campo, así que si alguien añade
 * una opción nueva a [UserSettingsEntity] y olvida copiarla en la copia de seguridad
 * (SettingsDto / SettingsJson / SettingsEntityMapper), esta prueba falla con el nombre del campo.
 */
class SettingsRoundTripTest {

    private fun filledEntity(booleans: Boolean): UserSettingsEntity {
        val fields = UserSettingsEntity::class.java.declaredFields.filter { !Modifier.isStatic(it.modifiers) }
        val ctor = UserSettingsEntity::class.java.constructors.first { it.parameterCount == fields.size }
        val args = fields.mapIndexed { index, field ->
            when {
                field.name == "id" -> UserSettingsEntity.SINGLETON_ID
                field.type == java.lang.Boolean.TYPE -> booleans
                field.type == Integer.TYPE -> 100 + index
                field.type == java.lang.Long.TYPE -> 1_000L + index
                field.type == String::class.java -> "valor_${field.name}"
                else -> error("Tipo no soportado en la prueba: ${field.name} (${field.type})")
            }
        }
        return ctor.newInstance(*args.toTypedArray()) as UserSettingsEntity
    }

    private fun roundTrip(entity: UserSettingsEntity): UserSettingsEntity {
        val json = SettingsJson.serialize(entity.toSettingsDto())
        val parsed = SettingsJson.deserialize(json)
        assertTrue("La lectura de la copia fallo: $parsed", parsed is ValidationResult.Valid)
        return (parsed as ValidationResult.Valid).value.toEntity()
    }

    private fun assertSameFields(expected: UserSettingsEntity, actual: UserSettingsEntity) {
        UserSettingsEntity::class.java.declaredFields
            .filter { !Modifier.isStatic(it.modifiers) }
            .forEach {
                it.isAccessible = true
                assertEquals("Campo que no sobrevive a la copia: ${it.name}", it.get(expected), it.get(actual))
            }
    }

    @Test
    fun `todos los ajustes sobreviven con los booleanos a verdadero`() {
        val entity = filledEntity(booleans = true)
        assertSameFields(entity, roundTrip(entity))
    }

    @Test
    fun `todos los ajustes sobreviven con los booleanos a falso`() {
        val entity = filledEntity(booleans = false)
        assertSameFields(entity, roundTrip(entity))
    }
}
