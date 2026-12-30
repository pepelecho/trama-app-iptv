package com.trama.trama.backup.domain

class BackupModuleRegistry {

    private val handlers = linkedMapOf<String, BackupModuleHandler<*, *>>()

    fun register(handler: BackupModuleHandler<*, *>) {
        require(handler.moduleId !in handlers) {
            "Module '${handler.moduleId}' is already registered"
        }
        handlers[handler.moduleId] = handler
    }

    fun all(): List<BackupModuleHandler<*, *>> = handlers.values.toList()

    fun get(moduleId: String): BackupModuleHandler<*, *>? = handlers[moduleId]
}
