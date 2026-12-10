package com.example.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "payment_transactions",
    indices = [
        Index(value = ["teacher_id", "student_id", "year", "month", "paid_at"]),
        Index(value = ["teacher_id", "idempotency_key"], unique = true),
        Index(value = ["teacher_id", "collection_batch_id"])
    ]
)
data class PaymentTransactionEntity(
    @PrimaryKey
    @ColumnInfo(name = "transaction_id") val transactionId: String,
    @ColumnInfo(name = "teacher_id") val teacherId: String,
    @ColumnInfo(name = "student_id") val studentId: String,
    @ColumnInfo(name = "monthly_payment_id") val monthlyPaymentId: String,
    @ColumnInfo(name = "organization_id") val organizationId: String? = null,
    @ColumnInfo(name = "collection_batch_id") val collectionBatchId: String? = null,
    @ColumnInfo(name = "balance_after") val balanceAfter: Double? = null,
    @ColumnInfo(name = "year") val year: Int,
    @ColumnInfo(name = "month") val month: Int,
    @ColumnInfo(name = "amount") val amount: Double,
    @ColumnInfo(name = "payment_method") val paymentMethod: String,
    @ColumnInfo(name = "note") val note: String? = null,
    @ColumnInfo(name = "idempotency_key") val idempotencyKey: String,
    @ColumnInfo(name = "paid_at") val paidAt: String,
    @ColumnInfo(name = "created_at") val createdAt: Long
)
