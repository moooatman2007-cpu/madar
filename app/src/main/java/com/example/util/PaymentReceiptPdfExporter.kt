package com.example.util

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.widget.Toast
import androidx.core.content.FileProvider
import com.example.core.model.PaymentReceipt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

data class PaymentReceiptPdfData(
    val studentName: String,
    val teacherName: String,
    val receipt: PaymentReceipt
)

object PaymentReceiptPdfExporter {
    private const val PAGE_WIDTH = 595
    private const val PAGE_HEIGHT = 842

    suspend fun create(context: Context, data: PaymentReceiptPdfData): File? =
        withContext(Dispatchers.IO) {
            val document = PdfDocument()
            try {
                val receipt = data.receipt
                val pageInfo = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, 1).create()
                val page = document.startPage(pageInfo)
                val canvas = page.canvas
                canvas.drawColor(Color.WHITE)

                val title = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.rgb(31, 78, 121)
                    textSize = 23f
                    typeface = android.graphics.Typeface.create(
                        android.graphics.Typeface.DEFAULT,
                        android.graphics.Typeface.BOLD
                    )
                    textAlign = Paint.Align.CENTER
                }
                val heading = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.rgb(40, 55, 71)
                    textSize = 15f
                    textAlign = Paint.Align.RIGHT
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                }
                val value = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.BLACK
                    textSize = 14f
                    textAlign = Paint.Align.LEFT
                }
                val muted = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.DKGRAY
                    textSize = 11f
                    textAlign = Paint.Align.CENTER
                }
                val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.LTGRAY
                    strokeWidth = 1.2f
                }

                canvas.drawText("إيصال تحصيل - منصة مدار", PAGE_WIDTH / 2f, 82f, title)
                canvas.drawText("رقم الإيصال: ${receipt.receiptNumber}", 535f, 135f, heading)
                canvas.drawText("اسم الطالب: ${data.studentName}", 535f, 175f, heading)
                canvas.drawText("اسم المدرس: ${data.teacherName.ifBlank { "مدرس مدار" }}", 535f, 205f, heading)
                canvas.drawText("الفترة: ${receipt.month}/${receipt.year}", 535f, 235f, heading)
                canvas.drawText("تاريخ التحصيل: ${receipt.paidAt}", 535f, 265f, heading)
                canvas.drawLine(55f, 290f, 540f, 290f, line)

                val method = when (receipt.paymentMethod) {
                    "cash" -> "نقدي"
                    "bank_transfer" -> "تحويل بنكي"
                    "mobile_wallet" -> "محفظة إلكترونية"
                    else -> "أخرى"
                }
                var y = 335f
                fun row(label: String, amountText: String) {
                    canvas.drawText(label, 535f, y, heading)
                    canvas.drawText(amountText, 70f, y, value)
                    y += 42f
                }
                row("قيمة الدفعة الحالية", money(receipt.transactionAmount) + " ج.م")
                row("إجمالي المستحق الشهري", money(receipt.dueAmount) + " ج.م")
                row("إجمالي المدفوع حتى هذا الإيصال", money(receipt.totalPaidToDate) + " ج.م")
                row("المتبقي بعد هذه الدفعة (وقت التحصيل)", money(receipt.balanceAfter) + " ج.م")
                row("المتبقي الحالي", money(receipt.currentRemainingAmount) + " ج.م")
                row("طريقة الدفع", method)

                if (!receipt.note.isNullOrBlank()) {
                    canvas.drawText("ملاحظة: ${receipt.note}", 535f, y + 10f, heading)
                }
                canvas.drawLine(55f, 720f, 540f, 720f, line)
                canvas.drawText("هذا الإيصال يثبت تسجيل عملية التحصيل الموضحة أعلاه.", PAGE_WIDTH / 2f, 752f, muted)
                canvas.drawText(
                    if (receipt.isPendingSync) "إيصال محفوظ محليًا - بانتظار المزامنة"
                    else "إيصال مؤكد من خادم مدار",
                    PAGE_WIDTH / 2f,
                    774f,
                    muted
                )
                document.finishPage(page)

                val safeId = receipt.transactionId.replace(Regex("[^a-zA-Z0-9_-]"), "")
                val file = File(context.cacheDir, "madar_receipt_$safeId.pdf")
                FileOutputStream(file).use { output ->
                    document.writeTo(output)
                    output.flush()
                }
                file
            } catch (_: Exception) {
                null
            } finally {
                runCatching { document.close() }
            }
        }

    fun share(context: Context, file: File) {
        try {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(sendIntent, "مشاركة إيصال التحصيل"))
        } catch (_: Exception) {
            Toast.makeText(context, "تعذر مشاركة الإيصال. حاول مرة أخرى.", Toast.LENGTH_LONG).show()
        }
    }

    private fun money(value: Double): String = String.format(Locale.US, "%.2f", value)
}
