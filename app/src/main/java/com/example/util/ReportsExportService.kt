package com.example.util

import android.content.Context
import com.example.core.model.Attendance
import com.example.core.model.AttendanceStatus
import com.example.core.model.Exam
import com.example.core.model.Grade
import com.example.core.model.Group
import com.example.core.model.Homework
import com.example.core.model.HomeworkStatus
import com.example.core.model.PaymentCollectionRow
import com.example.core.model.Recitation
import com.example.core.model.Student
import com.example.core.model.Teacher
import com.example.data.repository.RepositoryProvider
import com.example.ui.reports.ReportsUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

enum class ReportExportKind {
    ALL_STUDENTS_MONTHLY_PDF,
    SELECTED_STUDENT_MONTHLY_PDF,
    GROUP_WORKBOOK,
    GRADE_WORKBOOK,
    MONTH_COMPARISON,
    PERFORMANCE_AND_ABSENCE,
    FEE_COLLECTION,
    TEACHER_SUMMARY
}

data class ReportExportArtifact(
    val file: File,
    val mimeType: String,
    val title: String
)

object ReportsExportService {
    const val PDF_MIME = "application/pdf"
    const val XLSX_MIME = ExcelWorkbookExporter.MIME_TYPE
    const val ZIP_MIME = "application/zip"

    private data class Snapshot(
        val students: List<Student>,
        val grades: List<Grade>,
        val groups: List<Group>,
        val attendance: List<Attendance>,
        val recitations: List<Recitation>,
        val exams: List<Exam>,
        val homework: List<Homework>,
        val teacher: Teacher?,
        val payments: List<PaymentCollectionRow>
    )

    private data class StudentMonthMetrics(
        val student: Student,
        val totalSessions: Int,
        val present: Int,
        val absent: Int,
        val late: Int,
        val excused: Int,
        val attendancePercent: Double?,
        val recitationPercent: Double?,
        val recitationTotal: Int,
        val examPercent: Double?,
        val examTotal: Int,
        val homeworkPercent: Double?,
        val homeworkCompleted: Int,
        val homeworkTotal: Int,
        val dueAmount: Double,
        val paidAmount: Double,
        val remainingAmount: Double
    ) {
        val overallPercent: Double?
            get() = listOfNotNull(attendancePercent, recitationPercent, examPercent, homeworkPercent)
                .takeIf { it.isNotEmpty() }?.average()
    }

    suspend fun generate(
        context: Context,
        kind: ReportExportKind,
        state: ReportsUiState
    ): ReportExportArtifact {
        val month = YearMonth.of(state.selectedDate.year, state.selectedDate.monthValue)
        val snapshot = loadSnapshot(state, month)
        return when (kind) {
            ReportExportKind.ALL_STUDENTS_MONTHLY_PDF -> createAllStudentsPdfZip(context, snapshot, month)
            ReportExportKind.SELECTED_STUDENT_MONTHLY_PDF -> {
                val student = snapshot.students.firstOrNull { it.studentId == state.selectedStudentId }
                    ?: throw IllegalStateException("اختر طالبًا من تبويب الطلاب أولًا.")
                val file = createStudentPdf(context, snapshot, student, month)
                ReportExportArtifact(file, PDF_MIME, "التقرير الشهري - ${student.fullName}")
            }
            ReportExportKind.GROUP_WORKBOOK -> {
                val group = snapshot.groups.firstOrNull { it.id == state.selectedGroupId }
                    ?: throw IllegalStateException("اختر مجموعة أولًا.")
                val scoped = snapshot.students.filter { it.groupId == group.id }
                val sheets = studentWorkbookSheets(snapshot, scoped, month, includeGroupColumn = false) +
                    attendanceDetailSheet(snapshot, scoped, month) +
                    assessmentDetailsSheet(snapshot, scoped, month)
                workbook(context, "group_report_${month}_${safeName(group.name)}", "تقرير مجموعة ${group.name}", sheets)
            }
            ReportExportKind.GRADE_WORKBOOK -> {
                val grade = snapshot.grades.firstOrNull { it.id == state.selectedGradeId }
                    ?: throw IllegalStateException("اختر صفًا أولًا.")
                val scoped = snapshot.students.filter { it.gradeId == grade.id }
                val sheets = studentWorkbookSheets(snapshot, scoped, month, includeGroupColumn = true) +
                    attendanceDetailSheet(snapshot, scoped, month) +
                    assessmentDetailsSheet(snapshot, scoped, month)
                workbook(context, "grade_report_${month}_${safeName(grade.name)}", "التقرير الشامل - ${grade.name}", sheets)
            }
            ReportExportKind.MONTH_COMPARISON -> createMonthComparison(context, snapshot, month)
            ReportExportKind.PERFORMANCE_AND_ABSENCE -> createPerformanceWorkbook(context, snapshot, state, month)
            ReportExportKind.FEE_COLLECTION -> createFeesWorkbook(context, snapshot, state, month)
            ReportExportKind.TEACHER_SUMMARY -> createTeacherWorkbook(context, snapshot, month)
        }
    }

    private suspend fun loadSnapshot(state: ReportsUiState, month: YearMonth): Snapshot {
        val repo = RepositoryProvider
        val students = repo.studentRepository.getStudents().first().filter { it.deletedAt == null }
        val grades = repo.gradeRepository.getGrades().first().ifEmpty { state.grades }
        val attendance = repo.attendanceRepository.getAllAttendanceForTeacher().first()
        val recitations = repo.recitationRepository.getAllRecitationsForTeacher().first()
        val exams = repo.examRepository.getAllExamsForTeacher().first()
        val homework = repo.homeworkRepository.getHomeworkForTeacher().first()
        val groups = state.groups
        val teacher = runCatching { repo.teacherRepository.fetchCurrentTeacher() }.getOrNull()
        val payments = loadPaymentRows(month, students, grades, groups)
        return Snapshot(students, grades, groups, attendance, recitations, exams, homework, teacher, payments)
    }

    private suspend fun loadPaymentRows(
        month: YearMonth,
        students: List<Student>,
        grades: List<Grade>,
        groups: List<Group>
    ): List<PaymentCollectionRow> {
        val repository = RepositoryProvider.paymentRepository
        val collectionRows = runCatching {
            repository.getCollectionDetails(month.year, month.monthValue)
        }.getOrDefault(emptyList())
        if (collectionRows.isNotEmpty()) return collectionRows

        val studentById = students.associateBy { it.studentId }
        val gradeById = grades.associateBy { it.id }
        val groupById = groups.associateBy { it.id }
        val legacyPayments = runCatching {
            repository.getMonthlyPaymentsList(month.year, month.monthValue)
        }.getOrDefault(emptyList())
        return legacyPayments.mapNotNull { payment ->
            val student = studentById[payment.studentId] ?: return@mapNotNull null
            val group = student.groupId?.let(groupById::get)
            PaymentCollectionRow(
                teacherId = payment.teacherId,
                studentId = student.studentId,
                fullName = student.fullName,
                studentCode = student.studentCode,
                gradeId = student.gradeId,
                gradeName = gradeById[student.gradeId]?.name.orEmpty(),
                groupId = student.groupId,
                groupName = group?.name,
                year = payment.year,
                month = payment.month,
                dueAmount = payment.amount,
                paidAmount = payment.paidAmount,
                remainingAmount = payment.remainingAmount,
                paymentStatus = payment.paymentStatus
            )
        }
    }

    private suspend fun loadPaymentRowsForMonth(month: YearMonth, snapshot: Snapshot): List<PaymentCollectionRow> =
        loadPaymentRows(month, snapshot.students, snapshot.grades, snapshot.groups)

    private fun inMonth(date: String, month: YearMonth): Boolean =
        runCatching { YearMonth.parse(date.take(7)) == month }.getOrDefault(false)

    private fun calculateMetrics(
        snapshot: Snapshot,
        student: Student,
        month: YearMonth,
        paymentRows: List<PaymentCollectionRow>
    ): StudentMonthMetrics {
        val attendance = snapshot.attendance.filter { it.studentId == student.studentId && inMonth(it.date, month) }
        val present = attendance.count { it.status == AttendanceStatus.PRESENT || it.status == AttendanceStatus.LATE }
        val absent = attendance.count { it.status == AttendanceStatus.ABSENT }
        val late = attendance.count { it.status == AttendanceStatus.LATE }
        val excused = attendance.count { it.status == AttendanceStatus.EXCUSED }
        val recs = snapshot.recitations.filter { it.studentId == student.studentId && inMonth(it.date, month) && it.maxScore > 0.0 }
        val exams = snapshot.exams.filter { it.studentId == student.studentId && inMonth(it.date, month) && it.maxScore > 0.0 }
        val homework = snapshot.homework.filter { it.studentId == student.studentId && inMonth(it.date, month) }
        val payment = paymentRows.lastOrNull { it.studentId == student.studentId }
        val due = payment?.dueAmount ?: 0.0
        val paid = payment?.paidAmount ?: 0.0
        return StudentMonthMetrics(
            student = student,
            totalSessions = attendance.size,
            present = present,
            absent = absent,
            late = late,
            excused = excused,
            attendancePercent = attendance.takeIf { it.isNotEmpty() }?.let { present * 100.0 / it.size },
            recitationPercent = recs.takeIf { it.isNotEmpty() }?.let { items -> items.map { it.score / it.maxScore * 100.0 }.average() },
            recitationTotal = recs.size,
            examPercent = exams.takeIf { it.isNotEmpty() }?.let { items -> items.map { it.score / it.maxScore * 100.0 }.average() },
            examTotal = exams.size,
            homeworkPercent = homework.takeIf { it.isNotEmpty() }?.let { items -> items.count { it.status == HomeworkStatus.COMPLETED } * 100.0 / items.size },
            homeworkCompleted = homework.count { it.status == HomeworkStatus.COMPLETED },
            homeworkTotal = homework.size,
            dueAmount = due,
            paidAmount = paid,
            remainingAmount = payment?.remainingAmount ?: (due - paid).coerceAtLeast(0.0)
        )
    }

    private suspend fun createStudentPdf(
        context: Context,
        snapshot: Snapshot,
        student: Student,
        month: YearMonth
    ): File {
        val metrics = calculateMetrics(snapshot, student, month, snapshot.payments)
        val attendance = snapshot.attendance.filter { it.studentId == student.studentId && inMonth(it.date, month) }
        val recitations = snapshot.recitations.filter { it.studentId == student.studentId && inMonth(it.date, month) }
        val exams = snapshot.exams.filter { it.studentId == student.studentId && inMonth(it.date, month) }
        val note = runCatching {
            RepositoryProvider.monthlyReportRepository.getMonthlyReport(student.studentId, month.year, month.monthValue)?.teacherNote
        }.getOrNull()
        val monthName = month.atDay(1).format(DateTimeFormatter.ofPattern("MMMM", Locale.forLanguageTag("ar")))
        val data = MonthlyReportPdfData(
            student = student,
            month = month.monthValue,
            year = month.year,
            monthNameAr = monthName,
            attendanceRate = (metrics.attendancePercent ?: 0.0).toFloat(),
            attendancePresent = metrics.present,
            attendanceAbsent = metrics.absent,
            attendanceTotal = metrics.totalSessions,
            absenceList = attendance.filter { it.status == AttendanceStatus.ABSENT },
            recitationAverage = metrics.recitationPercent?.toFloat(),
            recitationCount = recitations.size,
            recitationList = recitations,
            examAverage = metrics.examPercent?.toFloat(),
            examCount = exams.size,
            examList = exams,
            teacherNote = note,
            homeworkCompletedCount = metrics.homeworkCompleted,
            homeworkTotalCount = metrics.homeworkTotal,
            homeworkCompletionPercent = metrics.homeworkPercent?.toFloat(),
            monthlyDueAmount = metrics.dueAmount,
            monthlyPaidAmount = metrics.paidAmount,
            monthlyRemainingAmount = metrics.remainingAmount
        )
        val generated = MonthlyReportPdfExporter.generateMonthlyReportPdf(context, data)
            ?: throw IllegalStateException("تعذر إنشاء PDF للطالب ${student.fullName}.")
        val target = File(exportDirectory(context), "student_${safeName(student.studentId)}_${month}.pdf")
        generated.copyTo(target, overwrite = true)
        return target
    }

    private suspend fun createAllStudentsPdfZip(
        context: Context,
        snapshot: Snapshot,
        month: YearMonth
    ): ReportExportArtifact {
        if (snapshot.students.isEmpty()) throw IllegalStateException("لا يوجد طلاب نشطون لإنشاء التقارير.")
        val target = File(exportDirectory(context), "monthly_student_reports_${month}_${System.currentTimeMillis()}.zip")
        withContext(Dispatchers.IO) {
            ZipOutputStream(FileOutputStream(target)).use { zip ->
                snapshot.students.sortedBy { it.fullName }.forEach { student ->
                    val pdf = createStudentPdf(context, snapshot, student, month)
                    val entryName = "${safeName(student.studentCode.ifBlank { student.studentId })}_${safeName(student.fullName)}.pdf"
                    zip.putNextEntry(ZipEntry(entryName))
                    FileInputStream(pdf).use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        }
        return ReportExportArtifact(target, ZIP_MIME, "تقارير PDF الشهرية لجميع الطلاب")
    }

    private fun studentWorkbookSheets(
        snapshot: Snapshot,
        students: List<Student>,
        month: YearMonth,
        includeGroupColumn: Boolean
    ): List<SpreadsheetSheet> {
        val groupNames = snapshot.groups.associate { it.id to it.name }
        val gradeNames = snapshot.grades.associate { it.id to it.name }
        val headers = buildList {
            addAll(listOf("اسم الطالب", "كود الطالب", "الصف"))
            if (includeGroupColumn) add("المجموعة")
            addAll(listOf(
                "الحصص المسجلة", "حاضر/متأخر", "غائب", "بعذر", "نسبة الحضور %",
                "عدد التسميعات", "متوسط التسميع %", "عدد الامتحانات", "متوسط الامتحان %",
                "واجبات مكتملة", "إجمالي الواجبات", "إنجاز الواجب %", "المستحق", "المحصل", "المتبقي"
            ))
        }
        val rows = students.sortedBy { it.fullName }.map { student ->
            val metrics = calculateMetrics(snapshot, student, month, snapshot.payments)
            buildList<Any?> {
                add(student.fullName)
                add(student.studentCode)
                add(gradeNames[student.gradeId].orEmpty())
                if (includeGroupColumn) add(student.groupId?.let(groupNames::get).orEmpty())
                add(metrics.totalSessions)
                add(metrics.present)
                add(metrics.absent)
                add(metrics.excused)
                add(metrics.attendancePercent ?: "")
                add(snapshot.recitations.count { it.studentId == student.studentId && inMonth(it.date, month) })
                add(metrics.recitationPercent ?: "")
                add(snapshot.exams.count { it.studentId == student.studentId && inMonth(it.date, month) })
                add(metrics.examPercent ?: "")
                add(metrics.homeworkCompleted)
                add(metrics.homeworkTotal)
                add(metrics.homeworkPercent ?: "")
                add(metrics.dueAmount)
                add(metrics.paidAmount)
                add(metrics.remainingAmount)
            }
        }
        val paymentRows = students.sortedBy { it.fullName }.map { student ->
            val payment = snapshot.payments.lastOrNull { it.studentId == student.studentId }
            listOf(
                student.fullName, student.studentCode,
                payment?.dueAmount ?: 0.0, payment?.paidAmount ?: 0.0, payment?.remainingAmount ?: 0.0,
                payment?.paymentStatus?.let(::paymentLabel) ?: "لم يحدد اشتراك"
            )
        }
        return listOf(
            SpreadsheetSheet("ملخص الطلاب", headers, rows),
            SpreadsheetSheet("التحصيل الشهري", listOf("اسم الطالب", "كود الطالب", "المستحق", "المحصل", "المتبقي", "الحالة"), paymentRows)
        )
    }

    private fun attendanceDetailSheet(
        snapshot: Snapshot,
        students: List<Student>,
        month: YearMonth
    ): SpreadsheetSheet {
        val names = students.associate { it.studentId to it.fullName }
        val groups = snapshot.groups.associate { it.id to it.name }
        val rows = snapshot.attendance
            .filter { it.studentId in names.keys && inMonth(it.date, month) }
            .sortedWith(compareBy({ it.date }, { names[it.studentId].orEmpty() }))
            .map { record ->
                listOf(record.date, names[record.studentId].orEmpty(), record.groupId?.let(groups::get).orEmpty(), attendanceLabel(record.status), record.note.orEmpty())
            }
        return SpreadsheetSheet("تفاصيل الحضور", listOf("التاريخ", "الطالب", "المجموعة", "الحالة", "ملاحظة"), rows)
    }

    private fun assessmentDetailsSheet(
        snapshot: Snapshot,
        students: List<Student>,
        month: YearMonth
    ): SpreadsheetSheet {
        val names = students.associate { it.studentId to it.fullName }
        val rows = buildList<List<Any?>> {
            snapshot.recitations
                .filter { it.studentId in names.keys && inMonth(it.date, month) }
                .forEach { item ->
                    add(listOf(
                        names[item.studentId].orEmpty(), item.date, "تسميع",
                        item.title, item.score, item.maxScore,
                        if (item.maxScore > 0.0) item.score / item.maxScore * 100.0 else ""
                    ))
                }
            snapshot.exams
                .filter { it.studentId in names.keys && inMonth(it.date, month) }
                .forEach { item ->
                    add(listOf(
                        names[item.studentId].orEmpty(), item.date, "امتحان",
                        item.examName, item.score, item.maxScore,
                        if (item.maxScore > 0.0) item.score / item.maxScore * 100.0 else ""
                    ))
                }
            snapshot.homework
                .filter { it.studentId in names.keys && inMonth(it.date, month) }
                .forEach { item ->
                    add(listOf(
                        names[item.studentId].orEmpty(), item.date, "واجب",
                        item.title, item.status.labelAr, "", ""
                    ))
                }
        }.sortedBy { it.getOrNull(1)?.toString().orEmpty() }
        return SpreadsheetSheet(
            "تفاصيل التقييمات",
            listOf("الطالب", "التاريخ", "النوع", "العنوان", "الدرجة / الحالة", "النهاية العظمى", "النسبة %"),
            rows
        )
    }

    private suspend fun createMonthComparison(
        context: Context,
        snapshot: Snapshot,
        currentMonth: YearMonth
    ): ReportExportArtifact {
        val previousMonth = currentMonth.minusMonths(1)
        val previousPayments = loadPaymentRowsForMonth(previousMonth, snapshot)
        val rows = snapshot.students.sortedBy { it.fullName }.map { student ->
            val previous = calculateMetrics(snapshot, student, previousMonth, previousPayments)
            val current = calculateMetrics(snapshot, student, currentMonth, snapshot.payments)
            listOf(
                student.fullName, student.studentCode,
                previous.attendancePercent ?: "", current.attendancePercent ?: "",
                diff(current.attendancePercent, previous.attendancePercent),
                previous.absent, current.absent,
                previous.recitationPercent ?: "", current.recitationPercent ?: "",
                previous.examPercent ?: "", current.examPercent ?: "",
                previous.homeworkPercent ?: "", current.homeworkPercent ?: "",
                previous.paidAmount, current.paidAmount, current.paidAmount - previous.paidAmount
            )
        }
        return workbook(
            context, "month_comparison_${currentMonth}", "مقارنة ${previousMonth} و${currentMonth}",
            listOf(
                SpreadsheetSheet(
                    "مقارنة الطلاب",
                    listOf(
                        "اسم الطالب", "الكود", "حضور السابق %", "حضور الحالي %", "فرق الحضور نقطة",
                        "غياب السابق", "غياب الحالي", "تسميع السابق %", "تسميع الحالي %",
                        "امتحان السابق %", "امتحان الحالي %", "واجب السابق %", "واجب الحالي %",
                        "تحصيل السابق", "تحصيل الحالي", "فرق التحصيل"
                    ),
                    rows
                )
            )
        )
    }

    private suspend fun createPerformanceWorkbook(
        context: Context,
        snapshot: Snapshot,
        state: ReportsUiState,
        month: YearMonth
    ): ReportExportArtifact {
        val students = scopedStudentsForCurrentReport(snapshot, state)
        val metrics = students.map { calculateMetrics(snapshot, it, month, snapshot.payments) }
        val qualified = metrics.filter {
            it.recitationTotal >= 3 && it.examTotal >= 3 && it.homeworkTotal >= 3 && it.totalSessions >= 3
        }.sortedByDescending { it.overallPercent }
        var rank = 0
        var lastScore: Double? = null
        val best = qualified.mapIndexed { index, item ->
            val score = item.overallPercent ?: 0.0
            if (lastScore == null || kotlin.math.abs(score - (lastScore ?: 0.0)) >= 0.001) {
                rank = index + 1
            }
            lastScore = score
            listOf(rank, item.student.fullName, score, item.attendancePercent ?: "", item.recitationPercent ?: "", item.examPercent ?: "", item.homeworkPercent ?: "", item.absent)
        }
        val notQualified = metrics.filter { it !in qualified }.map { item ->
            val missing = buildList {
                if (item.recitationTotal < 3) add("تسميعات ${item.recitationTotal}/3")
                if (item.examTotal < 3) add("امتحانات ${item.examTotal}/3")
                if (item.homeworkTotal < 3) add("واجبات ${item.homeworkTotal}/3")
                if (item.totalSessions < 3) add("حضور ${item.totalSessions}/3")
            }.joinToString(" • ")
            listOf(item.student.fullName, item.student.studentCode, missing)
        }
        val mostAbsent = metrics.sortedWith(compareByDescending<StudentMonthMetrics> { it.absent }.thenBy { it.student.fullName })
            .map { item ->
                listOf(item.student.fullName, item.student.studentCode, item.absent, item.totalSessions, item.attendancePercent ?: "", item.excused)
            }
        return workbook(
            context, "student_performance_${month}", "الأفضل والأكثر غيابًا",
            listOf(
                SpreadsheetSheet("أفضل الطلاب", listOf("الترتيب", "اسم الطالب", "متوسط المؤشرات %", "الحضور %", "التسميع %", "الامتحان %", "الواجب %", "الغياب"), best),
                SpreadsheetSheet("لم يستكملوا التقييم", listOf("اسم الطالب", "الكود", "المطلوب لاستكمال التقييم"), notQualified),
                SpreadsheetSheet("الأكثر غيابًا", listOf("اسم الطالب", "الكود", "عدد الغياب", "الحصص المسجلة", "نسبة الحضور %", "غياب بعذر"), mostAbsent)
            )
        )
    }

    private suspend fun createFeesWorkbook(
        context: Context,
        snapshot: Snapshot,
        state: ReportsUiState,
        month: YearMonth
    ): ReportExportArtifact {
        val students = scopedStudentsForCurrentReport(snapshot, state)
        val gradeNames = snapshot.grades.associate { it.id to it.name }
        val groupNames = snapshot.groups.associate { it.id to it.name }
        val rows = students.sortedBy { it.fullName }.map { student ->
            val payment = snapshot.payments.lastOrNull { it.studentId == student.studentId }
            listOf(
                student.fullName, student.studentCode, gradeNames[student.gradeId].orEmpty(),
                student.groupId?.let(groupNames::get).orEmpty(), payment?.dueAmount ?: 0.0,
                payment?.paidAmount ?: 0.0, payment?.remainingAmount ?: 0.0,
                payment?.paymentStatus?.let(::paymentLabel) ?: "لم يحدد اشتراك"
            )
        }
        val totals = listOf(
            listOf("عدد الطلاب", students.size),
            listOf("إجمالي المستحق", rows.sumOf { (it[4] as? Number)?.toDouble() ?: 0.0 }),
            listOf("إجمالي المحصل", rows.sumOf { (it[5] as? Number)?.toDouble() ?: 0.0 }),
            listOf("إجمالي المتبقي", rows.sumOf { (it[6] as? Number)?.toDouble() ?: 0.0 })
        )
        return workbook(
            context, "fee_collection_${month}", "كشف تحصيل الرسوم - ${month}",
            listOf(
                SpreadsheetSheet("ملخص التحصيل", listOf("المؤشر", "القيمة"), totals),
                SpreadsheetSheet("كشف الطلاب", listOf("اسم الطالب", "الكود", "الصف", "المجموعة", "المستحق", "المحصل", "المتبقي", "الحالة"), rows)
            )
        )
    }

    private suspend fun createTeacherWorkbook(
        context: Context,
        snapshot: Snapshot,
        month: YearMonth
    ): ReportExportArtifact {
        val records = snapshot.attendance.filter { inMonth(it.date, month) }
        val present = records.count { it.status == AttendanceStatus.PRESENT || it.status == AttendanceStatus.LATE }
        val absent = records.count { it.status == AttendanceStatus.ABSENT }
        val excused = records.count { it.status == AttendanceStatus.EXCUSED }
        val lessons = records.map { "${it.date}|${it.groupId.orEmpty()}" }.distinct().size
        val due = snapshot.payments.sumOf { it.dueAmount }
        val paid = snapshot.payments.sumOf { it.paidAmount }
        val remaining = snapshot.payments.sumOf { it.remainingAmount }
        val summary = listOf(
            listOf("اسم المدرس", snapshot.teacher?.fullName.orEmpty()),
            listOf("الفترة", month.toString()),
            listOf("عدد الطلاب النشطين", snapshot.students.size),
            listOf("عدد الصفوف", snapshot.grades.size),
            listOf("عدد المجموعات", snapshot.groups.size),
            listOf("عدد الحصص المسجلة", lessons),
            listOf("إجمالي سجلات الحضور", records.size),
            listOf("حاضر أو متأخر", present),
            listOf("غياب بدون عذر", absent),
            listOf("غياب بعذر", excused),
            listOf("نسبة الحضور %", if (records.isEmpty()) 0.0 else present * 100.0 / records.size),
            listOf("إجمالي المستحق", due),
            listOf("إجمالي التحصيل", paid),
            listOf("إجمالي المتبقي", remaining),
            listOf("نسبة التحصيل %", if (due <= 0.0) 0.0 else paid * 100.0 / due)
        )
        val gradeRows = snapshot.grades.sortedBy { it.displayOrder }.map { grade ->
            val gradeStudents = snapshot.students.filter { it.gradeId == grade.id }
            val ids = gradeStudents.map { it.studentId }.toSet()
            val gradeRecords = records.filter { it.studentId in ids }
            val gradePresent = gradeRecords.count { it.status == AttendanceStatus.PRESENT || it.status == AttendanceStatus.LATE }
            listOf(
                grade.name, gradeStudents.size,
                gradeRecords.map { "${it.date}|${it.groupId.orEmpty()}" }.distinct().size,
                gradeRecords.size, gradePresent,
                gradeRecords.count { it.status == AttendanceStatus.ABSENT },
                if (gradeRecords.isEmpty()) 0.0 else gradePresent * 100.0 / gradeRecords.size
            )
        }
        return workbook(
            context, "teacher_monthly_report_${month}", "تقرير المدرس - ${month}",
            listOf(
                SpreadsheetSheet("ملخص المدرس", listOf("المؤشر", "القيمة"), summary),
                SpreadsheetSheet("تفاصيل الصفوف", listOf("الصف", "الطلاب", "الحصص المسجلة", "سجلات الحضور", "الحضور", "الغياب", "نسبة الحضور %"), gradeRows)
            )
        )
    }

    private fun scopedStudentsForCurrentReport(snapshot: Snapshot, state: ReportsUiState): List<Student> =
        when (state.selectedTab) {
            com.example.ui.reports.ReportsTab.GROUP_DAILY -> state.selectedGroupId
                ?.let { groupId -> snapshot.students.filter { it.groupId == groupId } }
                ?: snapshot.students
            com.example.ui.reports.ReportsTab.GRADE_DAILY -> state.selectedGradeId
                ?.let { gradeId -> snapshot.students.filter { it.gradeId == gradeId } }
                ?: snapshot.students
            com.example.ui.reports.ReportsTab.TOP_STUDENTS -> when (state.topStudentsMode) {
                com.example.ui.reports.TopStudentsMode.CLASS -> state.selectedGradeId
                    ?.let { gradeId -> snapshot.students.filter { it.gradeId == gradeId } }
                    ?: snapshot.students
                com.example.ui.reports.TopStudentsMode.GROUP -> state.selectedGroupId
                    ?.let { groupId -> snapshot.students.filter { it.groupId == groupId } }
                    ?: snapshot.students
            }
            else -> snapshot.students
        }

    private fun paymentLabel(status: String): String = when (status.uppercase()) {
        "PAID" -> "مدفوع بالكامل"
        "PARTIAL" -> "مدفوع جزئيًا"
        "UNPAID" -> "غير مدفوع"
        else -> status
    }

    private fun attendanceLabel(status: AttendanceStatus): String = when (status) {
        AttendanceStatus.PRESENT -> "حاضر"
        AttendanceStatus.ABSENT -> "غائب"
        AttendanceStatus.LATE -> "متأخر"
        AttendanceStatus.EXCUSED -> "غياب بعذر"
    }

    private fun diff(current: Double?, previous: Double?): Any =
        if (current == null || previous == null) "" else current - previous

    private fun safeName(value: String): String =
        value.replace(Regex("[^a-zA-Z0-9\\u0600-\\u06FF_-]"), "_").take(48).ifBlank { "report" }

    private fun exportDirectory(context: Context): File {
        val directory = File(context.cacheDir, "report_exports")
        if (!directory.exists() && !directory.mkdirs()) {
            throw IllegalStateException("تعذر إنشاء مجلد التقارير.")
        }
        return directory
    }

    private suspend fun workbook(
        context: Context,
        fileName: String,
        title: String,
        sheets: List<SpreadsheetSheet>
    ): ReportExportArtifact = withContext(Dispatchers.IO) {
        val file = ExcelWorkbookExporter.createFile(
            context,
            "${fileName}_${System.currentTimeMillis()}.xlsx",
            sheets
        )
        ReportExportArtifact(file, XLSX_MIME, title)
    }
}
