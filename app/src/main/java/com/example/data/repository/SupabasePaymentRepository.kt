package com.example.data.repository

import com.example.core.model.LessonPayment
import com.example.core.model.PaymentBatchItem
import com.example.core.model.PaymentCollectionRow
import com.example.core.model.PaymentDueItem
import com.example.core.model.PaymentReceipt
import com.example.core.model.RecordLessonPaymentBatchRequest
import com.example.core.model.RecordLessonPaymentRequest
import com.example.core.model.SetMonthlyPaymentDuesRequest
import com.example.core.model.Student
import com.example.core.model.SupabaseLessonPaymentDto
import com.example.core.model.UpsertLessonPaymentRequest
import com.example.BuildConfig
import com.example.data.SupabaseClientProvider
import com.example.data.local.DatabaseProvider
import com.example.data.local.dao.PaymentDao
import com.example.data.local.dao.PaymentTransactionDao
import com.example.data.local.dao.OutboxDao
import com.example.data.local.entity.OutboxEntity
import com.example.data.local.entity.PaymentEntity
import com.example.data.local.entity.PaymentTransactionEntity
import com.example.data.local.mapper.toDomain
import com.example.data.local.mapper.toEntity
import com.example.data.sync.OutboxSyncScheduler
import androidx.room.withTransaction
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.time.OffsetDateTime
import java.util.UUID
import java.util.Locale
import java.time.YearMonth
import kotlin.math.round

class SupabasePaymentRepository(
    private val paymentDao: PaymentDao? = try { DatabaseProvider.getDatabase().paymentDao() } catch (_: Exception) { null },
    private val outboxDao: OutboxDao? = try { DatabaseProvider.getDatabase().outboxDao() } catch (_: Exception) { null }
) : PaymentRepository {
    private val transactionDao: PaymentTransactionDao? = try { DatabaseProvider.getDatabase().paymentTransactionDao() } catch (_: Exception) { null }
    private val studentDao = try { DatabaseProvider.getDatabase().studentDao() } catch (_: Exception) { null }
    private val client = SupabaseClientProvider.client

    override fun getMonthlyPayments(year: Int, month: Int): Flow<List<LessonPayment>> = flow {
        val user = client.auth.currentUserOrNull()
        val teacherId = SupabaseClientProvider.mockTeacherId ?: user?.id
        if (teacherId == null) {
            if (BuildConfig.DEBUG) android.util.Log.w("SupabasePaymentRepo", "getMonthlyPayments: No authenticated user found.")
            emit(emptyList())
            return@flow
        }

        // 1. Emit local Room cache immediately to avoid blocking screens
        val cached = paymentDao?.getPaymentsByMonthSync(teacherId, year, month) ?: emptyList()
        if (cached.isNotEmpty()) {
            emit(cached.map { it.toDomain() })
        }

        // 2. Fetch fresh data from network in background
        try {
            val list = client.postgrest["lesson_payments"]
                .select {
                    filter {
                        eq("teacher_id", teacherId)
                        eq("year", year)
                        eq("month", month)
                    }
                }
                .decodeList<SupabaseLessonPaymentDto>()
                .map { it.toLessonPayment() }

            if (com.example.data.auth.AccountSessionManager.isSessionActive(teacherId)) {
                paymentDao?.upsertPayments(list.map { it.toEntity() })
            }
            emit(list)
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) android.util.Log.e("SupabasePaymentRepo", "Network call failed: ${e.message}")
            if (cached.isEmpty()) {
                emit(emptyList())
            }
        }
    }.flowOn(Dispatchers.IO)

    override suspend fun getMonthlyPaymentsList(year: Int, month: Int): List<LessonPayment> = withContext(Dispatchers.IO) {
        val user = client.auth.currentUserOrNull()
        val teacherId = SupabaseClientProvider.mockTeacherId ?: user?.id ?: return@withContext emptyList()
        try {
            val list = client.postgrest["lesson_payments"]
                .select {
                    filter {
                        eq("teacher_id", teacherId)
                        eq("year", year)
                        eq("month", month)
                    }
                }
                .decodeList<SupabaseLessonPaymentDto>()
                .map { it.toLessonPayment() }

            if (com.example.data.auth.AccountSessionManager.isSessionActive(teacherId)) {
                paymentDao?.upsertPayments(list.map { it.toEntity() })
            }
            list
        } catch (e: Exception) {
            android.util.Log.e("SupabasePaymentRepo", "Network call failed, falling back to local cache: ${e.message}")
            val cached = paymentDao?.getPaymentsByMonthSync(teacherId, year, month) ?: emptyList()
            cached.map { it.toDomain() }
        }
    }

    override suspend fun getPaymentForStudent(studentId: String, year: Int, month: Int): LessonPayment? = withContext(Dispatchers.IO) {
        val user = client.auth.currentUserOrNull()
        val teacherId = SupabaseClientProvider.mockTeacherId ?: user?.id ?: return@withContext null
        try {
            val dto = client.postgrest["lesson_payments"]
                .select {
                    filter {
                        eq("teacher_id", teacherId)
                        eq("student_id", studentId)
                        eq("year", year)
                        eq("month", month)
                    }
                }
                .decodeSingleOrNull<SupabaseLessonPaymentDto>()

            val payment = dto?.toLessonPayment()
            if (payment != null) {
                if (com.example.data.auth.AccountSessionManager.isSessionActive(teacherId)) {
                    paymentDao?.upsertSinglePayment(payment.toEntity())
                }
                return@withContext payment
            }
            val cached = paymentDao?.getPaymentForStudentSync(teacherId, studentId, year, month)
            cached?.toDomain()
        } catch (e: Exception) {
            e.printStackTrace()
            val cached = paymentDao?.getPaymentForStudentSync(teacherId, studentId, year, month)
            cached?.toDomain()
        }
    }

    override suspend fun setPaymentStatus(
        studentId: String,
        year: Int,
        month: Int,
        isPaid: Boolean,
        amount: Double
    ): Result<LessonPayment> = withContext(Dispatchers.IO) {
        val user = client.auth.currentUserOrNull()
        val teacherId = SupabaseClientProvider.mockTeacherId ?: user?.id
            ?: return@withContext Result.failure(Exception("انتهت الجلسة، يرجى تسجيل الدخول مجددًا."))

        try {
            val paidAtIso = if (isPaid) java.time.OffsetDateTime.now().toString() else null

            val upsertDto = UpsertLessonPaymentRequest(
                teacherId = teacherId,
                studentId = studentId,
                year = year,
                month = month,
                amount = amount,
                isPaid = isPaid,
                paidAt = paidAtIso
            )

            val dto = client.postgrest["lesson_payments"].upsert(upsertDto) {
                onConflict = "student_id,year,month"
                select()
            }.decodeSingle<SupabaseLessonPaymentDto>()

            val payment = dto.toLessonPayment()
            if (com.example.data.auth.AccountSessionManager.isSessionActive(teacherId)) {
                paymentDao?.upsertSinglePayment(payment.toEntity())
            }

            Result.success(payment)
        } catch (e: Exception) {
            e.printStackTrace()
            // Offline fallback
            try {
                val paidAtIso = if (isPaid) java.time.OffsetDateTime.now().toString() else null
                val paymentId = "${studentId}_${year}_${month}"
                val db = try { DatabaseProvider.getDatabase() } catch (_: Exception) { null }
                val payment = LessonPayment(
                    paymentId = paymentId,
                    studentId = studentId,
                    teacherId = teacherId,
                    year = year,
                    month = month,
                    amount = amount,
                    isPaid = isPaid,
                    paidAt = paidAtIso,
                    createdAt = System.currentTimeMillis(),
                    updatedAt = System.currentTimeMillis()
                )
                val written = com.example.data.auth.AccountSessionManager.runIfSessionActive(teacherId) {
                    if (db != null) {
                        db.withTransaction {
                            paymentDao?.upsertSinglePayment(payment.toEntity())
                            val upsertDto = UpsertLessonPaymentRequest(
                                teacherId = teacherId,
                                studentId = studentId,
                                year = year,
                                month = month,
                                amount = amount,
                                isPaid = isPaid,
                                paidAt = paidAtIso
                            )
                            val payload = kotlinx.serialization.json.Json.encodeToString(upsertDto)
                            outboxDao?.insertOperation(
                                OutboxEntity(
                                    id = UUID.randomUUID().toString(),
                                    operationType = "UPSERT",
                                    entityType = "PAYMENT",
                                    entityId = paymentId,
                                    payload = payload,
                                    createdAt = System.currentTimeMillis(),
                                    status = "PENDING",
                                    teacherId = teacherId
                                )
                            )
                        }
                    } else {
                        paymentDao?.upsertSinglePayment(payment.toEntity())
                        val upsertDto = UpsertLessonPaymentRequest(
                            teacherId = teacherId,
                            studentId = studentId,
                            year = year,
                            month = month,
                            amount = amount,
                            isPaid = isPaid,
                            paidAt = paidAtIso
                        )
                        val payload = kotlinx.serialization.json.Json.encodeToString(upsertDto)
                        outboxDao?.insertOperation(
                            OutboxEntity(
                                id = UUID.randomUUID().toString(),
                                operationType = "UPSERT",
                                entityType = "PAYMENT",
                                entityId = paymentId,
                                payload = payload,
                                createdAt = System.currentTimeMillis(),
                                status = "PENDING",
                                teacherId = teacherId
                            )
                        )
                    }
                    true
                }
                if (written == null) {
                    return@withContext Result.failure(Exception("انتهت الجلسة، تعذر حفظ المدفوعات محلياً."))
                }

                OutboxSyncScheduler.scheduleSync()

                Result.success(payment)
            } catch (ex: Exception) {
                ex.printStackTrace()
                Result.failure(Exception("فشل حفظ حالة الدفع محلياً: ${ex.message}"))
            }
        }
    }

    override suspend fun togglePaymentStatus(
        studentId: String,
        year: Int,
        month: Int,
        amount: Double
    ): Result<LessonPayment> = withContext(Dispatchers.IO) {
        val currentPayment = getPaymentForStudent(studentId, year, month)
        val newStatus = !(currentPayment?.isPaid ?: false)
        val currentAmount = if (amount > 0) amount else (currentPayment?.amount ?: 0.0)
        setPaymentStatus(studentId, year, month, newStatus, currentAmount)
    }

    override suspend fun getCollectionDetails(year: Int, month: Int): List<PaymentCollectionRow> = withContext(Dispatchers.IO) {
        val user = client.auth.currentUserOrNull()
        val teacherId = SupabaseClientProvider.mockTeacherId ?: user?.id ?: return@withContext emptyList()

        val remoteRows = try {
            client.postgrest["lesson_payment_collection_details"]
                .select {
                    filter {
                        eq("teacher_id", teacherId)
                        eq("year", year)
                        eq("month", month)
                    }
                }
                .decodeList<PaymentCollectionRow>()
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) android.util.Log.w("SupabasePaymentRepo", "Collection view unavailable; using Room cache: ${e.message}")
            null
        }

        if (remoteRows != null) {
            val localPayments = paymentDao?.getPaymentsByMonthSync(teacherId, year, month).orEmpty().associateBy { it.studentId }
            val localStudents = studentDao?.getAllStudentsSync(teacherId)?.map { it.toDomain() }.orEmpty()
            val localTransactions = transactionDao?.getForPeriod(teacherId, year, month).orEmpty().groupBy { it.studentId }

            val mergedRows = remoteRows.map { remote ->
                val cachedPayment = localPayments[remote.studentId]
                val cachedTransactions = localTransactions[remote.studentId].orEmpty()
                val due = maxOf(remote.dueAmount, cachedPayment?.amount ?: 0.0)
                val paid = maxOf(remote.paidAmount, cachedPayment?.paidAmount ?: 0.0)
                val remaining = money((due - paid).coerceAtLeast(0.0))
                remote.copy(
                    dueAmount = due,
                    paidAmount = paid,
                    remainingAmount = remaining,
                    paymentStatus = when {
                        due > 0.0 && remaining <= 0.0 -> "PAID"
                        paid > 0.0 -> "PARTIAL"
                        else -> "UNPAID"
                    },
                    transactionCount = maxOf(remote.transactionCount, cachedTransactions.size),
                    transactionTotal = maxOf(remote.transactionTotal, cachedTransactions.sumOf { it.transactionAmount })
                )
            }.toMutableList()

            val remoteStudentIds = remoteRows.map { it.studentId }.toSet()
            localStudents.filter { it.studentId !in remoteStudentIds }.forEach { student ->
                val payment = localPayments[student.studentId]
                val due = payment?.amount ?: 0.0
                val paid = payment?.paidAmount ?: 0.0
                mergedRows += PaymentCollectionRow(
                    monthlyPaymentId = payment?.paymentId,
                    teacherId = teacherId,
                    studentId = student.studentId,
                    fullName = student.fullName,
                    studentCode = student.studentCode,
                    gradeId = student.gradeId,
                    groupId = student.groupId,
                    year = year,
                    month = month,
                    dueAmount = due,
                    paidAmount = paid,
                    remainingAmount = (due - paid).coerceAtLeast(0.0),
                    paymentStatus = when {
                        due > 0.0 && paid >= due -> "PAID"
                        paid > 0.0 -> "PARTIAL"
                        else -> "UNPAID"
                    },
                    transactionCount = localTransactions[student.studentId].orEmpty().size,
                    transactionTotal = localTransactions[student.studentId].orEmpty().sumOf { it.transactionAmount },
                    isOverdue = YearMonth.of(year, month).isBefore(YearMonth.now()) && due > paid
                )
            }

            if (com.example.data.auth.AccountSessionManager.isSessionActive(teacherId)) {
                paymentDao?.upsertPayments(mergedRows.filter { it.hasDue }.map { row ->
                    PaymentEntity(
                        paymentId = row.monthlyPaymentId ?: "${row.studentId}_${year}_${month}",
                        studentId = row.studentId,
                        teacherId = teacherId,
                        year = year,
                        month = month,
                        amount = row.dueAmount,
                        paidAmount = row.paidAmount,
                        isPaid = row.paymentStatus == "PAID",
                        paidAt = null,
                        updatedAt = System.currentTimeMillis()
                    )
                })
            }
            return@withContext mergedRows
        }

        val localStudents = studentDao?.getAllStudentsSync(teacherId)?.map { it.toDomain() }.orEmpty()
        val localPayments = paymentDao?.getPaymentsByMonthSync(teacherId, year, month).orEmpty().associateBy { it.studentId }
        val localTransactions = transactionDao?.getForPeriod(teacherId, year, month).orEmpty().groupBy { it.studentId }
        val database = runCatching { DatabaseProvider.getDatabase() }.getOrNull()
        localStudents.map { student ->
            val payment = localPayments[student.studentId]
            val due = payment?.amount ?: 0.0
            val paid = payment?.paidAmount ?: 0.0
            val transactions = localTransactions[student.studentId].orEmpty()
            val gradeName = runCatching {
                database?.gradeDao()?.getGradeById(teacherId, student.gradeId)?.toDomain()?.name
            }.getOrNull().orEmpty()
            val groupName = student.groupId?.let { groupId ->
                runCatching {
                    database?.groupDao()?.getGroupById(teacherId, groupId)?.toDomain()?.name
                }.getOrNull()
            }
            PaymentCollectionRow(
                monthlyPaymentId = payment?.paymentId,
                teacherId = teacherId,
                studentId = student.studentId,
                fullName = student.fullName,
                studentCode = student.studentCode,
                gradeId = student.gradeId,
                gradeName = gradeName,
                groupId = student.groupId,
                groupName = groupName,
                year = year,
                month = month,
                dueAmount = due,
                paidAmount = paid,
                remainingAmount = (due - paid).coerceAtLeast(0.0),
                paymentStatus = when {
                    due > 0.0 && paid >= due -> "PAID"
                    paid > 0.0 -> "PARTIAL"
                    else -> "UNPAID"
                },
                transactionCount = transactions.size,
                transactionTotal = transactions.sumOf { it.transactionAmount },
                isOverdue = YearMonth.of(year, month).isBefore(YearMonth.now()) && due > paid
            )
        }
    }

    override suspend fun getReceipts(studentId: String, year: Int, month: Int): List<PaymentReceipt> = withContext(Dispatchers.IO) {
        val user = client.auth.currentUserOrNull()
        val teacherId = SupabaseClientProvider.mockTeacherId ?: user?.id ?: return@withContext emptyList()

        val remote = try {
            client.postgrest["lesson_payment_receipts"]
                .select {
                    filter {
                        eq("teacher_id", teacherId)
                        eq("student_id", studentId)
                        eq("year", year)
                        eq("month", month)
                    }
                }
                .decodeList<PaymentReceipt>()
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) android.util.Log.w("SupabasePaymentRepo", "Receipt view unavailable; using Room cache: ${e.message}")
            null
        }

        val unsyncedOperations = outboxDao?.getUnsyncedOperationsForTeacher(teacherId).orEmpty()
        val pendingTransactionIds = unsyncedOperations
            .asSequence()
            .filter { it.entityType == "PAYMENT_TRANSACTION" }
            .map { it.entityId }
            .toSet()
        val pendingBatchIds = unsyncedOperations
            .asSequence()
            .filter { it.entityType == "PAYMENT_BATCH" }
            .map { it.entityId }
            .toSet()
        val canReadOutbox = outboxDao != null
        val local = transactionDao?.getForStudentPeriod(teacherId, studentId, year, month)
            ?.map { transaction ->
                val pending = !canReadOutbox ||
                    transaction.transactionId in pendingTransactionIds ||
                    transaction.collectionBatchId?.let { it in pendingBatchIds } == true
                transaction.toReceipt(isPendingSync = pending)
            }.orEmpty()
        if (remote == null) return@withContext local.sortedByDescending { it.paidAt }

        val remoteIds = remote.map { it.transactionId }.toSet()
        (remote + local.filterNot { it.transactionId in remoteIds })
            .sortedByDescending { it.paidAt }
    }

    override suspend fun setGroupMonthlyDues(
        groupId: String,
        groupName: String,
        gradeName: String,
        students: List<Student>,
        year: Int,
        month: Int,
        dueAmount: Double
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val user = client.auth.currentUserOrNull()
        val teacherId = SupabaseClientProvider.mockTeacherId ?: user?.id
            ?: return@withContext Result.failure(IllegalStateException("انتهت الجلسة، يرجى تسجيل الدخول مجددًا."))
        if (groupId.isBlank() || students.isEmpty() || dueAmount <= 0.0 || !dueAmount.isFinite()) {
            return@withContext Result.failure(IllegalArgumentException("اختر مجموعة وطلابًا وحدد اشتراكًا أكبر من صفر."))
        }
        if (students.any { it.groupId != groupId || it.deletedAt != null }) {
            return@withContext Result.failure(IllegalArgumentException("قائمة الطلاب تحتوي على طالب خارج المجموعة أو غير نشط."))
        }

        val request = SetMonthlyPaymentDuesRequest(
            teacherId = teacherId,
            groupId = groupId,
            year = year,
            month = month,
            items = students.map { PaymentDueItem(it.studentId, money(dueAmount)) }
        )

        try {
            val db = DatabaseProvider.getDatabase()
            db.withTransaction {
                students.forEach { student ->
                    val existing = db.paymentDao().getPaymentForStudentSync(teacherId, student.studentId, year, month)
                    val paid = existing?.paidAmount ?: 0.0
                    if (paid > dueAmount + 0.001) {
                        throw IllegalArgumentException("لا يمكن تخفيض الاشتراك للطالب ${student.fullName} عن المبلغ الذي تم تحصيله بالفعل.")
                    }
                    db.paymentDao().upsertSinglePayment(
                        PaymentEntity(
                            paymentId = existing?.paymentId ?: "${student.studentId}_${year}_${month}",
                            studentId = student.studentId,
                            teacherId = teacherId,
                            year = year,
                            month = month,
                            amount = money(dueAmount),
                            paidAmount = paid,
                            isPaid = paid >= dueAmount,
                            paidAt = existing?.paidAt,
                            createdAt = existing?.createdAt ?: System.currentTimeMillis(),
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                }
                db.outboxDao().insertOperation(
                    OutboxEntity(
                        id = UUID.randomUUID().toString(),
                        operationType = "SET",
                        entityType = "PAYMENT_DUES",
                        entityId = "${groupId}_${year}_${month}",
                        payload = kotlinx.serialization.json.Json.encodeToString(request),
                        createdAt = System.currentTimeMillis(),
                        status = "PENDING",
                        teacherId = teacherId
                    )
                )
            }
            if (com.example.data.auth.AccountSessionManager.isSessionActive(teacherId)) {
                OutboxSyncScheduler.scheduleSync()
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun recordPayment(
        row: PaymentCollectionRow,
        amount: Double,
        paymentMethod: String,
        note: String?
    ): Result<PaymentReceipt> = withContext(Dispatchers.IO) {
        val user = client.auth.currentUserOrNull()
        val teacherId = SupabaseClientProvider.mockTeacherId ?: user?.id
            ?: return@withContext Result.failure(IllegalStateException("انتهت الجلسة، يرجى تسجيل الدخول مجددًا."))
        if (row.studentId.isBlank() || row.dueAmount <= 0.0 || amount <= 0.0 || !amount.isFinite()) {
            return@withContext Result.failure(IllegalArgumentException("قيمة الدفعة أو الاستحقاق غير صحيحة."))
        }
        if (paymentMethod !in setOf("cash", "bank_transfer", "mobile_wallet", "other")) {
            return@withContext Result.failure(IllegalArgumentException("طريقة الدفع غير مدعومة."))
        }

        try {
            val db = DatabaseProvider.getDatabase()
            val current = db.paymentDao().getPaymentForStudentSync(teacherId, row.studentId, row.year, row.month)
            val alreadyPaid = maxOf(row.paidAmount, current?.paidAmount ?: 0.0)
            val remaining = money((row.dueAmount - alreadyPaid).coerceAtLeast(0.0))
            if (amount > remaining + 0.001) {
                throw IllegalArgumentException("المبلغ أكبر من المتبقي (${remaining}).")
            }

            val transactionId = UUID.randomUUID().toString()
            val idempotencyKey = UUID.randomUUID().toString()
            val batchPaid = money(alreadyPaid + amount)
            val balanceAfter = money((row.dueAmount - batchPaid).coerceAtLeast(0.0))
            val paidAt = OffsetDateTime.now().toString()
            val request = RecordLessonPaymentRequest(
                transactionId = transactionId,
                idempotencyKey = idempotencyKey,
                teacherId = teacherId,
                studentId = row.studentId,
                year = row.year,
                month = row.month,
                dueAmount = money(row.dueAmount),
                amount = money(amount),
                paymentMethod = paymentMethod,
                note = note?.trim()?.takeIf { it.isNotBlank() }
            )
            val receipt = PaymentReceipt(
                transactionId = transactionId,
                receiptNumber = receiptNumber(transactionId),
                teacherId = teacherId,
                studentId = row.studentId,
                fullName = row.fullName,
                studentCode = row.studentCode,
                gradeId = row.gradeId,
                gradeName = row.gradeName,
                groupId = row.groupId,
                groupName = row.groupName,
                year = row.year,
                month = row.month,
                dueAmount = money(row.dueAmount),
                transactionAmount = money(amount),
                totalPaidToDate = batchPaid,
                currentRemainingAmount = balanceAfter,
                balanceAfter = balanceAfter,
                paymentMethod = paymentMethod,
                note = note?.trim()?.takeIf { it.isNotBlank() },
                paidAt = paidAt,
                createdAt = paidAt,
                isPendingSync = true
            )

            db.withTransaction {
                db.paymentDao().upsertSinglePayment(
                    PaymentEntity(
                        paymentId = current?.paymentId ?: row.monthlyPaymentId ?: "${row.studentId}_${row.year}_${row.month}",
                        studentId = row.studentId,
                        teacherId = teacherId,
                        year = row.year,
                        month = row.month,
                        amount = money(row.dueAmount),
                        paidAmount = batchPaid,
                        isPaid = batchPaid >= row.dueAmount,
                        paidAt = if (batchPaid >= row.dueAmount) paidAt else null,
                        createdAt = current?.createdAt ?: System.currentTimeMillis(),
                        updatedAt = System.currentTimeMillis()
                    )
                )
                db.paymentTransactionDao().upsert(receipt.toEntity(idempotencyKey))
                db.outboxDao().insertOperation(
                    OutboxEntity(
                        id = UUID.randomUUID().toString(),
                        operationType = "INSERT",
                        entityType = "PAYMENT_TRANSACTION",
                        entityId = transactionId,
                        payload = kotlinx.serialization.json.Json.encodeToString(request),
                        createdAt = System.currentTimeMillis(),
                        status = "PENDING",
                        teacherId = teacherId
                    )
                )
            }
            if (com.example.data.auth.AccountSessionManager.isSessionActive(teacherId)) {
                OutboxSyncScheduler.scheduleSync()
            }
            Result.success(receipt)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun recordGroupPayments(
        groupId: String,
        year: Int,
        month: Int,
        selectedRows: List<PaymentCollectionRow>,
        paymentMethod: String
    ): Result<List<PaymentReceipt>> = withContext(Dispatchers.IO) {
        val user = client.auth.currentUserOrNull()
        val teacherId = SupabaseClientProvider.mockTeacherId ?: user?.id
            ?: return@withContext Result.failure(IllegalStateException("انتهت الجلسة، يرجى تسجيل الدخول مجددًا."))
        val candidates = selectedRows.filter { it.groupId == groupId && it.remainingAmount > 0.0 }
        if (groupId.isBlank() || candidates.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("حدد طالبًا واحدًا على الأقل لديه مبلغ مستحق."))
        }
        if (paymentMethod !in setOf("cash", "bank_transfer", "mobile_wallet", "other")) {
            return@withContext Result.failure(IllegalArgumentException("طريقة الدفع غير مدعومة."))
        }
        if (candidates.map { it.studentId }.distinct().size != candidates.size) {
            return@withContext Result.failure(IllegalArgumentException("تم تكرار طالب في قائمة التحصيل."))
        }

        try {
            val db = DatabaseProvider.getDatabase()
            val batchId = UUID.randomUUID().toString()
            val paidAt = OffsetDateTime.now().toString()
            val receipts = mutableListOf<PaymentReceipt>()
            val items = mutableListOf<PaymentBatchItem>()

            candidates.forEach { row ->
                val current = db.paymentDao().getPaymentForStudentSync(teacherId, row.studentId, year, month)
                val alreadyPaid = maxOf(row.paidAmount, current?.paidAmount ?: 0.0)
                val remaining = money((row.dueAmount - alreadyPaid).coerceAtLeast(0.0))
                if (remaining <= 0.0) return@forEach
                val transactionId = UUID.randomUUID().toString()
                val idem = UUID.randomUUID().toString()
                val totalPaid = money(alreadyPaid + remaining)
                val receipt = PaymentReceipt(
                    transactionId = transactionId,
                    collectionBatchId = batchId,
                    receiptNumber = receiptNumber(transactionId),
                    teacherId = teacherId,
                    studentId = row.studentId,
                    fullName = row.fullName,
                    studentCode = row.studentCode,
                    gradeId = row.gradeId,
                    gradeName = row.gradeName,
                    groupId = row.groupId,
                    groupName = row.groupName,
                    year = year,
                    month = month,
                    dueAmount = money(row.dueAmount),
                    transactionAmount = remaining,
                    totalPaidToDate = totalPaid,
                    currentRemainingAmount = 0.0,
                    balanceAfter = 0.0,
                    paymentMethod = paymentMethod,
                    note = "تحصيل جماعي",
                    paidAt = paidAt,
                    createdAt = paidAt,
                    isPendingSync = true
                )
                receipts += receipt
                items += PaymentBatchItem(
                    studentId = row.studentId,
                    transactionId = transactionId,
                    idempotencyKey = idem,
                    dueAmount = money(row.dueAmount),
                    amount = remaining,
                    paymentMethod = paymentMethod,
                    note = "تحصيل جماعي"
                )
            }
            if (items.isEmpty()) throw IllegalArgumentException("لا يوجد متبقٍ للتحصيل في الطلاب المحددين.")

            val request = RecordLessonPaymentBatchRequest(
                batchId = batchId,
                teacherId = teacherId,
                groupId = groupId,
                year = year,
                month = month,
                items = items
            )

            db.withTransaction {
                receipts.forEach { receipt ->
                    val existing = db.paymentDao().getPaymentForStudentSync(teacherId, receipt.studentId, year, month)
                    db.paymentDao().upsertSinglePayment(
                        PaymentEntity(
                            paymentId = existing?.paymentId ?: "${receipt.studentId}_${year}_${month}",
                            studentId = receipt.studentId,
                            teacherId = teacherId,
                            year = year,
                            month = month,
                            amount = receipt.dueAmount,
                            paidAmount = receipt.totalPaidToDate,
                            isPaid = true,
                            paidAt = paidAt,
                            createdAt = existing?.createdAt ?: System.currentTimeMillis(),
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                    val item = items.first { it.studentId == receipt.studentId }
                    db.paymentTransactionDao().upsert(receipt.toEntity(item.idempotencyKey))
                }
                db.outboxDao().insertOperation(
                    OutboxEntity(
                        id = UUID.randomUUID().toString(),
                        operationType = "BATCH",
                        entityType = "PAYMENT_BATCH",
                        entityId = batchId,
                        payload = kotlinx.serialization.json.Json.encodeToString(request),
                        createdAt = System.currentTimeMillis(),
                        status = "PENDING",
                        teacherId = teacherId
                    )
                )
            }
            if (com.example.data.auth.AccountSessionManager.isSessionActive(teacherId)) {
                OutboxSyncScheduler.scheduleSync()
            }
            Result.success(receipts)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun money(value: Double): Double = round(value * 100.0) / 100.0

    private fun receiptNumber(transactionId: String): String =
        "LP-" + transactionId.replace("-", "").uppercase(Locale.ROOT)

    private fun PaymentReceipt.toEntity(idempotencyKey: String) = PaymentTransactionEntity(
        transactionId = transactionId,
        idempotencyKey = idempotencyKey,
        teacherId = teacherId,
        studentId = studentId,
        studentName = fullName,
        studentCode = studentCode,
        gradeId = gradeId,
        gradeName = gradeName,
        groupId = groupId,
        groupName = groupName,
        year = year,
        month = month,
        dueAmount = dueAmount,
        transactionAmount = transactionAmount,
        totalPaidToDate = totalPaidToDate,
        balanceAfter = balanceAfter,
        paymentMethod = paymentMethod,
        note = note,
        paidAt = paidAt,
        collectionBatchId = collectionBatchId
    )

    private fun PaymentTransactionEntity.toReceipt(isPendingSync: Boolean) = PaymentReceipt(
        transactionId = transactionId,
        collectionBatchId = collectionBatchId,
        receiptNumber = receiptNumber(transactionId),
        teacherId = teacherId,
        studentId = studentId,
        fullName = studentName,
        studentCode = studentCode,
        gradeId = gradeId,
        gradeName = gradeName,
        groupId = groupId,
        groupName = groupName,
        year = year,
        month = month,
        dueAmount = dueAmount,
        transactionAmount = transactionAmount,
        totalPaidToDate = totalPaidToDate,
        currentRemainingAmount = balanceAfter,
        balanceAfter = balanceAfter,
        paymentMethod = paymentMethod,
        note = note,
        paidAt = paidAt,
        createdAt = paidAt,
        isPendingSync = isPendingSync
    )

}
