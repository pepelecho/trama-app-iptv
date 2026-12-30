package com.trama.trama.data.local.entities

import androidx.room.Entity
import androidx.room.Index
import com.trama.trama.data.local.enums.CategoryKind

@Entity(
    tableName = "categories",
    primaryKeys = ["playlistId", "kind", "categoryId"],
    indices = [
        Index("playlistId", "kind")
    ]
)
data class CategoryEntity(
    val playlistId: Long,
    val kind: CategoryKind,
    val categoryId: String,
    val categoryName: String,
    val sortOrder: Int = 0
)
