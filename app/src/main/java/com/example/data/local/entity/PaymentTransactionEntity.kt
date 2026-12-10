package com.example.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "payment_transactions",
    indices = [
        Index(value = ["teacher_id", "student_id", "year", "month", "paid_at"]),
        Index(value = ["teacher_id", "collection_batch_id"])
    ]
)
data class PaymentTransactionEntity(
    @PrimaryKey
    @ColumnInfo(name = "transaction_id")
    val transactionId: String,

    @ColumnInfo(name = "idempotency_key")
    val idempotencyKey: String,

    @ColumnInfo(name = "teacher_id")
    val teacherId: String,

    @ColumnInfo(name = "student_id")
    val studentId: String,

    @ColumnInfo(name = "student_name")
    val studentName: String,

    @ColumnInfo(name = "student_code")
    val studentCode: String = "",

    @ColumnInfo(name = "grade_id")
    val gradeId: String = "",

    @ColumnInfo(name = "grade_name")
    val gradeName: String = "",

    @ColumnInfo(name = "group_id")
    val groupId: String? = null,

    @ColumnInfo(name = "group_name")
    val groupName: String? = null,

    @ColumnInfo(name = "year")
    val year: Int,

    @ColumnInfo(name = "month")
    val month: Int,

    @ColumnInfo(name = "due_amount")
    val dueAmount: Double,

    @ColumnInfo(name = "transaction_amount")
    val transactionAmount: Double,

    @ColumnInfo(name = "total_paid_to_date")
    val totalPaidToDate: Double,

    @ColumnInfo(name = "balance_after")
    val balanceAfter: Double,

    @ColumnInfo(name = "payment_method")
    val paymentMethod: String,

    @ColumnInfo(name = "note")
    val note: String? = null,

    @ColumnInfo(name = "paid_at")
    val paidAt: String,

    @ColumnInfo(name = "collection_batch_id")
    val collectionBatchId: String? = null
)
