package com.example.ui.student_detail.tabs

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.core.model.LessonPayment
import com.example.core.model.LessonPaymentTransaction
import com.example.core.model.PaymentReceipt
import com.example.core.model.Student
import com.example.ui.theme.DangerRed
import com.example.ui.theme.Dimens
import com.example.ui.theme.EmeraldGreen
import java.util.Locale

@Composable
fun PaymentsTab(
    student: Student,
    monthNameAr: String,
    monthlyPayment: LessonPayment?,
    paymentTransactions: List<LessonPaymentTransaction>,
    paymentReceipts: List<PaymentReceipt>,
    isToggling: Boolean,
    onNavigateMonth: (Int) -> Unit,
    onRecordPayment: (Double, Double, String, String?) -> Unit,
    onShareReceipt: (LessonPaymentTransaction, PaymentReceipt?) -> Unit,
    modifier: Modifier = Modifier
) {
    val dueAmount = monthlyPayment?.amount ?: 0.0
    val paidAmount = monthlyPayment?.paidAmount ?: 0.0
    val remainingAmount = (dueAmount - paidAmount).coerceAtLeast(0.0)
    val isPaid = dueAmount > 0.0 && remainingAmount <= 0.0001
    val isPartial = paidAmount > 0.0001 && remainingAmount > 0.0001
    var showDialog by remember { mutableStateOf(false) }
    var dueInput by remember(monthlyPayment?.amount) {
        mutableStateOf(if (dueAmount > 0.0) money(dueAmount) else "")
    }
    var amountInput by remember(monthlyPayment?.paidAmount, monthlyPayment?.amount) {
        mutableStateOf(if (remainingAmount > 0.0) money(remainingAmount) else "")
    }
    var noteInput by remember { mutableStateOf("") }
    var method by remember { mutableStateOf("cash") }
    var validationError by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Dimens.Spacing20)
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(Dimens.Radius20),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Dimens.Spacing16, vertical = Dimens.Spacing12),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { onNavigateMonth(1) },
                    modifier = Modifier.testTag("payments_next_month")
                ) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "الشهر التالي")
                }
                Text(
                    text = monthNameAr,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                )
                IconButton(
                    onClick = { onNavigateMonth(-1) },
                    modifier = Modifier.testTag("payments_prev_month")
                ) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "الشهر السابق")
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(Dimens.Radius24),
            colors = CardDefaults.cardColors(
                containerColor = when {
                    isPaid -> Color(0xFFE8F5EE)
                    isPartial -> Color(0xFFFFF4DE)
                    else -> Color(0xFFFCEBEC)
                }
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(Dimens.Spacing20),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(58.dp)
                        .clip(CircleShape)
                        .background(if (isPaid) EmeraldGreen else if (isPartial) Color(0xFFB7791F) else DangerRed)
                ) {
                    Icon(
                        imageVector = if (isPaid) Icons.Default.CheckCircle else Icons.Default.Payments,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(30.dp)
                    )
                }
                Spacer(Modifier.height(Dimens.Spacing12))
                Text(
                    text = when {
                        isPaid -> "تم سداد الاشتراك بالكامل"
                        isPartial -> "تم تحصيل جزء من الاشتراك"
                        else -> "لم يتم تحصيل الاشتراك"
                    },
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = when {
                        isPaid -> Color(0xFF047857)
                        isPartial -> Color(0xFF8A5A0A)
                        else -> DangerRed
                    },
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("payment_status_text")
                )
                Spacer(Modifier.height(Dimens.Spacing4))
                Text("الطالب: ${student.fullName}", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(Dimens.Spacing16))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MoneyMetric("المستحق", dueAmount, Modifier.weight(1f))
                    MoneyMetric("المدفوع", paidAmount, Modifier.weight(1f))
                    MoneyMetric("المتبقي", remainingAmount, Modifier.weight(1f))
                }
                Spacer(Modifier.height(Dimens.Spacing16))
                Button(
                    onClick = {
                        dueInput = if (dueAmount > 0.0) money(dueAmount) else ""
                        amountInput = if (remainingAmount > 0.0) money(remainingAmount) else ""
                        validationError = null
                        showDialog = true
                    },
                    enabled = !isToggling && remainingAmount > 0.0001,
                    shape = RoundedCornerShape(Dimens.Radius16),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("record_partial_payment_button")
                ) {
                    if (isToggling) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            color = Color.White,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(Icons.Default.Payments, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (paidAmount > 0.0) "تسجيل دفعة جديدة" else "تسجيل أول دفعة",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                if (dueAmount <= 0.0) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "أدخل قيمة الاشتراك عند تسجيل أول دفعة.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(Dimens.Radius20),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(Dimens.Spacing16),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.History, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text("سجل الدفعات والإيصالات", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    Text(paymentTransactions.size.toString(), style = MaterialTheme.typography.labelLarge)
                }
                if (paymentTransactions.isEmpty()) {
                    Text(
                        "لا توجد دفعات مسجلة لهذا الشهر حتى الآن.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium
                    )
                } else {
                    paymentTransactions.sortedByDescending { it.createdAt }.forEach { transaction ->
                        PaymentReceiptRow(
                            transaction = transaction,
                            receipt = paymentReceipts.firstOrNull { it.transactionId == transaction.transactionId },
                            onShareReceipt = onShareReceipt
                        )
                    }
                }
            }
        }
    }

    if (showDialog) {
        AlertDialog(
            onDismissRequest = { if (!isToggling) showDialog = false },
            title = { Text("تسجيل دفعة للطالب") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = dueInput,
                        onValueChange = { dueInput = it; validationError = null },
                        label = { Text("قيمة الاشتراك الشهرية") },
                        suffix = { Text("ج.م") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = amountInput,
                        onValueChange = { amountInput = it; validationError = null },
                        label = { Text("المبلغ المحصل الآن") },
                        suffix = { Text("ج.م") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("طريقة الدفع", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("cash" to "نقدي", "bank_transfer" to "تحويل", "mobile_wallet" to "محفظة", "other" to "أخرى")
                            .forEach { (value, label) ->
                                TextButton(
                                    onClick = { method = value },
                                    colors = ButtonDefaults.textButtonColors(
                                        contentColor = if (method == value) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                ) {
                                    Text(if (method == value) "✓ $label" else label)
                                }
                            }
                    }
                    OutlinedTextField(
                        value = noteInput,
                        onValueChange = { noteInput = it },
                        label = { Text("ملاحظة (اختياري)") },
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 2
                    )
                    validationError?.let {
                        Text(it, color = DangerRed, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !isToggling,
                    onClick = {
                        val due = dueInput.trim().replace(',', '.').toDoubleOrNull()
                        val amount = amountInput.trim().replace(',', '.').toDoubleOrNull()
                        when {
                            due == null || due <= 0.0 -> validationError = "أدخل قيمة اشتراك صحيحة."
                            amount == null || amount <= 0.0 -> validationError = "أدخل مبلغًا محصلًا أكبر من صفر."
                            amount > (due - paidAmount).coerceAtLeast(0.0) + 0.0001 ->
                                validationError = "المبلغ أكبر من المتبقي على الطالب."
                            else -> {
                                onRecordPayment(due, amount, method, noteInput.trim().ifBlank { null })
                                showDialog = false
                                noteInput = ""
                            }
                        }
                    }
                ) { Text("حفظ الدفعة") }
            },
            dismissButton = {
                TextButton(onClick = { showDialog = false }, enabled = !isToggling) {
                    Text("إلغاء")
                }
            }
        )
    }
}

@Composable
private fun MoneyMetric(label: String, amount: Double, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.75f))
            .padding(vertical = 10.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(money(amount), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Text("ج.م", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun PaymentReceiptRow(
    transaction: LessonPaymentTransaction,
    receipt: PaymentReceipt?,
    onShareReceipt: (LessonPaymentTransaction, PaymentReceipt?) -> Unit
) {
    val method = when (transaction.paymentMethod) {
        "cash" -> "نقدي"
        "bank_transfer" -> "تحويل بنكي"
        "mobile_wallet" -> "محفظة إلكترونية"
        else -> "أخرى"
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("دفعة بقيمة ${money(transaction.amount)} ج.م", fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Text(method, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                IconButton(onClick = { onShareReceipt(transaction, receipt) }) {
                    Icon(Icons.Default.Share, contentDescription = "مشاركة إيصال التحصيل")
                }
            }
            Text("التاريخ: ${transaction.paidAt}", style = MaterialTheme.typography.bodySmall)
            if (!transaction.note.isNullOrBlank()) {
                Text("ملاحظة: ${transaction.note}", style = MaterialTheme.typography.bodySmall)
            }
            Text(
                "رقم الإيصال: ${receipt?.receiptNumber ?: transaction.transactionId.take(8).uppercase(Locale.ROOT)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun money(value: Double): String = String.format(Locale.US, "%.2f", value)
