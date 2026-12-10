package com.example.data.repository

import com.example.core.model.LessonPayment
import com.example.core.model.LessonPaymentTransaction
import com.example.core.model.RecordLessonPaymentResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

class MockPaymentRepository(
    initialPayments: List<LessonPayment> = emptyList()
) : PaymentRepository {

    private val payments = MutableStateFlow(initialPayments)
    private val transactions = MutableStateFlow<List<LessonPaymentTransaction>>(emptyList())
    private val ledgerMutex = Mutex()

    override fun getMonthlyPayments(year: Int, month: Int): Flow<List<LessonPayment>> =
        payments.asStateFlow().map { list -> list.filter { it.year == year && it.month == month } }

    override suspend fun getMonthlyPaymentsList(year: Int, month: Int): List<LessonPayment> =
        payments.value.filter { it.year == year && it.month == month }

    override suspend fun getPaymentForStudent(studentId: String, year: Int, month: Int): LessonPayment? =
        payments.value.find { it.studentId == studentId && it.year == year && it.month == month }

    override suspend fun getPaymentTransactions(
        studentId: String,
        year: Int,
        month: Int
    ): List<LessonPaymentTransaction> = transactions.value
        .filter { it.studentId == studentId && it.year == year && it.month == month }
        .sortedByDescending { it.createdAt }

    override suspend fun recordPayment(
        studentId: String,
        year: Int,
        month: Int,
        dueAmount: Double,
        amount: Double,
        paymentMethod: String,
        note: String?
    ): Result<RecordLessonPaymentResult> = ledgerMutex.withLock {
        if (studentId.isBlank() || year < 2020 || month !in 1..12) {
            return@withLock Result.failure(IllegalArgumentException("بيانات الطالب أو الفترة المالية غير صحيحة."))
        }
        if (!dueAmount.isFinite() || dueAmount <= 0.0 || !amount.isFinite() || amount <= 0.0) {
            return@withLock Result.failure(IllegalArgumentException("قيمة الاشتراك والدفعة يجب أن تكون أكبر من صفر."))
        }
        if (paymentMethod !in setOf("cash", "bank_transfer", "mobile_wallet", "other")) {
            return@withLock Result.failure(IllegalArgumentException("طريقة الدفع غير مدعومة."))
        }
        if ((note?.length ?: 0) > 500) {
            return@withLock Result.failure(IllegalArgumentException("الملاحظات أطول من الحد المسموح."))
        }

        val old = payments.value.find { it.studentId == studentId && it.year == year && it.month == month }
        if (old != null && old.amount != dueAmount && old.paidAmount > dueAmount) {
            return@withLock Result.failure(IllegalArgumentException("لا يمكن تخفيض المستحق إلى أقل من إجمالي ما تم تحصيله."))
        }
        val paidSoFar = old?.paidAmount ?: 0.0
        val remaining = (dueAmount - paidSoFar).coerceAtLeast(0.0)
        if (amount > remaining + 0.0001) {
            return@withLock Result.failure(IllegalArgumentException("مبلغ الدفعة أكبر من المتبقي المستحق."))
        }

        val now = System.currentTimeMillis()
        val transactionId = UUID.randomUUID().toString()
        val idempotencyKey = UUID.randomUUID().toString()
        val paidAt = java.time.OffsetDateTime.now().toString()
        val paidAmount = paidSoFar + amount
        val payment = LessonPayment(
            paymentId = old?.paymentId ?: UUID.randomUUID().toString(),
            studentId = studentId,
            teacherId = old?.teacherId ?: "mock-teacher-id",
            year = year,
            month = month,
            amount = dueAmount,
            paidAmount = paidAmount,
            isPaid = paidAmount + 0.0001 >= dueAmount,
            paidAt = if (paidAmount + 0.0001 >= dueAmount) paidAt else null,
            createdAt = old?.createdAt ?: now,
            updatedAt = now
        )
        val transaction = LessonPaymentTransaction(
            transactionId = transactionId,
            teacherId = payment.teacherId,
            studentId = studentId,
            monthlyPaymentId = payment.paymentId,
            year = year,
            month = month,
            amount = amount,
            paymentMethod = paymentMethod,
            note = note?.trim()?.takeIf { it.isNotEmpty() },
            idempotencyKey = idempotencyKey,
            paidAt = paidAt,
            createdAt = now
        )
        payments.update { oldList ->
            oldList.filterNot { it.studentId == studentId && it.year == year && it.month == month } + payment
        }
        transactions.update { it + transaction }
        Result.success(RecordLessonPaymentResult(payment, transaction, queuedOffline = false))
    }

    override suspend fun setPaymentStatus(
        studentId: String,
        year: Int,
        month: Int,
        isPaid: Boolean,
        amount: Double
    ): Result<LessonPayment> {
        val existing = getPaymentForStudent(studentId, year, month)
        val due = if (amount > 0) amount else existing?.amount ?: 0.0
        if (due <= 0.0) {
            return Result.failure(IllegalArgumentException("أدخل قيمة الاشتراك أولاً من شاشة الدفع."))
        }
        if (!isPaid) {
            if ((existing?.paidAmount ?: 0.0) > 0.0001) {
                return Result.failure(IllegalStateException("لا يمكن تحويل اشتراك به دفعات مسجلة إلى غير مدفوع أو حذف التحصيل."))
            }
            val now = System.currentTimeMillis()
            val dueRecord = LessonPayment(
                paymentId = existing?.paymentId ?: UUID.randomUUID().toString(),
                studentId = studentId,
                teacherId = existing?.teacherId ?: "mock-teacher-id",
                year = year,
                month = month,
                amount = due,
                paidAmount = 0.0,
                isPaid = false,
                paidAt = null,
                createdAt = existing?.createdAt ?: now,
                updatedAt = now
            )
            payments.update { old ->
                old.filterNot { it.studentId == studentId && it.year == year && it.month == month } + dueRecord
            }
            return Result.success(dueRecord)
        }
        val remaining = (due - (existing?.paidAmount ?: 0.0)).coerceAtLeast(0.0)
        return recordPayment(studentId, year, month, due, remaining, "cash").map { it.payment }
    }

    override suspend fun togglePaymentStatus(
        studentId: String,
        year: Int,
        month: Int,
        amount: Double
    ): Result<LessonPayment> {
        val existing = getPaymentForStudent(studentId, year, month)
        if (existing?.isPaid == true) {
            return Result.failure(IllegalStateException("الاشتراك مسدد بالفعل، ولا يمكن حذف سجل التحصيل تلقائيًا."))
        }
        val due = if (amount > 0.0) amount else existing?.amount ?: 0.0
        val remaining = (due - (existing?.paidAmount ?: 0.0)).coerceAtLeast(0.0)
        val result = recordPayment(studentId, year, month, due, remaining, "cash")
        return result.map { it.payment }
    }
}
