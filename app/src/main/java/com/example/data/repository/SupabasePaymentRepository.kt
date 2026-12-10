package com.example.data.repository

import androidx.room.withTransaction
import com.example.core.model.LessonPayment
import com.example.core.model.SetMonthlyPaymentDuesResponse
import com.example.core.model.SetMonthlyPaymentDuesRequest
import com.example.core.model.RecordLessonPaymentBatchResponse
import com.example.core.model.RecordLessonPaymentBatchRequest
import com.example.core.model.RecordLessonPaymentBatchItem
import com.example.core.model.PaymentReceiptDto
import com.example.core.model.PaymentReceipt
import com.example.core.model.PaymentCollectionDetailDto
import com.example.core.model.PaymentCollectionDetail
import com.example.core.model.PaymentCollectionSummaryDto
import com.example.core.model.PaymentCollectionSummary
import com.example.core.model.MonthlyPaymentDueItem
import com.example.core.model.BatchPaymentResult
import com.example.core.model.BatchPaymentItem
import com.example.core.model.LessonPaymentTransaction
import com.example.core.model.RecordLessonPaymentRequest
import com.example.core.model.RecordLessonPaymentResponse
import com.example.core.model.RecordLessonPaymentResult
import com.example.core.model.SupabaseLessonPaymentDto
import com.example.core.model.SupabaseLessonPaymentTransactionDto
import com.example.core.model.UpsertLessonPaymentRequest
import com.example.data.SupabaseClientProvider
import com.example.data.auth.AccountSessionManager
import com.example.data.local.DatabaseProvider
import com.example.data.local.entity.OutboxEntity
import com.example.data.local.mapper.toDomain
import com.example.data.local.mapper.toEntity
import com.example.data.sync.OutboxSyncScheduler
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.io.IOException
import java.util.UUID

class SupabasePaymentRepository : PaymentRepository {
    private val client = SupabaseClientProvider.client
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }

    override fun getMonthlyPayments(year: Int, month: Int): Flow<List<LessonPayment>> = flow {
        val teacherId = currentTeacherId()
        if (teacherId.isNullOrBlank()) {
            emit(emptyList())
            return@flow
        }
        val db = runCatching { DatabaseProvider.getDatabase() }.getOrNull()
        val cached = db?.paymentDao()?.getPaymentsByMonthSync(teacherId, year, month).orEmpty()
            .map { it.toDomain() }
        if (cached.isNotEmpty()) emit(cached)
        try {
            val remote = client.postgrest["lesson_payments"].select {
                filter {
                    eq("teacher_id", teacherId)
                    eq("year", year)
                    eq("month", month)
                }
            }.decodeList<SupabaseLessonPaymentDto>().map { it.toLessonPayment() }

            if (AccountSessionManager.isSessionActive(teacherId) && db != null) {
                db.withTransaction {
                    db.paymentDao().upsertPayments(remote.map { it.toEntity() })
                }
            }
            val pendingPeriods = pendingPaymentPeriodKeys(teacherId)
            val cachedPending = cached.filter { payment ->
                payment.paymentId.startsWith(LOCAL_PAYMENT_PREFIX) ||
                    pendingPeriods.contains("${payment.studentId}:${payment.year}:${payment.month}") ||
                    pendingPeriods.contains("${payment.studentId}_${payment.year}_${payment.month}")
            }
            val merged = (remote.associateBy { it.studentId to it.year to it.month } +
                cachedPending.associateBy { it.studentId to it.year to it.month }).values.toList()
            emit(merged)
        } catch (_: Exception) {
            if (cached.isEmpty()) emit(emptyList())
        }
    }.flowOn(Dispatchers.IO)

    override suspend fun getMonthlyPaymentsList(year: Int, month: Int): List<LessonPayment> =
        withContext(Dispatchers.IO) {
            val teacherId = currentTeacherId() ?: return@withContext emptyList()
            val db = runCatching { DatabaseProvider.getDatabase() }.getOrNull()
            try {
                val remote = client.postgrest["lesson_payments"].select {
                    filter {
                        eq("teacher_id", teacherId)
                        eq("year", year)
                        eq("month", month)
                    }
                }.decodeList<SupabaseLessonPaymentDto>().map { it.toLessonPayment() }
                if (AccountSessionManager.isSessionActive(teacherId) && db != null) {
                    db.paymentDao().upsertPayments(remote.map { it.toEntity() })
                }
                val pendingPeriods = pendingPaymentPeriodKeys(teacherId)
                val pending = db?.paymentDao()?.getPaymentsByMonthSync(teacherId, year, month)
                    .orEmpty().map { it.toDomain() }.filter { payment ->
                        payment.paymentId.startsWith(LOCAL_PAYMENT_PREFIX) ||
                            pendingPeriods.contains("${payment.studentId}:${payment.year}:${payment.month}") ||
                            pendingPeriods.contains("${payment.studentId}_${payment.year}_${payment.month}")
                    }
                (remote.associateBy { it.studentId to it.year to it.month } +
                    pending.associateBy { it.studentId to it.year to it.month }).values.toList()
            } catch (_: Exception) {
                db?.paymentDao()?.getPaymentsByMonthSync(teacherId, year, month)
                    .orEmpty().map { it.toDomain() }
            }
        }

    override suspend fun getPaymentForStudent(studentId: String, year: Int, month: Int): LessonPayment? =
        withContext(Dispatchers.IO) {
            val teacherId = currentTeacherId() ?: return@withContext null
            val db = runCatching { DatabaseProvider.getDatabase() }.getOrNull()
            try {
                val remote = client.postgrest["lesson_payments"].select {
                    filter {
                        eq("teacher_id", teacherId)
                        eq("student_id", studentId)
                        eq("year", year)
                        eq("month", month)
                    }
                }.decodeSingleOrNull<SupabaseLessonPaymentDto>()?.toLessonPayment()
                val cached = db?.paymentDao()?.getPaymentForStudentSync(teacherId, studentId, year, month)?.toDomain()
                val hasPending = pendingPaymentPeriodKeys(teacherId)
                    .contains("${studentId}:${year}:${month}") ||
                    pendingPaymentPeriodKeys(teacherId).contains(cached?.paymentId)
                if (hasPending && cached != null) return@withContext cached
                if (remote != null && AccountSessionManager.isSessionActive(teacherId) && db != null) {
                    db.paymentDao().upsertSinglePayment(remote.toEntity())
                    return@withContext remote
                }
                cached
            } catch (_: Exception) {
                db?.paymentDao()?.getPaymentForStudentSync(teacherId, studentId, year, month)?.toDomain()
            }
        }

    override suspend fun getPaymentTransactions(
        studentId: String,
        year: Int,
        month: Int
    ): List<LessonPaymentTransaction> = withContext(Dispatchers.IO) {
        val teacherId = currentTeacherId() ?: return@withContext emptyList()
        val db = runCatching { DatabaseProvider.getDatabase() }.getOrNull()
        try {
            val remote = client.postgrest["lesson_payment_transactions"].select {
                filter {
                    eq("teacher_id", teacherId)
                    eq("student_id", studentId)
                    eq("year", year)
                    eq("month", month)
                }
            }.decodeList<SupabaseLessonPaymentTransactionDto>().map { it.toDomain() }
            if (AccountSessionManager.isSessionActive(teacherId) && db != null) {
                db.paymentTransactionDao().upsertAll(remote.map { it.toEntity() })
            }
            val local = db?.paymentTransactionDao()?.getForStudentPeriod(teacherId, studentId, year, month)
                .orEmpty().map { it.toDomain() }
            (remote + local).distinctBy { it.transactionId }.sortedByDescending { it.createdAt }
        } catch (_: Exception) {
            db?.paymentTransactionDao()?.getForStudentPeriod(teacherId, studentId, year, month)
                .orEmpty().map { it.toDomain() }
        }
    }

    override suspend fun setMonthlyPaymentDues(
        groupId: String,
        year: Int,
        month: Int,
        items: List<MonthlyPaymentDueItem>
    ): Result<SetMonthlyPaymentDuesResponse> = withContext(Dispatchers.IO) {
        val teacherId = currentTeacherId()
            ?: return@withContext Result.failure(IllegalStateException("انتهت الجلسة، يرجى تسجيل الدخول مجددًا."))
        val validation = validateMonthlyDues(groupId, year, month, items)
        if (validation != null) return@withContext Result.failure(IllegalArgumentException(validation))
        val db = runCatching { DatabaseProvider.getDatabase() }.getOrNull()
            ?: return@withContext Result.failure(IllegalStateException("قاعدة البيانات المحلية غير جاهزة."))

        val request = SetMonthlyPaymentDuesRequest(
            teacherId = teacherId,
            groupId = groupId,
            year = year,
            month = month,
            items = items
        )
        try {
            val response = client.postgrest.rpc(
                "set_monthly_payment_dues",
                json.encodeToJsonElement(SetMonthlyPaymentDuesRequest.serializer(), request).jsonObject
            ).decodeSingle<SetMonthlyPaymentDuesResponse>()

            val remotePayments = client.postgrest["lesson_payments"].select {
                filter {
                    eq("teacher_id", teacherId)
                    eq("year", year)
                    eq("month", month)
                }
            }.decodeList<SupabaseLessonPaymentDto>().map { it.toLessonPayment() }

            if (AccountSessionManager.isSessionActive(teacherId)) {
                db.withTransaction {
                    db.paymentDao().upsertPayments(remotePayments.map { it.toEntity() })
                }
            }
            Result.success(response)
        } catch (error: Exception) {
            if (!isNetworkFailure(error)) return@withContext Result.failure(error)
            try {
                val now = System.currentTimeMillis()
                val localPayments = mutableListOf<LessonPayment>()
                val written = AccountSessionManager.runIfSessionActive(teacherId) {
                    db.withTransaction {
                        val existing = db.paymentDao().getPaymentsByMonthSync(teacherId, year, month)
                            .map { it.toDomain() }.associateBy { it.studentId }
                        val mapped = items.map { item ->
                            val old = existing[item.studentId]
                            if (old != null && old.paidAmount > item.dueAmount + MONEY_EPSILON) {
                                throw IllegalArgumentException(
                                    "لا يمكن تخفيض مستحق أحد الطلاب إلى أقل من إجمالي ما تم تحصيله."
                                )
                            }
                            val paid = old?.paidAmount ?: 0.0
                            LessonPayment(
                                paymentId = old?.paymentId
                                    ?: (LOCAL_PAYMENT_PREFIX + teacherId + ":" + item.studentId + ":" + year + ":" + month),
                                studentId = item.studentId,
                                teacherId = teacherId,
                                year = year,
                                month = month,
                                amount = item.dueAmount,
                                paidAmount = paid,
                                isPaid = item.dueAmount > 0.0 && paid + MONEY_EPSILON >= item.dueAmount,
                                paidAt = old?.paidAt,
                                createdAt = old?.createdAt ?: now,
                                updatedAt = now
                            )
                        }
                        localPayments.addAll(mapped)
                        db.paymentDao().upsertPayments(mapped.map { it.toEntity() })
                        db.outboxDao().insertOperation(
                            OutboxEntity(
                                id = UUID.randomUUID().toString(),
                                operationType = "RPC",
                                entityType = "PAYMENT_DUES",
                                entityId = groupId + ":" + year + ":" + month,
                                payload = json.encodeToString(SetMonthlyPaymentDuesRequest.serializer(), request),
                                createdAt = now,
                                status = "PENDING",
                                teacherId = teacherId
                            )
                        )
                    }
                    true
                }
                if (written == null) {
                    return@withContext Result.failure(IllegalStateException("انتهت الجلسة، لم يتم حفظ مستحقات المجموعة."))
                }
                OutboxSyncScheduler.scheduleSync()
                Result.success(
                    SetMonthlyPaymentDuesResponse(
                        teacherId = teacherId,
                        groupId = groupId,
                        year = year,
                        month = month,
                        studentsCount = items.size,
                        totalDue = items.sumOf { it.dueAmount }
                    )
                )
            } catch (offlineError: Exception) {
                Result.failure(IllegalStateException("تعذر حفظ مستحقات المجموعة محليًا: " + offlineError.message, offlineError))
            }
        }
    }

    override suspend fun recordBatchPayments(
        groupId: String,
        year: Int,
        month: Int,
        items: List<BatchPaymentItem>
    ): Result<BatchPaymentResult> = withContext(Dispatchers.IO) {
        val teacherId = currentTeacherId()
            ?: return@withContext Result.failure(IllegalStateException("انتهت الجلسة، يرجى تسجيل الدخول مجددًا."))
        val validation = validateBatchPayments(groupId, year, month, items)
        if (validation != null) return@withContext Result.failure(IllegalArgumentException(validation))
        val db = runCatching { DatabaseProvider.getDatabase() }.getOrNull()
            ?: return@withContext Result.failure(IllegalStateException("قاعدة البيانات المحلية غير جاهزة."))

        val batchId = UUID.randomUUID().toString()
        val request = RecordLessonPaymentBatchRequest(
            batchId = batchId,
            teacherId = teacherId,
            groupId = groupId,
            year = year,
            month = month,
            items = items.map { item ->
                RecordLessonPaymentBatchItem(
                    studentId = item.studentId,
                    transactionId = UUID.randomUUID().toString(),
                    idempotencyKey = UUID.randomUUID().toString(),
                    dueAmount = item.dueAmount,
                    amount = item.amount,
                    paymentMethod = item.paymentMethod,
                    note = item.note?.trim()?.takeIf { it.isNotEmpty() }
                )
            }
        )

        try {
            val response = client.postgrest.rpc(
                "record_lesson_payment_batch",
                json.encodeToJsonElement(RecordLessonPaymentBatchRequest.serializer(), request).jsonObject
            ).decodeSingle<RecordLessonPaymentBatchResponse>()
            if (response.results.size != items.size || response.transactionCount != items.size) {
                return@withContext Result.failure(
                    IllegalStateException("لم يؤكد الخادم جميع دفعات المجموعة؛ لم يتم اعتماد النتيجة محليًا.")
                )
            }
            val results = response.results.map { result ->
                RecordLessonPaymentResult(
                    payment = result.payment.toLessonPayment(),
                    transaction = result.transaction.toDomain(),
                    queuedOffline = false
                )
            }
            if (!AccountSessionManager.isSessionActive(teacherId)) {
                return@withContext Result.failure(IllegalStateException("انتهت الجلسة قبل تأكيد التحصيل الجماعي."))
            }
            db.withTransaction {
                items.forEach { item ->
                    db.paymentDao().deleteForStudentPeriod(teacherId, item.studentId, year, month)
                }
                db.paymentDao().upsertPayments(results.map { it.payment.toEntity() })
                db.paymentTransactionDao().upsertAll(results.map { it.transaction.toEntity() })
            }
            Result.success(
                BatchPaymentResult(
                    batchId = response.batchId,
                    groupId = response.groupId,
                    transactionCount = response.transactionCount,
                    totalCollected = response.totalCollected,
                    results = results,
                    queuedOffline = false
                )
            )
        } catch (error: Exception) {
            if (!isNetworkFailure(error)) return@withContext Result.failure(error)
            try {
                val now = System.currentTimeMillis()
                var localResults: List<RecordLessonPaymentResult> = emptyList()
                val written = AccountSessionManager.runIfSessionActive(teacherId) {
                    db.withTransaction {
                        val existing = db.paymentDao().getPaymentsByMonthSync(teacherId, year, month)
                            .map { it.toDomain() }.associateBy { it.studentId }
                        val results = request.items.map { item ->
                            val old = existing[item.studentId]
                            if (old != null && old.amount != item.dueAmount &&
                                old.paidAmount > item.dueAmount + MONEY_EPSILON
                            ) {
                                throw IllegalArgumentException("لا يمكن تخفيض مستحق أحد الطلاب إلى أقل من إجمالي ما تم تحصيله.")
                            }
                            val paidBefore = old?.paidAmount ?: 0.0
                            val remaining = (item.dueAmount - paidBefore).coerceAtLeast(0.0)
                            if (item.amount > remaining + MONEY_EPSILON) {
                                throw IllegalArgumentException("مبلغ إحدى دفعات المجموعة أكبر من المتبقي على الطالب.")
                            }
                            val totalPaid = paidBefore + item.amount
                            val remainingAfter = (item.dueAmount - totalPaid).coerceAtLeast(0.0)
                            val isPaid = item.dueAmount > 0.0 && remainingAfter <= MONEY_EPSILON
                            val payment = LessonPayment(
                                paymentId = old?.paymentId
                                    ?: (LOCAL_PAYMENT_PREFIX + teacherId + ":" + item.studentId + ":" + year + ":" + month),
                                studentId = item.studentId,
                                teacherId = teacherId,
                                year = year,
                                month = month,
                                amount = item.dueAmount,
                                paidAmount = totalPaid,
                                isPaid = isPaid,
                                paidAt = if (isPaid) java.time.OffsetDateTime.now().toString() else null,
                                createdAt = old?.createdAt ?: now,
                                updatedAt = now
                            )
                            val tx = com.example.core.model.LessonPaymentTransaction(
                                transactionId = item.transactionId,
                                teacherId = teacherId,
                                studentId = item.studentId,
                                monthlyPaymentId = payment.paymentId,
                                collectionBatchId = batchId,
                                balanceAfter = remainingAfter,
                                year = year,
                                month = month,
                                amount = item.amount,
                                paymentMethod = item.paymentMethod,
                                note = item.note,
                                idempotencyKey = item.idempotencyKey,
                                paidAt = java.time.OffsetDateTime.now().toString(),
                                createdAt = now
                            )
                            RecordLessonPaymentResult(payment, tx, queuedOffline = true)
                        }
                        localResults = results
                        db.paymentDao().upsertPayments(results.map { it.payment.toEntity() })
                        db.paymentTransactionDao().upsertAll(results.map { it.transaction.toEntity() })
                        db.outboxDao().insertOperation(
                            OutboxEntity(
                                id = UUID.randomUUID().toString(),
                                operationType = "RPC",
                                entityType = "PAYMENT_BATCH",
                                entityId = batchId,
                                payload = json.encodeToString(RecordLessonPaymentBatchRequest.serializer(), request),
                                createdAt = now,
                                status = "PENDING",
                                teacherId = teacherId
                            )
                        )
                    }
                    true
                }
                if (written == null) {
                    return@withContext Result.failure(IllegalStateException("انتهت الجلسة، لم يتم حفظ التحصيل الجماعي."))
                }
                OutboxSyncScheduler.scheduleSync()
                Result.success(
                    BatchPaymentResult(
                        batchId = batchId,
                        groupId = groupId,
                        transactionCount = localResults.size,
                        totalCollected = localResults.sumOf { it.transaction.amount },
                        results = localResults,
                        queuedOffline = true
                    )
                )
            } catch (offlineError: Exception) {
                Result.failure(IllegalStateException("تعذر حفظ التحصيل الجماعي محليًا: " + offlineError.message, offlineError))
            }
        }
    }

    override suspend fun getPaymentCollectionSummary(
        year: Int,
        month: Int,
        groupId: String?,
        gradeId: String?
    ): List<PaymentCollectionSummary> = withContext(Dispatchers.IO) {
        val teacherId = currentTeacherId() ?: return@withContext emptyList()
        try {
            client.postgrest["lesson_payment_collection_summary"].select {
                filter {
                    eq("teacher_id", teacherId)
                    eq("year", year)
                    eq("month", month)
                    if (groupId != null) eq("group_id", groupId)
                    if (gradeId != null) eq("grade_id", gradeId)
                }
            }.decodeList<PaymentCollectionSummaryDto>().map { it.toDomain() }
        } catch (_: Exception) {
            emptyList()
        }
    }

    override suspend fun getPaymentCollectionDetails(
        year: Int,
        month: Int,
        groupId: String?,
        gradeId: String?
    ): List<PaymentCollectionDetail> = withContext(Dispatchers.IO) {
        val teacherId = currentTeacherId() ?: return@withContext emptyList()
        try {
            client.postgrest["lesson_payment_collection_details"].select {
                filter {
                    eq("teacher_id", teacherId)
                    eq("year", year)
                    eq("month", month)
                    if (groupId != null) eq("group_id", groupId)
                    if (gradeId != null) eq("grade_id", gradeId)
                }
            }.decodeList<PaymentCollectionDetailDto>().map { it.toDomain() }
        } catch (_: Exception) {
            emptyList()
        }
    }

    override suspend fun getPaymentReceipts(
        studentId: String,
        year: Int,
        month: Int
    ): List<PaymentReceipt> = withContext(Dispatchers.IO) {
        val teacherId = currentTeacherId() ?: return@withContext emptyList()
        try {
            client.postgrest["lesson_payment_receipts"].select {
                filter {
                    eq("teacher_id", teacherId)
                    eq("student_id", studentId)
                    eq("year", year)
                    eq("month", month)
                }
            }.decodeList<PaymentReceiptDto>().map { it.toDomain() }
                .sortedByDescending { it.paidAt }
        } catch (_: Exception) {
            emptyList()
        }
    }

    override suspend fun recordPayment(
        studentId: String,
        year: Int,
        month: Int,
        dueAmount: Double,
        amount: Double,
        paymentMethod: String,
        note: String?
    ): Result<RecordLessonPaymentResult> = withContext(Dispatchers.IO) {
        val teacherId = currentTeacherId()
            ?: return@withContext Result.failure(IllegalStateException("انتهت الجلسة، يرجى تسجيل الدخول مجددًا."))
        val validation = validatePayment(studentId, year, month, dueAmount, amount, paymentMethod, note)
        if (validation != null) return@withContext Result.failure(IllegalArgumentException(validation))
        val db = runCatching { DatabaseProvider.getDatabase() }.getOrNull()
            ?: return@withContext Result.failure(IllegalStateException("قاعدة البيانات المحلية غير جاهزة؛ لم يتم تسجيل أي دفعة."))

        val now = System.currentTimeMillis()
        val txId = UUID.randomUUID().toString()
        val idempotencyKey = UUID.randomUUID().toString()
        val paidAt = java.time.OffsetDateTime.now().toString()
        val request = RecordLessonPaymentRequest(
            transactionId = txId,
            idempotencyKey = idempotencyKey,
            teacherId = teacherId,
            studentId = studentId,
            year = year,
            month = month,
            dueAmount = dueAmount,
            amount = amount,
            paymentMethod = paymentMethod,
            note = note?.trim()?.takeIf { it.isNotEmpty() }
        )

        try {
            val response = client.postgrest.rpc(
                "record_lesson_payment",
                json.encodeToJsonElement(RecordLessonPaymentRequest.serializer(), request).jsonObject
            ).decodeSingle<RecordLessonPaymentResponse>()
            val payment = response.payment.toLessonPayment()
            val transaction = response.transaction.toDomain()
            if (!AccountSessionManager.isSessionActive(teacherId)) {
                return@withContext Result.failure(IllegalStateException("انتهت الجلسة قبل تأكيد حفظ الدفعة."))
            }
            db.withTransaction {
                db.paymentDao().deleteForStudentPeriod(teacherId, studentId, year, month)
                db.paymentDao().upsertSinglePayment(payment.toEntity())
                db.paymentTransactionDao().upsert(transaction.toEntity())
            }
            Result.success(RecordLessonPaymentResult(payment, transaction, queuedOffline = false))
        } catch (error: Exception) {
            if (!isNetworkFailure(error)) return@withContext Result.failure(error)
            try {
                val old = db.paymentDao().getPaymentForStudentSync(teacherId, studentId, year, month)?.toDomain()
                if (old != null && old.amount != dueAmount && old.paidAmount > dueAmount) {
                    return@withContext Result.failure(IllegalArgumentException("لا يمكن خفض المستحق إلى أقل من إجمالي ما تم تحصيله."))
                }
                val paidBefore = old?.paidAmount ?: 0.0
                val remaining = (dueAmount - paidBefore).coerceAtLeast(0.0)
                if (amount > remaining + MONEY_EPSILON) {
                    return@withContext Result.failure(IllegalArgumentException("مبلغ الدفعة أكبر من المتبقي المستحق."))
                }
                val totalPaid = paidBefore + amount
                val isPaid = totalPaid + MONEY_EPSILON >= dueAmount
                val localPayment = LessonPayment(
                    paymentId = old?.paymentId ?: "$LOCAL_PAYMENT_PREFIX$teacherId:$studentId:$year:$month",
                    studentId = studentId,
                    teacherId = teacherId,
                    year = year,
                    month = month,
                    amount = dueAmount,
                    paidAmount = totalPaid,
                    isPaid = isPaid,
                    paidAt = if (isPaid) paidAt else null,
                    createdAt = old?.createdAt ?: now,
                    updatedAt = now
                )
                val localTransaction = LessonPaymentTransaction(
                    transactionId = txId,
                    teacherId = teacherId,
                    studentId = studentId,
                    monthlyPaymentId = localPayment.paymentId,
                    balanceAfter = (dueAmount - totalPaid).coerceAtLeast(0.0),
                    year = year,
                    month = month,
                    amount = amount,
                    paymentMethod = paymentMethod,
                    note = request.note,
                    idempotencyKey = idempotencyKey,
                    paidAt = paidAt,
                    createdAt = now
                )
                val written = AccountSessionManager.runIfSessionActive(teacherId) {
                    db.withTransaction {
                        db.paymentDao().upsertSinglePayment(localPayment.toEntity())
                        db.paymentTransactionDao().upsert(localTransaction.toEntity())
                        db.outboxDao().insertOperation(
                            OutboxEntity(
                                id = UUID.randomUUID().toString(),
                                operationType = "RPC",
                                entityType = "PAYMENT_TRANSACTION",
                                entityId = "$studentId:$year:$month",
                                payload = json.encodeToString(RecordLessonPaymentRequest.serializer(), request),
                                createdAt = now,
                                status = "PENDING",
                                teacherId = teacherId
                            )
                        )
                    }
                    true
                }
                if (written == null) {
                    return@withContext Result.failure(IllegalStateException("انتهت الجلسة، لم تُحفظ الدفعة."))
                }
                OutboxSyncScheduler.scheduleSync()
                Result.success(RecordLessonPaymentResult(localPayment, localTransaction, queuedOffline = true))
            } catch (offlineError: Exception) {
                Result.failure(IllegalStateException("تعذر حفظ الدفعة محليًا: \${offlineError.message}", offlineError))
            }
        }
    }

    override suspend fun setPaymentStatus(
        studentId: String,
        year: Int,
        month: Int,
        isPaid: Boolean,
        amount: Double
    ): Result<LessonPayment> = withContext(Dispatchers.IO) {
        val teacherId = currentTeacherId()
            ?: return@withContext Result.failure(IllegalStateException("انتهت الجلسة، يرجى تسجيل الدخول مجددًا."))
        val current = getPaymentForStudent(studentId, year, month)
        val due = if (amount > 0.0) amount else current?.amount ?: 0.0
        if (!isPaid && (current?.paidAmount ?: 0.0) > MONEY_EPSILON) {
            return@withContext Result.failure(IllegalStateException("لا يمكن تحويل اشتراك به دفعات مسجلة إلى غير مدفوع أو حذف التحصيل."))
        }
        if (due <= 0.0 || !due.isFinite()) {
            return@withContext Result.failure(IllegalArgumentException("أدخل قيمة الاشتراك أولاً من شاشة الدفع."))
        }
        if (isPaid) {
            val remaining = (due - (current?.paidAmount ?: 0.0)).coerceAtLeast(0.0)
            return@withContext recordPayment(studentId, year, month, due, remaining, "cash")
                .map { it.payment }
        }

        val db = runCatching { DatabaseProvider.getDatabase() }.getOrNull()
            ?: return@withContext Result.failure(IllegalStateException("قاعدة البيانات المحلية غير جاهزة."))
        val now = System.currentTimeMillis()
        val request = UpsertLessonPaymentRequest(
            teacherId = teacherId,
            studentId = studentId,
            year = year,
            month = month,
            amount = due,
            paidAmount = 0.0,
            isPaid = false,
            paidAt = null
        )
        try {
            val dto = client.postgrest["lesson_payments"].upsert(request) {
                onConflict = "student_id,year,month"
                select()
            }.decodeSingle<SupabaseLessonPaymentDto>()
            val payment = dto.toLessonPayment()
            db.paymentDao().upsertSinglePayment(payment.toEntity())
            Result.success(payment)
        } catch (error: Exception) {
            if (!isNetworkFailure(error)) return@withContext Result.failure(error)
            val local = LessonPayment(
                paymentId = current?.paymentId ?: "$LOCAL_PAYMENT_PREFIX$teacherId:$studentId:$year:$month",
                studentId = studentId,
                teacherId = teacherId,
                year = year,
                month = month,
                amount = due,
                paidAmount = 0.0,
                isPaid = false,
                paidAt = null,
                createdAt = current?.createdAt ?: now,
                updatedAt = now
            )
            val written = AccountSessionManager.runIfSessionActive(teacherId) {
                db.withTransaction {
                    db.paymentDao().upsertSinglePayment(local.toEntity())
                    db.outboxDao().insertOperation(
                        OutboxEntity(
                            id = UUID.randomUUID().toString(),
                            operationType = "UPSERT",
                            entityType = "PAYMENT",
                            entityId = "$studentId:$year:$month",
                            payload = json.encodeToString(UpsertLessonPaymentRequest.serializer(), request),
                            createdAt = now,
                            status = "PENDING",
                            teacherId = teacherId
                        )
                    )
                }
                true
            }
            if (written == null) {
                return@withContext Result.failure(IllegalStateException("انتهت الجلسة، لم يتم حفظ قيمة الاشتراك."))
            }
            OutboxSyncScheduler.scheduleSync()
            Result.success(local)
        }
    }

    override suspend fun togglePaymentStatus(
        studentId: String,
        year: Int,
        month: Int,
        amount: Double
    ): Result<LessonPayment> {
        val current = getPaymentForStudent(studentId, year, month)
        if (current?.isPaid == true) {
            return Result.failure(IllegalStateException("الاشتراك مسدد بالكامل. لا يمكن حذف سجل التحصيل آليًا."))
        }
        val due = if (amount > 0.0) amount else current?.amount ?: 0.0
        val remaining = (due - (current?.paidAmount ?: 0.0)).coerceAtLeast(0.0)
        return recordPayment(studentId, year, month, due, remaining, "cash").map { it.payment }
    }

    private suspend fun pendingPaymentPeriodKeys(teacherId: String): Set<String> {
        val db = runCatching { DatabaseProvider.getDatabase() }.getOrNull() ?: return emptySet()
        val operations = runCatching {
            db.outboxDao().getPendingOperationsForTeacher(teacherId)
        }.getOrDefault(emptyList())
        val keys = mutableSetOf<String>()
        operations.forEach { operation ->
            when (operation.entityType.uppercase()) {
                "PAYMENT_TRANSACTION", "PAYMENT" -> keys.add(operation.entityId)
                "PAYMENT_BATCH" -> runCatching {
                    json.decodeFromString<RecordLessonPaymentBatchRequest>(operation.payload)
                }.getOrNull()?.let { batch ->
                    batch.items.forEach { item ->
                        keys.add(item.studentId + ":" + batch.year + ":" + batch.month)
                    }
                }
                "PAYMENT_DUES" -> runCatching {
                    json.decodeFromString<SetMonthlyPaymentDuesRequest>(operation.payload)
                }.getOrNull()?.let { dues ->
                    dues.items.forEach { item ->
                        keys.add(item.studentId + ":" + dues.year + ":" + dues.month)
                    }
                }
            }
        }
        return keys
    }

    private suspend fun currentTeacherId(): String? {
        val user = runCatching { client.auth.currentUserOrNull() }.getOrNull()
        return SupabaseClientProvider.mockTeacherId ?: user?.id
    }

    private fun validateMonthlyDues(
        groupId: String,
        year: Int,
        month: Int,
        items: List<MonthlyPaymentDueItem>
    ): String? {
        if (groupId.isBlank() || year < 2020 || month !in 1..12) return "المجموعة أو الفترة المالية غير صحيحة."
        if (items.isEmpty() || items.size > 500) return "يجب تحديد طالب واحد على الأقل وبحد أقصى 500 طالب."
        if (items.any { it.studentId.isBlank() }) return "توجد بيانات طالب غير مكتملة."
        if (items.map { it.studentId }.distinct().size != items.size) return "لا يمكن تكرار الطالب في قائمة المستحقات."
        if (items.any { !it.dueAmount.isFinite() || it.dueAmount <= 0.0 }) return "قيمة المستحق يجب أن تكون أكبر من صفر لكل طالب."
        return null
    }

    private fun validateBatchPayments(
        groupId: String,
        year: Int,
        month: Int,
        items: List<BatchPaymentItem>
    ): String? {
        if (groupId.isBlank() || year < 2020 || month !in 1..12) return "المجموعة أو الفترة المالية غير صحيحة."
        if (items.isEmpty() || items.size > 500) return "حدد الطلاب الذين دفعوا فقط (من 1 إلى 500 طالب)."
        if (items.any { it.studentId.isBlank() }) return "توجد بيانات طالب غير مكتملة."
        if (items.map { it.studentId }.distinct().size != items.size) return "لا يمكن تسجيل الطالب أكثر من مرة داخل التحصيل الجماعي."
        for (item in items) {
            if (!item.dueAmount.isFinite() || item.dueAmount <= 0.0) return "قيمة الاشتراك غير صحيحة لأحد الطلاب."
            if (!item.amount.isFinite() || item.amount <= 0.0) return "قيمة الدفعة يجب أن تكون أكبر من صفر."
            if (item.amount > item.dueAmount + MONEY_EPSILON) return "مبلغ الدفعة أكبر من قيمة الاشتراك."
            if (item.paymentMethod !in SUPPORTED_PAYMENT_METHODS) return "طريقة الدفع غير مدعومة."
            if ((item.note?.length ?: 0) > 500) return "ملاحظات إحدى الدفعات أطول من الحد المسموح."
        }
        return null
    }

    private fun validatePayment(
        studentId: String,
        year: Int,
        month: Int,
        dueAmount: Double,
        amount: Double,
        paymentMethod: String,
        note: String?
    ): String? {
        if (studentId.isBlank() || year < 2020 || month !in 1..12) return "بيانات الطالب أو الفترة المالية غير صحيحة."
        if (!dueAmount.isFinite() || dueAmount <= 0.0) return "قيمة الاشتراك يجب أن تكون أكبر من صفر."
        if (!amount.isFinite() || amount <= 0.0) return "قيمة الدفعة يجب أن تكون أكبر من صفر."
        if (amount > dueAmount + MONEY_EPSILON) return "مبلغ الدفعة أكبر من قيمة الاشتراك."
        if (paymentMethod !in SUPPORTED_PAYMENT_METHODS) return "طريقة الدفع غير مدعومة."
        if ((note?.length ?: 0) > 500) return "الملاحظات أطول من الحد المسموح."
        return null
    }

    private fun isNetworkFailure(error: Throwable): Boolean {
        var current: Throwable? = error
        while (current != null) {
            if (current is IOException) return true
            current = current.cause
        }
        val message = generateSequence(error) { it.cause }
            .mapNotNull { it.message }
            .joinToString(" ")
            .lowercase()
        if (listOf("permission", "not authorized", "42501", "22023", "23503", "23505", "مبلغ الدفعة", "غير مدعومة", "غير موجود").any(message::contains)) {
            return false
        }
        return listOf(
            "timeout", "unable to resolve host", "failed to connect",
            "network is unreachable", "connection reset", "socket",
            "no address associated", "offline", "unknownhost"
        ).any(message::contains)
    }

    companion object {
        private const val LOCAL_PAYMENT_PREFIX = "offline-payment-"
        private const val MONEY_EPSILON = 0.0001
        private val SUPPORTED_PAYMENT_METHODS = setOf("cash", "bank_transfer", "mobile_wallet", "other")
    }
}
