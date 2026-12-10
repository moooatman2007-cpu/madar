# Madar Smart Payments API

This contract describes the additive payment-ledger schema deployed to the TeacherHub Supabase project.

## Financial rules

- `lesson_payments.amount` is the monthly amount due.
- `lesson_payments.paid_amount` is the sum actually collected.
- Remaining balance is `GREATEST(amount - paid_amount, 0)`.
- Payment status must be derived from the numeric values, not from the legacy `is_paid` flag:
  - `PAID`: paid amount is at least the due amount.
  - `PARTIAL`: paid amount is greater than zero and below the due amount.
  - `UNPAID`: paid amount is zero.
- A month may have more than one transaction. A transaction is immutable history; do not overwrite it with an upsert.
- An amount larger than the remaining balance is rejected.
- Reducing a due amount below the amount already collected is rejected.

## RPC contracts

### Prepare monthly dues for a group

Call `set_monthly_payment_dues` with:

```json
{
  "p_teacher_id": "teacher UUID",
  "p_group_id": "group UUID",
  "p_year": 2026,
  "p_month": 12,
  "p_items": [
    {"student_id": "student UUID", "due_amount": 250}
  ]
}
```

All items must be active students in the selected group and its grade. The function is atomic, accepts 1–500 unique students, creates missing monthly obligations, and safely updates an existing due only when it does not fall below amounts already collected. Students omitted from the list do not receive a new obligation from this call.

The initial group and grade name/ID are snapshotted on the monthly payment so later group transfers or renames do not rewrite historical collection reports.

### Record one transaction

Call `record_lesson_payment` with:

```json
{
  "p_transaction_id": "new transaction UUID",
  "p_idempotency_key": "stable retry UUID",
  "p_teacher_id": "teacher UUID",
  "p_student_id": "student UUID",
  "p_year": 2026,
  "p_month": 12,
  "p_due_amount": 250,
  "p_amount": 100,
  "p_payment_method": "cash",
  "p_note": "optional note"
}
```

Supported payment methods: `cash`, `bank_transfer`, `mobile_wallet`, `other`.

The response contains `transaction` and updated `payment` objects. The transaction includes `balance_after`, the remaining amount immediately after that receipt. For an offline retry, reuse the same transaction ID and idempotency key. Do not generate a new key for a retry.

### Record a group collection

Call `record_lesson_payment_batch` with:

```json
{
  "p_batch_id": "stable batch UUID",
  "p_teacher_id": "teacher UUID",
  "p_group_id": "group UUID",
  "p_year": 2026,
  "p_month": 12,
  "p_items": [
    {
      "student_id": "student UUID",
      "transaction_id": "new transaction UUID",
      "idempotency_key": "stable retry UUID",
      "due_amount": 250,
      "amount": 250,
      "payment_method": "cash",
      "note": "optional note"
    }
  ]
}
```

Only include students who actually paid. Students who did not pay are intentionally omitted and remain outstanding; the batch does not mark every group member as paid. Each included student must still belong to the selected group and grade. The function accepts 1–500 unique students, serializes row locks in a stable order, and commits all transactions or none. Reuse the same batch ID and each item's transaction/idempotency IDs on retries.

## Read models

All views use `security_invoker = true` and are granted to `authenticated` only. Underlying table RLS still applies.

- `lesson_payment_collection_details`: one row per monthly obligation, including due, paid, remaining, status, group/grade snapshots, number and sum of transactions, and integrity flags.
- `lesson_payment_collection_summary`: aggregates by teacher, grade, group, year, and month; includes student counts, fully/partially/unpaid counts, overdue count, total due, collected, and remaining.
- `lesson_payment_overdue`: outstanding balances for months before the current calendar month.
- `lesson_payment_receipts`: one row per transaction, with a unique full-UUID receipt number, transaction amount, payment method, note, historical `balance_after`, and current remaining amount.

## Android Offline-First integration requirements

1. Add a Room transaction entity and DAO; never model multiple payments as one boolean.
2. Store each receipt locally and enqueue a dedicated outbox operation. Keep transaction ID, idempotency key, and batch ID stable across retry attempts.
3. Sync the outbox operation through the RPC above. Do not sync new transactions by upserting `lesson_payments`.
4. After a successful RPC response, reconcile the monthly payment aggregate and transaction in Room in one Room transaction.
5. For the group collection UI, show all monthly obligations first, allow the teacher to select only students who paid, and send only those selected students to the batch RPC.
6. Generate the downloadable/shareable receipt PDF from `lesson_payment_receipts`; use `balance_after` for the historical receipt balance and label `current_remaining_amount` as the current balance.
7. Use the detail/summary/overdue views for student arrears and group/grade/month reports. Treat `has_legacy_status_mismatch` and `has_ledger_mismatch` as data-review flags; do not silently fabricate historical transactions.

## Compatibility and rollout notes

- Existing monthly payment and transaction rows were preserved.
- Legacy rows where `is_paid = true` but `paid_amount = 0` remain flagged for review. They were not converted into invented receipts.
- The public RPC signatures remain stable; privileged implementations are stored in the non-exposed `private` schema.
- These APIs are now available in production, but the Android screen/repository integration is a separate client-code change. Do not present the feature as end-to-end complete until the Android integration and tests are merged.
