-- Use the full UUID in a receipt number to avoid truncated-ID collisions.
CREATE OR REPLACE VIEW public.lesson_payment_receipts
WITH (security_invoker=true)
AS
SELECT
  tx.id AS transaction_id,
  tx.collection_batch_id,
  ('LP-'||pg_catalog.upper(replace(tx.id::text,'-',''))) AS receipt_number,
  tx.teacher_id,tx.student_id,s.full_name,s.student_code,s.grade_id,
  gr.name AS grade_name,s.group_id,gp.name AS group_name,
  tx.year,tx.month,
  lp.amount::numeric(12,2) AS due_amount,
  tx.amount::numeric(12,2) AS transaction_amount,
  lp.paid_amount::numeric(12,2) AS total_paid_to_date,
  GREATEST(lp.amount-lp.paid_amount,0)::numeric(12,2) AS current_remaining_amount,
  tx.balance_after,tx.payment_method,tx.note,tx.paid_at,tx.created_at
FROM public.lesson_payment_transactions tx
JOIN public.lesson_payments lp ON lp.id=tx.monthly_payment_id AND lp.teacher_id=tx.teacher_id
JOIN public.students s ON s.id=tx.student_id AND s.teacher_id=tx.teacher_id
LEFT JOIN public.grades gr ON gr.id=s.grade_id AND gr.teacher_id=s.teacher_id
LEFT JOIN public.groups gp ON gp.id=s.group_id AND gp.teacher_id=s.teacher_id
WHERE s.deleted_at IS NULL;
