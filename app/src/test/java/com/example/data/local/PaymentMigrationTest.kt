package com.example.data.local

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PaymentMigrationTest {
    private lateinit var context: Context
    private lateinit var helper: SupportSQLiteOpenHelper
    private lateinit var database: SupportSQLiteDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name("payment-migration-test.db")
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE payments (
                                payment_id TEXT NOT NULL PRIMARY KEY,
                                teacher_id TEXT NOT NULL,
                                student_id TEXT NOT NULL,
                                year INTEGER NOT NULL,
                                month INTEGER NOT NULL,
                                amount REAL NOT NULL,
                                paid_amount REAL NOT NULL DEFAULT 0,
                                is_paid INTEGER NOT NULL DEFAULT 0,
                                paid_at TEXT
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            """
                            CREATE TABLE payment_transactions (
                                transaction_id TEXT NOT NULL PRIMARY KEY,
                                teacher_id TEXT NOT NULL,
                                student_id TEXT NOT NULL,
                                year INTEGER NOT NULL,
                                month INTEGER NOT NULL,
                                transaction_amount REAL NOT NULL
                            )
                            """.trimIndent()
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        database = helper.writableDatabase
    }

    @After
    fun tearDown() {
        helper.close()
        context.deleteDatabase("payment-migration-test.db")
    }

    @Test
    fun migrationPreservesLegacyPaidAndRebuildsLedgerBalances() {
        database.execSQL(
            "INSERT INTO payments VALUES ('legacy-paid', 'teacher-1', 'student-1', 2026, 12, 100, 0, 1, '2026-12-01')"
        )
        database.execSQL(
            "INSERT INTO payments VALUES ('partial', 'teacher-1', 'student-2', 2026, 12, 100, 0, 0, NULL)"
        )
        database.execSQL(
            "INSERT INTO payment_transactions VALUES ('tx-1', 'teacher-1', 'student-2', 2026, 12, 30)"
        )
        database.execSQL(
            "INSERT INTO payment_transactions VALUES ('tx-2', 'teacher-1', 'student-2', 2026, 12, 20)"
        )
        database.execSQL(
            "INSERT INTO payments VALUES ('unpaid', 'teacher-1', 'student-3', 2026, 12, 100, 0, 0, NULL)"
        )

        AppDatabase.MIGRATION_8_9.migrate(database)

        assertPayment("legacy-paid", expectedPaid = 100.0, expectedIsPaid = true)
        assertPayment("partial", expectedPaid = 50.0, expectedIsPaid = false)
        assertPayment("unpaid", expectedPaid = 0.0, expectedIsPaid = false)
    }

    private fun assertPayment(id: String, expectedPaid: Double, expectedIsPaid: Boolean) {
        val cursor = database.query(
            "SELECT paid_amount, is_paid FROM payments WHERE payment_id = '$id'"
        )
        cursor.use {
            assertTrue("Expected payment row $id", it.moveToFirst())
            assertEquals(expectedPaid, it.getDouble(0), 0.001)
            assertEquals(expectedIsPaid, it.getInt(1) == 1)
        }
    }
}
