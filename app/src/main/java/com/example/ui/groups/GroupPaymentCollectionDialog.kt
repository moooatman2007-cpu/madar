package com.example.ui.groups

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import com.example.core.model.Group
import com.example.core.model.PaymentCollectionRow
import com.example.core.model.Student
import com.example.data.repository.RepositoryProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.Locale

@Composable
fun GroupPaymentCollectionDialog(
    group: Group,
    initialReportMode: Boolean = false,
    onDismiss: () -> Unit,
    onSaved: (String) -> Unit
) {
    val studentRepository = RepositoryProvider.studentRepository
    val paymentRepository = RepositoryProvider.paymentRepository
    val scope = rememberCoroutineScope()
    val amountInputs = remember(group.id) { mutableStateMapOf<String, String>() }
    val selectedStudents = remember(group.id) { mutableStateMapOf<String, Boolean>() }
    var students by remember(group.id) { mutableStateOf<List<Student>>(emptyList()) }
    var rows by remember(group.id) { mutableStateOf<List<PaymentCollectionRow>>(emptyList()) }
    var month by remember { mutableStateOf(LocalDate.now().monthValue) }
    var year by remember { mutableStateOf(LocalDate.now().year) }
    var dueAmountInput by remember(group.id) { mutableStateOf("") }
    var paymentMethod by remember(group.id) { mutableStateOf("cash") }
    var isLoading by remember { mutableStateOf(true) }
    var isSaving by remember { mutableStateOf(false) }
    var isReportMode by remember { mutableStateOf(initialReportMode) }
    var error by remember { mutableStateOf<String?>(null) }

    suspend fun reload() {
        val activeStudents = studentRepository.getStudents().first()
            .filter { it.groupId == group.id && it.gradeId == group.gradeId && it.deletedAt == null }
            .sortedBy { it.fullName }
        val collectionRows = paymentRepository.getCollectionDetails(year, month)
            .filter { it.groupId == group.id }
            .associateBy { it.studentId }

        students = activeStudents
        rows = activeStudents.map { student ->
            collectionRows[student.studentId] ?: PaymentCollectionRow(
                teacherId = student.teacherId.orEmpty(),
                studentId = student.studentId,
                fullName = student.fullName,
                studentCode = student.studentCode,
                gradeId = student.gradeId,
                gradeName = "",
                groupId = group.id,
                groupName = group.name,
                year = year,
                month = month,
                dueAmount = 0.0,
                paidAmount = 0.0,
                remainingAmount = 0.0,
                paymentStatus = "UNPAID"
            )
        }
        rows.forEach { row ->
            selectedStudents[row.studentId] = false
            amountInputs[row.studentId] = money(row.remainingAmount)
        }
        val knownDues = rows.map { it.dueAmount }.filter { it > 0.0 }.distinct()
        if (dueAmountInput.isBlank() && knownDues.size == 1) {
            dueAmountInput = money(knownDues.single())
        }
    }

    LaunchedEffect(group.id, year, month) {
        isLoading = true
        error = null
        try {
            reload()
            if (students.size > 500) error = "المجموعة تضم أكثر من 500 طالب؛ قسّم المجموعة قبل التحصيل."
        } catch (exception: Exception) {
            error = exception.message ?: "تعذر تحميل طلاب المجموعة ومدفوعاتهم."
        } finally {
            isLoading = false
        }
    }

    val selectedCount = rows.count { selectedStudents[it.studentId] == true }
    val totalDue = rows.sumOf { it.dueAmount }
    val totalPaid = rows.sumOf { it.paidAmount }
    val totalRemaining = rows.sumOf { it.remainingAmount }
    val fullyPaidCount = rows.count { it.paymentStatus == "PAID" || (it.dueAmount > 0.0 && it.remainingAmount <= 0.001) }
    val partiallyPaidCount = rows.count { it.paymentStatus == "PARTIAL" || (it.paidAmount > 0.0 && it.remainingAmount > 0.001) }
    val unpaidCount = rows.count { it.dueAmount > 0.0 && it.paidAmount <= 0.0 }
    val overdueCount = rows.count { it.isOverdue }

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
                        onClick = { if (month == 1) { month = 12; year-- } else month--; error = null },
                        enabled = !isSaving
                    ) { Icon(Icons.Default.ArrowBack, contentDescription = "الشهر السابق") }
                    Text("${monthLabel(month)} $year", style = MaterialTheme.typography.titleSmall)
                    IconButton(
                        onClick = { if (month == 12) { month = 1; year++ } else month++; error = null },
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
                modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isLoading) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { CircularProgressIndicator() }
                } else if (isReportMode) {
                    Text("عدد الطلاب: ${rows.size}")
                    Text("إجمالي المستحق: ${money(totalDue)} ج.م")
                    Text("إجمالي المحصل: ${money(totalPaid)} ج.م")
                    Text("إجمالي المتبقي: ${money(totalRemaining)} ج.م")
                    Text("مسدد بالكامل: $fullyPaidCount • جزئي: $partiallyPaidCount")
                    Text("غير مسدد: $unpaidCount • متأخر: $overdueCount")
                    rows.forEach { row ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(row.fullName, fontWeight = FontWeight.Bold)
                                Text("المستحق ${money(row.dueAmount)} • المدفوع ${money(row.paidAmount)}")
                                Text(
                                    "المتبقي ${money(row.remainingAmount)} ج.م" + if (row.isOverdue) " • متأخر" else "",
                                    color = if (row.isOverdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                                )
                                if (row.hasLedgerMismatch || row.hasLegacyStatusMismatch) {
                                    Text("يوجد اختلاف بين سجل الدفعات والحالة القديمة؛ يلزم مراجعة.", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                } else {
                    Text("قيمة الاشتراك الشهري تطبق على جميع طلاب المجموعة. بعد حفظها، حدد الطلاب الذين دفعوا فقط.")
                    OutlinedTextField(
                        value = dueAmountInput,
                        onValueChange = { dueAmountInput = it; error = null },
                        label = { Text("المستحق الشهري لكل طالب") },
                        suffix = { Text("ج.م") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "طلاب المجموعة: ${rows.size} • المحدد للتحصيل: $selectedCount",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text("طريقة الدفع للدفعات المحددة", style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("cash" to "نقدي", "bank_transfer" to "تحويل", "mobile_wallet" to "محفظة", "other" to "أخرى")
                            .forEach { (value, label) ->
                                TextButton(
                                    onClick = { paymentMethod = value },
                                    colors = ButtonDefaults.textButtonColors(
                                        contentColor = if (paymentMethod == value) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                ) { Text(if (paymentMethod == value) "✓ $label" else label) }
                            }
                    }
                    rows.forEach { row ->
                        val due = parseMoney(dueAmountInput) ?: row.dueAmount
                        val alreadyPaid = row.paidAmount
                        val remaining = (due - alreadyPaid).coerceAtLeast(0.0)
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(
                                        checked = selectedStudents[row.studentId] == true,
                                        onCheckedChange = { selectedStudents[row.studentId] = it },
                                        enabled = remaining > 0.001
                                    )
                                    Column(Modifier.weight(1f)) {
                                        Text(row.fullName, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            "مدفوع سابقًا: ${money(alreadyPaid)} • متبقي: ${money(remaining)} ج.م",
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                                if (selectedStudents[row.studentId] == true) {
                                    OutlinedTextField(
                                        value = amountInputs[row.studentId].orEmpty(),
                                        onValueChange = { amountInputs[row.studentId] = it; error = null },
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
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            if (!isReportMode) {
                Button(
                    enabled = !isLoading && !isSaving && students.isNotEmpty() && students.size <= 500,
                    onClick = {
                        val due = parseMoney(dueAmountInput)
                        if (due == null || due <= 0.0) {
                            error = "أدخل قيمة اشتراك صحيحة أكبر من صفر."
                            return@Button
                        }
                        val selectedRows = rows.filter { selectedStudents[it.studentId] == true }.map { row ->
                            val remaining = (due - row.paidAmount).coerceAtLeast(0.0)
                            val requested = parseMoney(amountInputs[row.studentId].orEmpty())
                            if (requested == null || requested <= 0.0 || requested > remaining + 0.001) {
                                error = "راجع مبلغ التحصيل للطالب ${row.fullName}؛ لا يمكن أن يتجاوز المتبقي."
                                return@Button
                            }
                            row.copy(dueAmount = due, remainingAmount = requested)
                        }

                        isSaving = true
                        error = null
                        scope.launch {
                            try {
                                val duesResult = paymentRepository.setGroupMonthlyDues(
                                    groupId = group.id,
                                    groupName = group.name,
                                    gradeName = "",
                                    students = students,
                                    year = year,
                                    month = month,
                                    dueAmount = due
                                )
                                if (duesResult.isFailure) {
                                    error = duesResult.exceptionOrNull()?.message ?: "تعذر حفظ مستحقات المجموعة."
                                    return@launch
                                }
                                if (selectedRows.isEmpty()) {
                                    onSaved("تم حفظ المستحقات لـ ${students.size} طالبًا.")
                                    reload()
                                    return@launch
                                }
                                val result = paymentRepository.recordGroupPayments(
                                    groupId = group.id,
                                    year = year,
                                    month = month,
                                    selectedRows = selectedRows,
                                    paymentMethod = paymentMethod
                                )
                                if (result.isFailure) {
                                    error = result.exceptionOrNull()?.message ?: "تعذر تسجيل التحصيل الجماعي."
                                    reload()
                                    return@launch
                                }
                                val receipts = result.getOrThrow()
                                val total = receipts.sumOf { it.transactionAmount }
                                onSaved(
                                    if (receipts.any { it.isPendingSync }) {
                                        "تم حفظ ${receipts.size} دفعة محليًا بإجمالي ${money(total)} ج.م، وستتم المزامنة تلقائيًا."
                                    } else {
                                        "تم تسجيل ${receipts.size} دفعة بإجمالي ${money(total)} ج.م."
                                    }
                                )
                                reload()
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
