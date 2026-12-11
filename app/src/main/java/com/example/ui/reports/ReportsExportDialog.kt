package com.example.ui.reports

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.weight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.reports.ReportsUiState
import com.example.util.ReportExportKind

private data class ReportExportChoice(
    val kind: ReportExportKind,
    val title: String,
    val description: String,
    val enabled: Boolean = true
)

@Composable
fun ReportsExportDialog(
    state: ReportsUiState,
    isExporting: Boolean,
    onDismiss: () -> Unit,
    onExport: (ReportExportKind, Boolean) -> Unit
) {
    val selectedStudent = state.students.any { it.studentId == state.selectedStudentId }
    val selectedGroup = state.groups.any { it.id == state.selectedGroupId }
    val selectedGrade = state.grades.any { it.id == state.selectedGradeId }

    val choices = listOf(
        ReportExportChoice(
            ReportExportKind.ALL_STUDENTS_MONTHLY_PDF,
            "تقارير PDF الشهرية لكل الطلاب",
            "ملف ZIP يحتوي تقرير PDF مستقلًا لكل طالب نشط."
        ),
        ReportExportChoice(
            ReportExportKind.SELECTED_STUDENT_MONTHLY_PDF,
            "التقرير الشهري للطالب المحدد",
            "PDF يشمل الحضور والتسميع والامتحانات والواجبات والتحصيل.",
            selectedStudent
        ),
        ReportExportChoice(
            ReportExportKind.GROUP_WORKBOOK,
            "Excel للمجموعة المحددة",
            "ملخص الطلاب والتحصيل وتفاصيل الحضور للمجموعة.",
            selectedGroup
        ),
        ReportExportChoice(
            ReportExportKind.GRADE_WORKBOOK,
            "Excel شامل للصف المحدد",
            "بيانات الطلاب والمجموعات والحضور والدرجات والتحصيل.",
            selectedGrade
        ),
        ReportExportChoice(
            ReportExportKind.MONTH_COMPARISON,
            "مقارنة الشهر بالشهر السابق",
            "مقارنة الحضور والغياب والتسميع والامتحانات والواجبات والتحصيل."
        ),
        ReportExportChoice(
            ReportExportKind.PERFORMANCE_AND_ABSENCE,
            "أفضل الطلاب والأكثر غيابًا",
            "ترتيب الأداء وقائمة الطلاب حسب عدد أيام الغياب."
        ),
        ReportExportChoice(
            ReportExportKind.FEE_COLLECTION,
            "كشف تحصيل الرسوم",
            "المستحق والمحصل والمتبقي وحالة السداد لكل طالب."
        ),
        ReportExportChoice(
            ReportExportKind.TEACHER_SUMMARY,
            "التقرير الشهري الشامل للمدرس",
            "عدد الحصص والطلاب والصفوف والمجموعات والحضور والتحصيل."
        )
    )

    AlertDialog(
        onDismissRequest = { if (!isExporting) onDismiss() },
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("تصدير وحفظ التقارير", fontWeight = FontWeight.Bold)
                Text(
                    "الشهر المحدد: ${state.selectedDate.monthValue}/${state.selectedDate.year}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 560.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "اختر التقرير، ثم احفظه على الجهاز أو شاركه من خلال التطبيقات المتاحة.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                choices.forEach { choice ->
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Text(choice.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(
                                choice.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedButton(
                                    onClick = { onExport(choice.kind, true) },
                                    enabled = choice.enabled && !isExporting,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("حفظ")
                                }
                                Button(
                                    onClick = { onExport(choice.kind, false) },
                                    enabled = choice.enabled && !isExporting,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("مشاركة")
                                }
                            }
                            if (!choice.enabled) {
                                Text(
                                    when (choice.kind) {
                                        ReportExportKind.SELECTED_STUDENT_MONTHLY_PDF -> "اختر طالبًا من تبويب الطلاب أولًا."
                                        ReportExportKind.GROUP_WORKBOOK -> "اختر مجموعة أولًا."
                                        ReportExportKind.GRADE_WORKBOOK -> "اختر صفًا أولًا."
                                        else -> ""
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
                if (isExporting) {
                    Spacer(Modifier.height(2.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator()
                        Text("جارٍ تجهيز التقرير...", modifier = Modifier.padding(start = 10.dp))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, enabled = !isExporting) {
                Text("إغلاق")
            }
        }
    )
}
