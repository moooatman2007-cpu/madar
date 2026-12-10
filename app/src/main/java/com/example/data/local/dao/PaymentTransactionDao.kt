package com.example.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.data.local.entity.PaymentTransactionEntity

@Dao
interface PaymentTransactionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(transaction: PaymentTransactionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(transactions: List<PaymentTransactionEntity>)

    @Query("""
        SELECT * FROM payment_transactions
        WHERE teacher_id = :teacherId AND student_id = :studentId
          AND year = :year AND month = :month
        ORDER BY paid_at DESC
    """)
    suspend fun getForStudentPeriod(
        teacherId: String,
        studentId: String,
        year: Int,
        month: Int
    ): List<PaymentTransactionEntity>

    @Query("""
        SELECT * FROM payment_transactions
        WHERE teacher_id = :teacherId AND year = :year AND month = :month
        ORDER BY paid_at DESC
    """)
    suspend fun getForPeriod(
        teacherId: String,
        year: Int,
        month: Int
    ): List<PaymentTransactionEntity>

    @Query("DELETE FROM payment_transactions WHERE teacher_id = :teacherId")
    suspend fun deleteForTeacher(teacherId: String)

    @Query("DELETE FROM payment_transactions")
    suspend fun clearAll()
}
