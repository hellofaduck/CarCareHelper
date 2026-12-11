package com.carcarehelper.app.data.db.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** Kind of an operation item row: a priced work line or a part line. Stored as TEXT with the constant name. */
enum class OperationItemKind {
    WORK,
    PART,
}

/**
 * One row of an operation's optional "works and parts" table. Rows die with
 * their parent operation (CASCADE); [cost] is nullable because legacy part
 * lines usually carry no price of their own.
 */
@Entity(
    tableName = "operation_items",
    foreignKeys = [
        ForeignKey(
            entity = OperationEntity::class,
            parentColumns = ["id"],
            childColumns = ["operationId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("operationId")],
)
data class OperationItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val operationId: Long,
    val kind: OperationItemKind,
    val name: String,
    val cost: Long? = null,
    val sortOrder: Int,
)
