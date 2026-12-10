package com.example.ui.groups

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import com.example.core.model.BatchPaymentItem
import com.example.core.model.Group
import com.example.core.model.MonthlyPaymentDueItem
import com.example.data.repository.RepositoryProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.Locale

private data class GroupPaymentStudentRow(
    val id: String,
    val name: String,
    val due: Double,
    val paid: Double
)

@Composable
fun GroupPaymentCollectionDialog(
    group: Group,
    initialReportMode: Boolean = false,
    onDismiss: () -> Unit,
    onSaved: (String) -> Unit
) {
    val studentRepository = RepositoryProvider.studentRepository
    val paymentRepository = RepositoryProvider.paymentRepository
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val dueInputs = remember(group.id) { mutableStateMapOf<String, String>() }
    val amountInputs = remember(group.id) { mutableStateMapOf<String, String>() }
    val selectedStudents = remember(group.id) { mutableStateMapOf<String, Boolean>() }
    var rows by remember(group.id) { mutableStateOf<List<GroupPaymentStudentRow>>(emptyList()) }
    var month by remember { mutableStateOf(LocalDate.now().monthValue) }
    var year by remember { mutableStateOf(LocalDate.now().year) }
    var isLoading by remember { mutableStateOf(true) }
    var isSaving by remember { mutableStateOf(false) }
    var isReportMode by remember { mutableStateOf(initialReportMode) }
    var paymentMethod by remember { mutableStateOf("cash") }
    var error by remember { mutableStateOf<String?>(null) }
    var reportDetails by remember { mutableStateOf<List<com.example.core.model.PaymentCollectionDetail>>(emptyList()) }
    var reportSummary by remember { mutableStateOf<List<com.example.core.model.PaymentCollectionSummary>>(emptyList()) }

    LaunchedEffect(group.id, year, month) {
        isLoading = true
        error = null
        try {
            val students = studentRepository.getStudents().first()
                .filter { it.groupId == group.id && it.gradeId == group.gradeId && it.deletedAt == null }
                .sortedBy { it.fullName }
            val payments = paymentRepository.getMonthlyPaymentsList(year, month).associateBy { it.studentId }
            rows = students.map { student ->
                val payment = payments[student.studentId]
                val due = payment?.amount ?: 0.0
                val paid = payment?.paidAmount ?: 0.0
                if (!dueInputs.containsKey(student.studentId)) {
                    dueInputs[student.studentId] = if (due > 0.0) money(due) else ""
                } else if (due > 0.0) {
                    dueInputs[student.studentId] = money(due)
                }
                amountInputs[student.studentId] = money((due - paid).coerceAtLeast(0.0))
                selectedStudents[student.studentId] = false
                GroupPaymentStudentRow(student.studentId, student.fullName, due, paid)
            }
            if (students.size > 500) {
                error = "المجموعة تضم أكثر من 500 طالب؛ قسّم التحصيل إلى مجموعات أصغر."
            }
        } catch (exception: Exception) {
            error = exception.message ?: "تعذر تحميل طلاب المجموعة والمدفوعات."
        } finally {
            isLoading = false
        }
    }

    LaunchedEffect(isReportMode, group.id, year, month) {
        if (isReportMode) {
            reportSummary = paymentRepository.getPaymentCollectionSummary(year, month, group.id)
            reportDetails = paymentRepository.getPaymentCollectionDetails(year, month, group.id)
        }
    }

    val selectedCount = rows.count { selectedStudents[it.id] == true }

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    if (isReportMode) "تقرير تحصيل المجموعة" else "تحصيل مجموعة: ${group.name}",
                    fontWeight = FontWeight.Bold
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            if (month == 1) { month = 12; year-- } else month--
                        },
                        enabled = !isSaving
                    ) { Icon(Icons.Default.ArrowBack, contentDescription = "الشهر السابق") }
                    Text("${monthLabel(month)} $year", style = MaterialTheme.typography.titleSmall)
                    IconButton(
                        onClick = {
                            if (month == 12) { month = 1; year++ } else month++
                        },
                        enabled = !isSaving
                    ) { Icon(Icons.Default.ArrowForward, contentDescription = "الشهر التالي") }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { isReportMode = !isReportMode }) {
                        Text(if (isReportMode) "التحصيل" else "التقرير")
                    }
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 470.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isLoading) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        CircularProgressIndicator()
                    }
                } else if (isReportMode) {
                    val summary = reportSummary.firstOrNull()
                    if (summary == null) {
                        Text("لا توجد مستحقات مسجلة لهذه المجموعة في الشهر المحدد.")
                    } else {
                        Text("عدد الطلاب: ${summary.studentsCount}")
                        Text("إجمالي المستحق: ${money(summary.totalDue)} ج.م")
                        Text("إجمالي المحصل: ${money(summary.totalPaid)} ج.م")
                        Text("إجمالي المتبقي: ${money(summary.totalRemaining)} ج.م")
                        Text("مسدد بالكامل: ${summary.fullyPaidCount}   جزئي: ${summary.partiallyPaidCount}")
                        Text("غير مسدد: ${summary.unpaidCount}   متأخر: ${summary.overdueCount}")
                    }
                    reportDetails.forEach { detail ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Column(Modifier.padding(10.dp)) {
                                Text(detail.fullName, fontWeight = FontWeight.Bold)
                                Text("المستحق ${money(detail.dueAmount)} | المدفوع ${money(detail.paidAmount)}")
                                Text(
                                    "المتبقي ${money(detail.remainingAmount)} ج.م" +
                                        if (detail.isOverdue) " • متأخر" else "",
                                    color = if (detail.isOverdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                                )
                                if (detail.hasLedgerMismatch || detail.hasLegacyStatusMismatch) {
                                    Text(
                                        "يحتاج هذا السجل إلى مراجعة تاريخية.",
                                        color = MaterialTheme.colorScheme.error,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Text("أدخل المستحق الشهري لكل طالب. حدّد فقط الطلاب الذين دفعوا الآن.")
                    Text(
                        "طلاب المجموعة: ${rows.size} • المحدد للتحصيل: $selectedCount",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text("طريقة الدفع للدفعات المحددة", style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("cash" to "نقدي", "bank_transfer" to "تحويل", "mobile_wallet" to "محفظة").forEach { (value, label) ->
                            TextButton(
                                onClick = { paymentMethod = value },
                                colors = ButtonDefaults.textButtonColors(
                                    contentColor = if (paymentMethod == value) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            ) { Text(if (paymentMethod == value) "✓ $label" else label) }
                        }
                    }
                    rows.forEach { student ->
                        val dueText = dueInputs[student.id].orEmpty()
                        val due = parseMoney(dueText)
                        val paid = student.paid
                        val remaining = ((due ?: student.due) - paid).coerceAtLeast(0.0)
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(
                                        checked = selectedStudents[student.id] == true,
                                        onCheckedChange = { selectedStudents[student.id] = it },
                                        enabled = remaining > 0.0001
                                    )
                                    Column(Modifier.weight(1f)) {
                                        Text(student.name, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            "مدفوع سابقًا: ${money(paid)} • متبقي: ${money(remaining)} ج.م",
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                                OutlinedTextField(
                                    value = dueText,
                                    onValueChange = {
                                        dueInputs[student.id] = it
                                        val newDue = parseMoney(it)
                                        if (selectedStudents[student.id] == true && newDue != null) {
                                            amountInputs[student.id] = money((newDue - student.paid).coerceAtLeast(0.0))
                                        }
                                        error = null
                                    },
                                    label = { Text("المستحق الشهري") },
                                    suffix = { Text("ج.م") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                if (selectedStudents[student.id] == true) {
                                    OutlinedTextField(
                                        value = amountInputs[student.id].orEmpty(),
                                        onValueChange = { amountInputs[student.id] = it; error = null },
                                        label = { Text("المبلغ المحصل الآن") },
                                        suffix = { Text("ج.م") },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }
                }
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            if (!isReportMode) {
                Button(
                    enabled = !isLoading && !isSaving && rows.isNotEmpty() && rows.size <= 500,
                    onClick = {
                        val dues = rows.map { student ->
                            val due = parseMoney(dueInputs[student.id].orEmpty())
                            if (due == null || due <= 0.0) {
                                error = "أدخل قيمة مستحق صحيحة لكل طالب قبل الحفظ."
                                return@Button
                            }
                            MonthlyPaymentDueItem(student.id, due)
                        }
                        val selected = rows.filter { selectedStudents[it.id] == true }.map { student ->
                            val due = parseMoney(dueInputs[student.id].orEmpty()) ?: 0.0
                            val amount = parseMoney(amountInputs[student.id].orEmpty()) ?: 0.0
                            if (amount <= 0.0 || amount > (due - student.paid).coerceAtLeast(0.0) + 0.0001) {
                                error = "راجع مبلغ التحصيل للطالب ${student.name}؛ يجب ألا يتجاوز المتبقي."
                                return@Button
                            }
                            BatchPaymentItem(student.id, due, amount, paymentMethod)
                        }
                        isSaving = true
                        error = null
                        scope.launch {
                            try {
                                val dueResult = paymentRepository.setMonthlyPaymentDues(group.id, year, month, dues)
                                if (dueResult.isFailure) {
                                    error = dueResult.exceptionOrNull()?.message ?: "تعذر حفظ المستحقات."
                                    return@launch
                                }
                                if (selected.isEmpty()) {
                                    onSaved("تم حفظ مستحقات ${dues.size} طالبًا دون تسجيل دفعات.")
                                    onDismiss()
                                    return@launch
                                }
                                val result = paymentRepository.recordBatchPayments(group.id, year, month, selected)
                                if (result.isFailure) {
                                    error = result.exceptionOrNull()?.message ?: "تعذر تسجيل التحصيل الجماعي."
                                    return@launch
                                }
                                val batch = result.getOrThrow()
                                onSaved(
                                    if (batch.queuedOffline) {
                                        "تم حفظ ${batch.transactionCount} دفعة محليًا، وستتم مزامنتها عند عودة الإنترنت."
                                    } else {
                                        "تم تسجيل ${batch.transactionCount} دفعة بإجمالي ${money(batch.totalCollected)} ج.م."
                                    }
                                )
                                onDismiss()
                            } finally {
                                isSaving = false
                            }
                        }
                    }
                ) {
                    if (isSaving) CircularProgressIndicator(Modifier.width(18.dp).height(18.dp))
                    else {
                        Icon(Icons.Default.Payments, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (selectedCount > 0) "حفظ المستحقات وتحصيل المحددين" else "حفظ المستحقات")
                    }
                }
            } else {
                TextButton(onClick = { isReportMode = false }) { Text("رجوع للتحصيل") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSaving) { Text("إغلاق") }
        }
    )
}

private fun parseMoney(value: String): Double? =
    value.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }

private fun money(value: Double): String = String.format(Locale.US, "%.2f", value)

private fun monthLabel(month: Int): String = listOf(
    "يناير", "فبراير", "مارس", "أبريل", "مايو", "يونيو",
    "يوليو", "أغسطس", "سبتمبر", "أكتوبر", "نوفمبر", "ديسمبر"
).getOrElse(month - 1) { "الشهر" }
