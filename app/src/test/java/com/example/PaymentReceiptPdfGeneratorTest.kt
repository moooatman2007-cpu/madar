package com.example

import com.example.core.model.PaymentReceipt
import com.example.util.PaymentReceiptPdfGenerator
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PaymentReceiptPdfGeneratorTest {

    @Test
    fun arabicReceiptGeneratesReadablePdfDocument() {
        val receipt = PaymentReceipt(
            transactionId = "12345678-1234-4234-9234-123456789012",
            receiptNumber = "LP-12345678123442349234123456789012",
            teacherId = "teacher-1",
            studentId = "student-1",
            fullName = "أحمد محمد علي",
            studentCode = "ST-00001",
            gradeId = "grade-1",
            gradeName = "الصف الأول الابتدائي",
            groupId = "group-1",
            groupName = "مجموعة الأحد",
            year = 2026,
            month = 12,
            dueAmount = 250.0,
            transactionAmount = 100.0,
            totalPaidToDate = 100.0,
            currentRemainingAmount = 150.0,
            balanceAfter = 150.0,
            paymentMethod = "cash",
            note = "دفعة أولى من اشتراك الشهر",
            paidAt = "2026-12-10T18:30:00+02:00"
        )
        val output = ByteArrayOutputStream()

        PaymentReceiptPdfGenerator.writeTo(output, receipt)

        val bytes = output.toByteArray()
        assertTrue("PDF output should not be empty", bytes.size > 500)
        assertTrue(
            "PDF output must start with the PDF signature",
            String(bytes.copyOfRange(0, 4), Charsets.US_ASCII) == "%PDF"
        )
    }
}
