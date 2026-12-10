-- Index payment foreign keys and keep privileged RPC implementations out of the exposed schema.
CREATE INDEX IF NOT EXISTS lesson_payment_transactions_monthly_payment_id_idx
  ON public.lesson_payment_transactions (monthly_payment_id);
CREATE INDEX IF NOT EXISTS lesson_payment_transactions_student_teacher_idx
  ON public.lesson_payment_transactions (student_id, teacher_id);

ALTER FUNCTION public.record_lesson_payment(
  uuid,uuid,uuid,uuid,integer,integer,numeric,numeric,text,text
) SET SCHEMA private;
ALTER FUNCTION public.record_lesson_payment_batch(
  uuid,uuid,uuid,integer,integer,jsonb
) SET SCHEMA private;
ALTER FUNCTION public.set_monthly_payment_dues(
  uuid,uuid,integer,integer,jsonb
) SET SCHEMA private;

GRANT USAGE ON SCHEMA private TO authenticated;

REVOKE ALL ON FUNCTION private.record_lesson_payment(
  uuid,uuid,uuid,uuid,integer,integer,numeric,numeric,text,text
) FROM PUBLIC,anon;
GRANT EXECUTE ON FUNCTION private.record_lesson_payment(
  uuid,uuid,uuid,uuid,integer,integer,numeric,numeric,text,text
) TO authenticated;

REVOKE ALL ON FUNCTION private.record_lesson_payment_batch(
  uuid,uuid,uuid,integer,integer,jsonb
) FROM PUBLIC,anon;
GRANT EXECUTE ON FUNCTION private.record_lesson_payment_batch(
  uuid,uuid,uuid,integer,integer,jsonb
) TO authenticated;

REVOKE ALL ON FUNCTION private.set_monthly_payment_dues(
  uuid,uuid,integer,integer,jsonb
) FROM PUBLIC,anon;
GRANT EXECUTE ON FUNCTION private.set_monthly_payment_dues(
  uuid,uuid,integer,integer,jsonb
) TO authenticated;

CREATE OR REPLACE FUNCTION public.record_lesson_payment(
  p_transaction_id uuid,
  p_idempotency_key uuid,
  p_teacher_id uuid,
  p_student_id uuid,
  p_year integer,
  p_month integer,
  p_due_amount numeric,
  p_amount numeric,
  p_payment_method text,
  p_note text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE sql
SECURITY INVOKER
SET search_path TO ''
AS $function$
  SELECT private.record_lesson_payment(
    p_transaction_id,p_idempotency_key,p_teacher_id,p_student_id,
    p_year,p_month,p_due_amount,p_amount,p_payment_method,p_note
  );
$function$;

CREATE OR REPLACE FUNCTION public.record_lesson_payment_batch(
  p_batch_id uuid,
  p_teacher_id uuid,
  p_group_id uuid,
  p_year integer,
  p_month integer,
  p_items jsonb
)
RETURNS jsonb
LANGUAGE sql
SECURITY INVOKER
SET search_path TO ''
AS $function$
  SELECT private.record_lesson_payment_batch(
    p_batch_id,p_teacher_id,p_group_id,p_year,p_month,p_items
  );
$function$;

CREATE OR REPLACE FUNCTION public.set_monthly_payment_dues(
  p_teacher_id uuid,
  p_group_id uuid,
  p_year integer,
  p_month integer,
  p_items jsonb
)
RETURNS jsonb
LANGUAGE sql
SECURITY INVOKER
SET search_path TO ''
AS $function$
  SELECT private.set_monthly_payment_dues(
    p_teacher_id,p_group_id,p_year,p_month,p_items
  );
$function$;

REVOKE ALL ON FUNCTION public.record_lesson_payment(
  uuid,uuid,uuid,uuid,integer,integer,numeric,numeric,text,text
) FROM PUBLIC,anon;
GRANT EXECUTE ON FUNCTION public.record_lesson_payment(
  uuid,uuid,uuid,uuid,integer,integer,numeric,numeric,text,text
) TO authenticated;

REVOKE ALL ON FUNCTION public.record_lesson_payment_batch(
  uuid,uuid,uuid,integer,integer,jsonb
) FROM PUBLIC,anon;
GRANT EXECUTE ON FUNCTION public.record_lesson_payment_batch(
  uuid,uuid,uuid,integer,integer,jsonb
) TO authenticated;

REVOKE ALL ON FUNCTION public.set_monthly_payment_dues(
  uuid,uuid,integer,integer,jsonb
) FROM PUBLIC,anon;
GRANT EXECUTE ON FUNCTION public.set_monthly_payment_dues(
  uuid,uuid,integer,integer,jsonb
) TO authenticated;

NOTIFY pgrst,'reload schema';
