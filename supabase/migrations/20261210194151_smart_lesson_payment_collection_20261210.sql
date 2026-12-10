-- Smart monthly payment ledger: additive and non-destructive.
ALTER TABLE public.lesson_payment_transactions
  ADD COLUMN IF NOT EXISTS balance_after numeric(12,2),
  ADD COLUMN IF NOT EXISTS collection_batch_id uuid;

DO $$
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM pg_constraint
    WHERE conrelid='public.lesson_payment_transactions'::regclass
      AND conname='lesson_payment_transactions_balance_after_nonnegative'
  ) THEN
    ALTER TABLE public.lesson_payment_transactions
      ADD CONSTRAINT lesson_payment_transactions_balance_after_nonnegative
      CHECK (balance_after IS NULL OR balance_after >= 0);
  END IF;
END;
$$;

CREATE INDEX IF NOT EXISTS lesson_payment_transactions_batch_idx
  ON public.lesson_payment_transactions (teacher_id, collection_batch_id)
  WHERE collection_batch_id IS NOT NULL;

WITH ordered_transactions AS (
  SELECT tx.id,
         GREATEST(
           lp.amount - SUM(tx.amount) OVER (
             PARTITION BY tx.monthly_payment_id
             ORDER BY tx.paid_at, tx.created_at, tx.id
             ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW
           ), 0
         )::numeric(12,2) AS calculated_balance
  FROM public.lesson_payment_transactions tx
  JOIN public.lesson_payments lp ON lp.id=tx.monthly_payment_id
)
UPDATE public.lesson_payment_transactions tx
SET balance_after=ordered_transactions.calculated_balance
FROM ordered_transactions
WHERE tx.id=ordered_transactions.id AND tx.balance_after IS NULL;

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
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
DECLARE
  v_organization_id uuid;
  v_payment public.lesson_payments%ROWTYPE;
  v_transaction public.lesson_payment_transactions%ROWTYPE;
  v_remaining numeric(12,2);
BEGIN
  IF p_transaction_id IS NULL OR p_idempotency_key IS NULL
     OR p_teacher_id IS NULL OR p_student_id IS NULL THEN
    RAISE EXCEPTION 'بيانات عملية التحصيل غير مكتملة.' USING ERRCODE='22023';
  END IF;
  IF p_year IS NULL OR p_month IS NULL OR p_year<2020 OR p_month NOT BETWEEN 1 AND 12 THEN
    RAISE EXCEPTION 'الفترة المالية غير صحيحة.' USING ERRCODE='22023';
  END IF;
  IF p_due_amount IS NULL OR p_amount IS NULL OR p_due_amount<=0 OR p_amount<=0 THEN
    RAISE EXCEPTION 'قيمة الاشتراك والدفعة يجب أن تكون أكبر من صفر.' USING ERRCODE='22023';
  END IF;
  IF p_payment_method IS NULL OR p_payment_method NOT IN ('cash','bank_transfer','mobile_wallet','other') THEN
    RAISE EXCEPTION 'طريقة الدفع غير مدعومة.' USING ERRCODE='22023';
  END IF;
  IF p_note IS NOT NULL AND length(p_note)>500 THEN
    RAISE EXCEPTION 'الملاحظات أطول من الحد المسموح.' USING ERRCODE='22023';
  END IF;

  SELECT s.organization_id INTO v_organization_id
  FROM public.students s
  WHERE s.id=p_student_id AND s.teacher_id=p_teacher_id;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'الطالب غير موجود أو ليس ضمن حساب المدرس.' USING ERRCODE='42501';
  END IF;

  IF NOT (
    (p_teacher_id=(SELECT auth.uid()) AND public.is_active_teacher())
    OR (
      v_organization_id IS NOT NULL
      AND public.has_org_permission(v_organization_id,'record_payments')
      AND p_teacher_id=public.organization_owner_id(v_organization_id)
    )
    OR public.has_active_teacher_secretary_access(p_teacher_id,'record_payments')
  ) THEN
    RAISE EXCEPTION 'ليست لديك صلاحية تسجيل تحصيل لهذا الطالب.' USING ERRCODE='42501';
  END IF;

  PERFORM pg_catalog.pg_advisory_xact_lock(
    pg_catalog.hashtext(p_teacher_id::text),
    pg_catalog.hashtext(p_idempotency_key::text)
  );

  SELECT tx.* INTO v_transaction
  FROM public.lesson_payment_transactions tx
  WHERE tx.teacher_id=p_teacher_id
    AND (tx.id=p_transaction_id OR tx.idempotency_key=p_idempotency_key)
  LIMIT 1;

  IF FOUND THEN
    IF v_transaction.student_id<>p_student_id
       OR v_transaction.year<>p_year
       OR v_transaction.month<>p_month
       OR v_transaction.amount<>p_amount
       OR v_transaction.payment_method<>p_payment_method THEN
      RAISE EXCEPTION 'مفتاح منع التكرار مستخدم لعملية مختلفة.' USING ERRCODE='22023';
    END IF;
    SELECT lp.* INTO v_payment
    FROM public.lesson_payments lp
    WHERE lp.id=v_transaction.monthly_payment_id;
    RETURN pg_catalog.jsonb_build_object(
      'transaction',pg_catalog.to_jsonb(v_transaction),
      'payment',pg_catalog.to_jsonb(v_payment)
    );
  END IF;

  INSERT INTO public.lesson_payments(
    teacher_id,student_id,year,month,amount,paid_amount,is_paid,organization_id
  )
  VALUES(p_teacher_id,p_student_id,p_year,p_month,p_due_amount,0,false,v_organization_id)
  ON CONFLICT(student_id,year,month) DO NOTHING;

  SELECT lp.* INTO v_payment
  FROM public.lesson_payments lp
  WHERE lp.teacher_id=p_teacher_id
    AND lp.student_id=p_student_id
    AND lp.year=p_year
    AND lp.month=p_month
  FOR UPDATE;

  IF NOT FOUND THEN
    RAISE EXCEPTION 'تعذر إنشاء سجل المستحق الشهري.' USING ERRCODE='P0001';
  END IF;

  IF v_payment.amount<=0 OR v_payment.amount<>p_due_amount THEN
    IF v_payment.paid_amount>p_due_amount THEN
      RAISE EXCEPTION 'قيمة الاشتراك أقل من المبلغ المحصل بالفعل.' USING ERRCODE='22023';
    END IF;
    UPDATE public.lesson_payments
    SET amount=p_due_amount,
        is_paid=(paid_amount>=p_due_amount),
        paid_at=CASE WHEN paid_amount>=p_due_amount THEN COALESCE(paid_at,now()) ELSE NULL END,
        organization_id=COALESCE(organization_id,v_organization_id),
        updated_at=now()
    WHERE id=v_payment.id
    RETURNING * INTO v_payment;
  END IF;

  v_remaining:=GREATEST(v_payment.amount-v_payment.paid_amount,0);
  IF p_amount>v_remaining THEN
    RAISE EXCEPTION 'مبلغ الدفعة أكبر من المتبقي المستحق.' USING ERRCODE='22023';
  END IF;

  INSERT INTO public.lesson_payment_transactions(
    id,teacher_id,student_id,monthly_payment_id,organization_id,
    year,month,amount,payment_method,note,idempotency_key,paid_at
  )
  VALUES(
    p_transaction_id,p_teacher_id,p_student_id,v_payment.id,v_payment.organization_id,
    p_year,p_month,p_amount,p_payment_method,NULLIF(btrim(p_note),''),p_idempotency_key,now()
  )
  RETURNING * INTO v_transaction;

  UPDATE public.lesson_payments
  SET paid_amount=paid_amount+p_amount,
      is_paid=(paid_amount+p_amount>=amount),
      paid_at=CASE WHEN paid_amount+p_amount>=amount THEN now() ELSE NULL END,
      updated_at=now()
  WHERE id=v_payment.id
  RETURNING * INTO v_payment;

  v_remaining:=GREATEST(v_payment.amount-v_payment.paid_amount,0);
  UPDATE public.lesson_payment_transactions
  SET balance_after=v_remaining
  WHERE id=v_transaction.id
  RETURNING * INTO v_transaction;

  RETURN pg_catalog.jsonb_build_object(
    'transaction',pg_catalog.to_jsonb(v_transaction),
    'payment',pg_catalog.to_jsonb(v_payment)
  );
END;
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
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
DECLARE
  v_group_organization_id uuid;
  v_group_grade_id uuid;
  v_student_organization_id uuid;
  v_item jsonb;
  v_item_count integer;
  v_unique_students integer;
  v_transaction_id uuid;
  v_idempotency_key uuid;
  v_student_id uuid;
  v_due_amount numeric;
  v_amount numeric;
  v_payment_method text;
  v_note text;
  v_result jsonb;
  v_results jsonb:='[]'::jsonb;
  v_total numeric(14,2):=0;
BEGIN
  IF p_batch_id IS NULL OR p_teacher_id IS NULL OR p_group_id IS NULL THEN
    RAISE EXCEPTION 'بيانات التحصيل الجماعي غير مكتملة.' USING ERRCODE='22023';
  END IF;
  IF p_year IS NULL OR p_month IS NULL OR p_year<2020 OR p_month NOT BETWEEN 1 AND 12 THEN
    RAISE EXCEPTION 'الفترة المالية غير صحيحة.' USING ERRCODE='22023';
  END IF;
  IF p_items IS NULL OR pg_catalog.jsonb_typeof(p_items)<>'array' THEN
    RAISE EXCEPTION 'قائمة التحصيل غير صحيحة.' USING ERRCODE='22023';
  END IF;
  v_item_count:=pg_catalog.jsonb_array_length(p_items);
  IF v_item_count<1 OR v_item_count>500 THEN
    RAISE EXCEPTION 'يجب أن يحتوي التحصيل الجماعي على طالب واحد على الأقل وبحد أقصى 500 طالب.' USING ERRCODE='22023';
  END IF;

  SELECT count(DISTINCT item->>'student_id')::integer INTO v_unique_students
  FROM pg_catalog.jsonb_array_elements(p_items) e(item);
  IF v_unique_students<>v_item_count THEN
    RAISE EXCEPTION 'لا يمكن تكرار الطالب مرتين في عملية التحصيل الجماعي.' USING ERRCODE='22023';
  END IF;

  SELECT g.organization_id,g.grade_id
    INTO v_group_organization_id,v_group_grade_id
  FROM public.groups g
  WHERE g.id=p_group_id AND g.teacher_id=p_teacher_id;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'المجموعة غير موجودة ضمن حساب المدرس.' USING ERRCODE='42501';
  END IF;

  IF NOT (
    (p_teacher_id=(SELECT auth.uid()) AND public.is_active_teacher())
    OR (
      v_group_organization_id IS NOT NULL
      AND public.has_org_permission(v_group_organization_id,'record_payments')
      AND p_teacher_id=public.organization_owner_id(v_group_organization_id)
    )
    OR public.has_active_teacher_secretary_access(p_teacher_id,'record_payments')
  ) THEN
    RAISE EXCEPTION 'ليست لديك صلاحية تسجيل تحصيل لهذه المجموعة.' USING ERRCODE='42501';
  END IF;

  FOR v_item IN
    SELECT item FROM pg_catalog.jsonb_array_elements(p_items) e(item)
    ORDER BY item->>'student_id'
  LOOP
    IF pg_catalog.jsonb_typeof(v_item)<>'object' THEN
      RAISE EXCEPTION 'عنصر غير صالح في قائمة التحصيل.' USING ERRCODE='22023';
    END IF;
    v_student_id:=NULLIF(v_item->>'student_id','')::uuid;
    v_transaction_id:=NULLIF(v_item->>'transaction_id','')::uuid;
    v_idempotency_key:=NULLIF(v_item->>'idempotency_key','')::uuid;
    v_due_amount:=NULLIF(v_item->>'due_amount','')::numeric;
    v_amount:=NULLIF(v_item->>'amount','')::numeric;
    v_payment_method:=NULLIF(v_item->>'payment_method','');
    v_note:=NULLIF(v_item->>'note','');

    IF v_student_id IS NULL OR v_transaction_id IS NULL OR v_idempotency_key IS NULL
       OR v_due_amount IS NULL OR v_amount IS NULL OR v_payment_method IS NULL THEN
      RAISE EXCEPTION 'بيانات دفعة أحد الطلاب غير مكتملة.' USING ERRCODE='22023';
    END IF;

    SELECT s.organization_id INTO v_student_organization_id
    FROM public.students s
    WHERE s.id=v_student_id AND s.teacher_id=p_teacher_id
      AND s.group_id=p_group_id AND s.grade_id=v_group_grade_id
      AND s.deleted_at IS NULL;
    IF NOT FOUND OR v_student_organization_id IS DISTINCT FROM v_group_organization_id THEN
      RAISE EXCEPTION 'أحد الطلاب لا ينتمي إلى المجموعة المحددة أو لم يعد نشطًا.' USING ERRCODE='22023';
    END IF;

    v_result:=public.record_lesson_payment(
      v_transaction_id,v_idempotency_key,p_teacher_id,v_student_id,
      p_year,p_month,v_due_amount,v_amount,v_payment_method,v_note
    );

    UPDATE public.lesson_payment_transactions tx
       SET collection_batch_id=p_batch_id
     WHERE tx.id=v_transaction_id AND tx.teacher_id=p_teacher_id
       AND (tx.collection_batch_id IS NULL OR tx.collection_batch_id=p_batch_id);
    IF NOT FOUND THEN
      RAISE EXCEPTION 'تعذر ربط إيصال أحد الطلاب بعملية التحصيل الجماعي نفسها.' USING ERRCODE='22023';
    END IF;

    v_total:=v_total+v_amount;
    v_results:=v_results||pg_catalog.jsonb_build_array(v_result);
  END LOOP;

  RETURN pg_catalog.jsonb_build_object(
    'batch_id',p_batch_id,'group_id',p_group_id,'year',p_year,'month',p_month,
    'transaction_count',v_item_count,'total_collected',v_total,'results',v_results
  );
END;
$function$;

CREATE OR REPLACE VIEW public.lesson_payment_collection_details
WITH (security_invoker=true)
AS
SELECT
  lp.id AS monthly_payment_id,lp.teacher_id,lp.student_id,
  s.full_name,s.student_code,s.grade_id,gr.name AS grade_name,
  s.group_id,gp.name AS group_name,lp.year,lp.month,
  lp.amount::numeric(12,2) AS due_amount,
  lp.paid_amount::numeric(12,2) AS paid_amount,
  GREATEST(lp.amount-lp.paid_amount,0)::numeric(12,2) AS remaining_amount,
  CASE WHEN lp.amount>0 AND lp.paid_amount>=lp.amount THEN 'PAID'
       WHEN lp.paid_amount>0 THEN 'PARTIAL' ELSE 'UNPAID' END AS payment_status,
  (pg_catalog.date_trunc('month',pg_catalog.make_date(lp.year,lp.month,1)::timestamp)
   < pg_catalog.date_trunc('month',CURRENT_DATE::timestamp)
   AND lp.paid_amount<lp.amount) AS is_overdue,
  COALESCE(tx.transaction_count,0)::integer AS transaction_count,
  COALESCE(tx.transaction_total,0)::numeric(12,2) AS transaction_total,
  (ABS(COALESCE(tx.transaction_total,0)-lp.paid_amount)>0.01) AS has_ledger_mismatch,
  (lp.is_paid AND lp.paid_amount=0) AS has_legacy_status_mismatch
FROM public.lesson_payments lp
JOIN public.students s ON s.id=lp.student_id AND s.teacher_id=lp.teacher_id
LEFT JOIN public.grades gr ON gr.id=s.grade_id AND gr.teacher_id=s.teacher_id
LEFT JOIN public.groups gp ON gp.id=s.group_id AND gp.teacher_id=s.teacher_id
LEFT JOIN (
  SELECT monthly_payment_id,count(*)::integer AS transaction_count,
         sum(amount)::numeric(12,2) AS transaction_total
  FROM public.lesson_payment_transactions GROUP BY monthly_payment_id
) tx ON tx.monthly_payment_id=lp.id
WHERE s.deleted_at IS NULL;

CREATE OR REPLACE VIEW public.lesson_payment_collection_summary
WITH (security_invoker=true)
AS
SELECT
  d.teacher_id,d.grade_id,d.grade_name,d.group_id,d.group_name,d.year,d.month,
  count(*)::integer AS students_count,
  count(*) FILTER(WHERE d.payment_status='PAID')::integer AS fully_paid_count,
  count(*) FILTER(WHERE d.payment_status='PARTIAL')::integer AS partially_paid_count,
  count(*) FILTER(WHERE d.payment_status='UNPAID')::integer AS unpaid_count,
  count(*) FILTER(WHERE d.is_overdue AND d.remaining_amount>0)::integer AS overdue_count,
  sum(d.due_amount)::numeric(14,2) AS total_due,
  sum(d.paid_amount)::numeric(14,2) AS total_paid,
  sum(d.remaining_amount)::numeric(14,2) AS total_remaining
FROM public.lesson_payment_collection_details d
GROUP BY d.teacher_id,d.grade_id,d.grade_name,d.group_id,d.group_name,d.year,d.month;

CREATE OR REPLACE VIEW public.lesson_payment_overdue
WITH (security_invoker=true)
AS
SELECT * FROM public.lesson_payment_collection_details
WHERE is_overdue=true AND remaining_amount>0;

CREATE OR REPLACE VIEW public.lesson_payment_receipts
WITH (security_invoker=true)
AS
SELECT
  tx.id AS transaction_id,tx.collection_batch_id,
  ('LP-'||pg_catalog.upper(pg_catalog.substr(replace(tx.id::text,'-',''),1,12))) AS receipt_number,
  tx.teacher_id,tx.student_id,s.full_name,s.student_code,s.grade_id,gr.name AS grade_name,
  s.group_id,gp.name AS group_name,tx.year,tx.month,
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

REVOKE ALL ON public.lesson_payment_collection_details,
  public.lesson_payment_collection_summary,public.lesson_payment_overdue,
  public.lesson_payment_receipts FROM PUBLIC,anon;
GRANT SELECT ON public.lesson_payment_collection_details,
  public.lesson_payment_collection_summary,public.lesson_payment_overdue,
  public.lesson_payment_receipts TO authenticated;

REVOKE ALL ON FUNCTION public.record_lesson_payment_batch(uuid,uuid,uuid,integer,integer,jsonb) FROM PUBLIC,anon;
GRANT EXECUTE ON FUNCTION public.record_lesson_payment_batch(uuid,uuid,uuid,integer,integer,jsonb) TO authenticated;
REVOKE ALL ON FUNCTION public.record_lesson_payment(uuid,uuid,uuid,uuid,integer,integer,numeric,numeric,text,text) FROM PUBLIC,anon;
GRANT EXECUTE ON FUNCTION public.record_lesson_payment(uuid,uuid,uuid,uuid,integer,integer,numeric,numeric,text,text) TO authenticated;
