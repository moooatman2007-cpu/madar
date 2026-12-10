package com.example.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class SupabaseLessonPaymentDto(
    @SerialName("id") val id: String? = null,
    @SerialName("teacher_id") val teacherId: String? = null,
    @SerialName("student_id") val studentId: String,
    @SerialName("year") val year: Int,
    @SerialName("month") val month: Int,
    @SerialName("amount") val amount: Double = 0.0,
    @SerialName("paid_amount") val paidAmount: Double = 0.0,
    @SerialName("is_paid") val isPaid: Boolean = false,
    @SerialName("paid_at") val paidAt: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null
) {
    fun toLessonPayment(): LessonPayment {
        val safePaid = paidAmount.coerceAtLeast(0.0)
        return LessonPayment(
            paymentId = id ?: "",
            studentId = studentId,
            teacherId = teacherId ?: "",
            year = year,
            month = month,
            amount = amount,
            paidAmount = safePaid,
            isPaid = amount > 0.0 && safePaid >= amount,
            paidAt = paidAt,
            createdAt = parseIsoToMillis(createdAt),
            updatedAt = parseIsoToMillis(updatedAt)
        )
    }
}

@Serializable
data class UpsertLessonPaymentRequest(
    @SerialName("teacher_id") val teacherId: String,
    @SerialName("student_id") val studentId: String,
    @SerialName("year") val year: Int,
    @SerialName("month") val month: Int,
    @SerialName("amount") val amount: Double,
    @SerialName("paid_amount") val paidAmount: Double = 0.0,
    @SerialName("is_paid") val isPaid: Boolean,
    @SerialName("paid_at") val paidAt: String? = null
)

@Serializable
data class RecordLessonPaymentRequest(
    @SerialName("p_transaction_id") val transactionId: String,
    @SerialName("p_idempotency_key") val idempotencyKey: String,
    @SerialName("p_teacher_id") val teacherId: String,
    @SerialName("p_student_id") val studentId: String,
    @SerialName("p_year") val year: Int,
    @SerialName("p_month") val month: Int,
    @SerialName("p_due_amount") val dueAmount: Double,
    @SerialName("p_amount") val amount: Double,
    @SerialName("p_payment_method") val paymentMethod: String,
    @SerialName("p_note") val note: String? = null
)

@Serializable
data class MonthlyPaymentDueItem(
    @SerialName("student_id") val studentId: String,
    @SerialName("due_amount") val dueAmount: Double
)

@Serializable
data class SetMonthlyPaymentDuesRequest(
    @SerialName("p_teacher_id") val teacherId: String,
    @SerialName("p_group_id") val groupId: String,
    @SerialName("p_year") val year: Int,
    @SerialName("p_month") val month: Int,
    @SerialName("p_items") val items: List<MonthlyPaymentDueItem>
)

@Serializable
data class RecordLessonPaymentBatchItem(
    @SerialName("student_id") val studentId: String,
    @SerialName("transaction_id") val transactionId: String,
    @SerialName("idempotency_key") val idempotencyKey: String,
    @SerialName("due_amount") val dueAmount: Double,
    @SerialName("amount") val amount: Double,
    @SerialName("payment_method") val paymentMethod: String,
    @SerialName("note") val note: String? = null
)

@Serializable
data class RecordLessonPaymentBatchRequest(
    @SerialName("p_batch_id") val batchId: String,
    @SerialName("p_teacher_id") val teacherId: String,
    @SerialName("p_group_id") val groupId: String,
    @SerialName("p_year") val year: Int,
    @SerialName("p_month") val month: Int,
    @SerialName("p_items") val items: List<RecordLessonPaymentBatchItem>
)

@Serializable
data class SupabaseLessonPaymentTransactionDto(
    @SerialName("id") val id: String,
    @SerialName("teacher_id") val teacherId: String,
    @SerialName("student_id") val studentId: String,
    @SerialName("monthly_payment_id") val monthlyPaymentId: String,
    @SerialName("organization_id") val organizationId: String? = null,
    @SerialName("collection_batch_id") val collectionBatchId: String? = null,
    @SerialName("balance_after") val balanceAfter: Double? = null,
    @SerialName("year") val year: Int,
    @SerialName("month") val month: Int,
    @SerialName("amount") val amount: Double,
    @SerialName("payment_method") val paymentMethod: String,
    @SerialName("note") val note: String? = null,
    @SerialName("idempotency_key") val idempotencyKey: String,
    @SerialName("paid_at") val paidAt: String,
    @SerialName("created_at") val createdAt: String? = null
) {
    fun toDomain() = LessonPaymentTransaction(
        transactionId = id,
        teacherId = teacherId,
        studentId = studentId,
        monthlyPaymentId = monthlyPaymentId,
        organizationId = organizationId,
        collectionBatchId = collectionBatchId,
        balanceAfter = balanceAfter,
        year = year,
        month = month,
        amount = amount,
        paymentMethod = paymentMethod,
        note = note,
        idempotencyKey = idempotencyKey,
        paidAt = paidAt,
        createdAt = parseIsoToMillis(createdAt ?: paidAt)
    )
}

@Serializable
data class RecordLessonPaymentResponse(
    @SerialName("transaction") val transaction: SupabaseLessonPaymentTransactionDto,
    @SerialName("payment") val payment: SupabaseLessonPaymentDto
)

@Serializable
data class RecordLessonPaymentBatchResponse(
    @SerialName("batch_id") val batchId: String,
    @SerialName("group_id") val groupId: String,
    @SerialName("year") val year: Int,
    @SerialName("month") val month: Int,
    @SerialName("transaction_count") val transactionCount: Int,
    @SerialName("total_collected") val totalCollected: Double,
    @SerialName("results") val results: List<RecordLessonPaymentResponse>
)

@Serializable
data class SetMonthlyPaymentDuesResponse(
    @SerialName("teacher_id") val teacherId: String,
    @SerialName("group_id") val groupId: String,
    @SerialName("year") val year: Int,
    @SerialName("month") val month: Int,
    @SerialName("students_count") val studentsCount: Int,
    @SerialName("total_due") val totalDue: Double
)

@Serializable
data class PaymentCollectionSummaryDto(
    @SerialName("teacher_id") val teacherId: String,
    @SerialName("grade_id") val gradeId: String? = null,
    @SerialName("grade_name") val gradeName: String? = null,
    @SerialName("group_id") val groupId: String? = null,
    @SerialName("group_name") val groupName: String? = null,
    @SerialName("year") val year: Int,
    @SerialName("month") val month: Int,
    @SerialName("students_count") val studentsCount: Int,
    @SerialName("fully_paid_count") val fullyPaidCount: Int,
    @SerialName("partially_paid_count") val partiallyPaidCount: Int,
    @SerialName("unpaid_count") val unpaidCount: Int,
    @SerialName("overdue_count") val overdueCount: Int,
    @SerialName("total_due") val totalDue: Double,
    @SerialName("total_paid") val totalPaid: Double,
    @SerialName("total_remaining") val totalRemaining: Double
) {
    fun toDomain() = PaymentCollectionSummary(
        teacherId, gradeId, gradeName, groupId, groupName, year, month,
        studentsCount, fullyPaidCount, partiallyPaidCount, unpaidCount, overdueCount,
        totalDue, totalPaid, totalRemaining
    )
}

@Serializable
data class PaymentCollectionDetailDto(
    @SerialName("monthly_payment_id") val monthlyPaymentId: String,
    @SerialName("teacher_id") val teacherId: String,
    @SerialName("student_id") val studentId: String,
    @SerialName("full_name") val fullName: String,
    @SerialName("student_code") val studentCode: String? = null,
    @SerialName("grade_id") val gradeId: String? = null,
    @SerialName("grade_name") val gradeName: String? = null,
    @SerialName("group_id") val groupId: String? = null,
    @SerialName("group_name") val groupName: String? = null,
    @SerialName("year") val year: Int,
    @SerialName("month") val month: Int,
    @SerialName("due_amount") val dueAmount: Double,
    @SerialName("paid_amount") val paidAmount: Double,
    @SerialName("remaining_amount") val remainingAmount: Double,
    @SerialName("payment_status") val paymentStatus: String,
    @SerialName("is_overdue") val isOverdue: Boolean,
    @SerialName("transaction_count") val transactionCount: Int,
    @SerialName("transaction_total") val transactionTotal: Double,
    @SerialName("has_ledger_mismatch") val hasLedgerMismatch: Boolean,
    @SerialName("has_legacy_status_mismatch") val hasLegacyStatusMismatch: Boolean
) {
    fun toDomain() = PaymentCollectionDetail(
        monthlyPaymentId, teacherId, studentId, fullName, studentCode, gradeId, gradeName,
        groupId, groupName, year, month, dueAmount, paidAmount, remainingAmount,
        paymentStatus, isOverdue, transactionCount, transactionTotal,
        hasLedgerMismatch, hasLegacyStatusMismatch
    )
}

@Serializable
data class PaymentReceiptDto(
    @SerialName("transaction_id") val transactionId: String,
    @SerialName("collection_batch_id") val collectionBatchId: String? = null,
    @SerialName("receipt_number") val receiptNumber: String,
    @SerialName("teacher_id") val teacherId: String,
    @SerialName("student_id") val studentId: String,
    @SerialName("full_name") val studentName: String,
    @SerialName("student_code") val studentCode: String? = null,
    @SerialName("grade_name") val gradeName: String? = null,
    @SerialName("group_name") val groupName: String? = null,
    @SerialName("year") val year: Int,
    @SerialName("month") val month: Int,
    @SerialName("due_amount") val dueAmount: Double,
    @SerialName("transaction_amount") val transactionAmount: Double,
    @SerialName("total_paid_to_date") val totalPaidToDate: Double,
    @SerialName("current_remaining_amount") val currentRemainingAmount: Double,
    @SerialName("balance_after") val balanceAfter: Double? = null,
    @SerialName("payment_method") val paymentMethod: String,
    @SerialName("note") val note: String? = null,
    @SerialName("paid_at") val paidAt: String,
    @SerialName("created_at") val createdAt: String? = null
) {
    fun toDomain() = PaymentReceipt(
        transactionId, collectionBatchId, receiptNumber, teacherId, studentId, studentName,
        studentCode, gradeName, groupName, year, month, dueAmount, transactionAmount,
        totalPaidToDate, currentRemainingAmount, balanceAfter, paymentMethod, note, paidAt
    )
}

data class LessonPaymentTransaction(
    val transactionId: String,
    val teacherId: String,
    val studentId: String,
    val monthlyPaymentId: String,
    val organizationId: String? = null,
    val collectionBatchId: String? = null,
    val balanceAfter: Double? = null,
    val year: Int,
    val month: Int,
    val amount: Double,
    val paymentMethod: String,
    val note: String? = null,
    val idempotencyKey: String,
    val paidAt: String,
    val createdAt: Long = System.currentTimeMillis()
)

data class PaymentCollectionSummary(
    val teacherId: String,
    val gradeId: String?,
    val gradeName: String?,
    val groupId: String?,
    val groupName: String?,
    val year: Int,
    val month: Int,
    val studentsCount: Int,
    val fullyPaidCount: Int,
    val partiallyPaidCount: Int,
    val unpaidCount: Int,
    val overdueCount: Int,
    val totalDue: Double,
    val totalPaid: Double,
    val totalRemaining: Double
)

data class PaymentCollectionDetail(
    val monthlyPaymentId: String,
    val teacherId: String,
    val studentId: String,
    val fullName: String,
    val studentCode: String?,
    val gradeId: String?,
    val gradeName: String?,
    val groupId: String?,
    val groupName: String?,
    val year: Int,
    val month: Int,
    val dueAmount: Double,
    val paidAmount: Double,
    val remainingAmount: Double,
    val paymentStatus: String,
    val isOverdue: Boolean,
    val transactionCount: Int,
    val transactionTotal: Double,
    val hasLedgerMismatch: Boolean,
    val hasLegacyStatusMismatch: Boolean
)

data class PaymentReceipt(
    val transactionId: String,
    val collectionBatchId: String?,
    val receiptNumber: String,
    val teacherId: String,
    val studentId: String,
    val studentName: String,
    val studentCode: String?,
    val gradeName: String?,
    val groupName: String?,
    val year: Int,
    val month: Int,
    val dueAmount: Double,
    val transactionAmount: Double,
    val totalPaidToDate: Double,
    val currentRemainingAmount: Double,
    val balanceAfter: Double?,
    val paymentMethod: String,
    val note: String?,
    val paidAt: String
)

data class BatchPaymentItem(
    val studentId: String,
    val dueAmount: Double,
    val amount: Double,
    val paymentMethod: String = "cash",
    val note: String? = null
)

data class RecordLessonPaymentResult(
    val payment: LessonPayment,
    val transaction: LessonPaymentTransaction,
    val queuedOffline: Boolean
)

data class BatchPaymentResult(
    val batchId: String,
    val groupId: String,
    val transactionCount: Int,
    val totalCollected: Double,
    val results: List<RecordLessonPaymentResult>,
    val queuedOffline: Boolean
)

data class LessonPayment(
    val paymentId: String = "",
    val studentId: String,
    val teacherId: String = "",
    val year: Int,
    val month: Int,
    val amount: Double = 0.0,
    val paidAmount: Double = 0.0,
    val isPaid: Boolean = false,
    val paidAt: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    val remainingAmount: Double
        get() = (amount - paidAmount.coerceAtLeast(0.0)).coerceAtLeast(0.0)
}

private fun parseIsoToMillis(isoString: String?): Long {
    if (isoString.isNullOrBlank()) return System.currentTimeMillis()
    return try {
        java.time.OffsetDateTime.parse(isoString).toInstant().toEpochMilli()
    } catch (_: Exception) {
        try {
            java.time.Instant.parse(isoString).toEpochMilli()
        } catch (_: Exception) {
            System.currentTimeMillis()
        }
    }
}
