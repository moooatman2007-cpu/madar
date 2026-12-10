package com.example.data.repository

import com.example.core.model.LessonPayment
import com.example.core.model.LessonPaymentTransaction
import com.example.core.model.RecordLessonPaymentResult
import kotlinx.coroutines.flow.Flow

interface PaymentRepository {
    fun getMonthlyPayments(year: Int, month: Int): Flow<List<LessonPayment>>
    suspend fun getMonthlyPaymentsList(year: Int, month: Int): List<LessonPayment>
    suspend fun getPaymentForStudent(studentId: String, year: Int, month: Int): LessonPayment?

    /** Records one cash/bank/wallet transaction without overwriting earlier payments. */
    suspend fun recordPayment(
        studentId: String,
        year: Int,
        month: Int,
        dueAmount: Double,
        amount: Double,
        paymentMethod: String,
        note: String? = null
    ): Result<RecordLessonPaymentResult> =
        Result.failure(UnsupportedOperationException("Payment ledger is not supported by this repository."))

    /** Returns the immutable payment transaction history for the selected student and period. */
    suspend fun getPaymentTransactions(
        studentId: String,
        year: Int,
        month: Int
    ): List<LessonPaymentTransaction> = emptyList()

    /** Backward-compatible mark-paid operation. Unmarking a payment is intentionally rejected. */
    suspend fun setPaymentStatus(
        studentId: String,
        year: Int,
        month: Int,
        isPaid: Boolean,
        amount: Double = 0.0
    ): Result<LessonPayment>

    suspend fun togglePaymentStatus(
        studentId: String,
        year: Int,
        month: Int,
        amount: Double = 0.0
    ): Result<LessonPayment>
}
