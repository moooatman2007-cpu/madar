package com.example.data.repository

import com.example.core.model.LessonPayment
import com.example.core.model.PaymentCollectionRow
import com.example.core.model.PaymentReceipt
import com.example.core.model.Student
import kotlinx.coroutines.flow.Flow

interface PaymentRepository {
    /**
     * Observes/fetches all payments for all students of the current teacher for a specific month and year in a single query.
     */
    fun getMonthlyPayments(year: Int, month: Int): Flow<List<LessonPayment>>

    /**
     * Direct suspend function to fetch all payments for the month in one single query.
     */
    suspend fun getMonthlyPaymentsList(year: Int, month: Int): List<LessonPayment>


    /** Reads the secured collection detail view for a teacher and period. */
    suspend fun getCollectionDetails(year: Int, month: Int): List<PaymentCollectionRow> = emptyList()

    /** Reads immutable payment receipts for one student and period. */
    suspend fun getReceipts(studentId: String, year: Int, month: Int): List<PaymentReceipt> = emptyList()

    /** Saves group monthly dues locally and queues the server RPC for offline-first sync. */
    suspend fun setGroupMonthlyDues(
        groupId: String,
        groupName: String,
        gradeName: String,
        students: List<Student>,
        year: Int,
        month: Int,
        dueAmount: Double
    ): Result<Unit> = Result.failure(UnsupportedOperationException("إعداد المستحقات غير متاح في هذا المستودع."))

    /** Records a partial or full payment as a separate immutable transaction. */
    suspend fun recordPayment(
        row: PaymentCollectionRow,
        amount: Double,
        paymentMethod: String,
        note: String?
    ): Result<PaymentReceipt> = Result.failure(UnsupportedOperationException("تسجيل الدفعات غير متاح في هذا المستودع."))

    /** Records full remaining balances for only the students selected by the teacher. */
    suspend fun recordGroupPayments(
        groupId: String,
        year: Int,
        month: Int,
        selectedRows: List<PaymentCollectionRow>,
        paymentMethod: String = "cash"
    ): Result<List<PaymentReceipt>> = Result.failure(UnsupportedOperationException("التحصيل الجماعي غير متاح في هذا المستودع."))

    /**
     * Retrieves the payment record for a single student for a specific month and year.
     */
    suspend fun getPaymentForStudent(studentId: String, year: Int, month: Int): LessonPayment?

    /**
     * Sets the payment status (Paid / Unpaid) for a student for a specific month and year.
     */
    suspend fun setPaymentStatus(
        studentId: String,
        year: Int,
        month: Int,
        isPaid: Boolean,
        amount: Double = 0.0
    ): Result<LessonPayment>

    /**
     * Toggles the payment status for a student for a specific month and year.
     */
    suspend fun togglePaymentStatus(
        studentId: String,
        year: Int,
        month: Int,
        amount: Double = 0.0
    ): Result<LessonPayment>
}
