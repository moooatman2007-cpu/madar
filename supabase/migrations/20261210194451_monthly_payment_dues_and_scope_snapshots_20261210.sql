-- Preserve grade/group attribution as it existed when each monthly obligation was created.
ALTER TABLE public.lesson_payments
  ADD COLUMN IF NOT EXISTS group_id uuid,
  ADD COLUMN IF NOT EXISTS grade_id uuid,
  ADD COLUMN IF NOT EXISTS group_name text,
  ADD COLUMN IF NOT EXISTS grade_name text;

CREATE INDEX IF NOT EXISTS lesson_payments_teacher_period_group_idx
  ON public.lesson_payments (teacher_id,year,month,group_id);

CREATE OR REPLACE FUNCTION public.set_lesson_payment_scope_snapshot()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
DECLARE
  v_group_id uuid;
  v_grade_id uuid;
  v_group_name text;
  v_grade_name text;
BEGIN
  SELECT s.group_id,s.grade_id,g.name,gr.name
    INTO v_group_id,v_grade_id,v_group_name,v_grade_name
  FROM public.students s
  LEFT JOIN public.groups g ON g.id=s.group_id AND g.teacher_id=s.teacher_id
  LEFT JOIN public.grades gr ON gr.id=s.grade_id AND gr.teacher_id=s.teacher_id
  WHERE s.id=NEW.student_id AND s.teacher_id=NEW.teacher_id;

  IF NOT FOUND THEN
    RAISE EXCEPTION 'الطالب غير موجود ضمن حساب المدرس.' USING ERRCODE='42501';
  END IF;

  NEW.group_id:=COALESCE(NEW.group_id,v_group_id);
  NEW.grade_id:=COALESCE(NEW.grade_id,v_grade_id);
  NEW.group_name:=COALESCE(NEW.group_name,v_group_name);
  NEW.grade_name:=COALESCE(NEW.grade_name,v_grade_name);
  RETURN NEW;
END;
$function$;

REVOKE ALL ON FUNCTION public.set_lesson_payment_scope_snapshot() FROM PUBLIC,anon,authenticated;
DROP TRIGGER IF EXISTS trg_lesson_payment_scope_snapshot ON public.lesson_payments;
CREATE TRIGGER trg_lesson_payment_scope_snapshot
BEFORE INSERT OR UPDATE OF student_id,teacher_id ON public.lesson_payments
FOR EACH ROW EXECUTE FUNCTION public.set_lesson_payment_scope_snapshot();

UPDATE public.lesson_payments lp
SET group_id=COALESCE(lp.group_id,s.group_id),
    grade_id=COALESCE(lp.grade_id,s.grade_id),
    group_name=COALESCE(lp.group_name,g.name),
    grade_name=COALESCE(lp.grade_name,gr.name)
FROM public.students s
LEFT JOIN public.groups g ON g.id=s.group_id AND g.teacher_id=s.teacher_id
LEFT JOIN public.grades gr ON gr.id=s.grade_id AND gr.teacher_id=s.teacher_id
WHERE lp.student_id=s.id AND lp.teacher_id=s.teacher_id
  AND (lp.group_id IS NULL OR lp.grade_id IS NULL OR lp.group_name IS NULL OR lp.grade_name IS NULL);

CREATE OR REPLACE FUNCTION public.set_monthly_payment_dues(
  p_teacher_id uuid,p_group_id uuid,p_year integer,p_month integer,p_items jsonb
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
  v_student_id uuid;
  v_due_amount numeric;
  v_payment public.lesson_payments%ROWTYPE;
  v_count integer:=0;
  v_total_due numeric(14,2):=0;
BEGIN
  IF p_teacher_id IS NULL OR p_group_id IS NULL THEN
    RAISE EXCEPTION 'بيانات تحديد المجموعة غير مكتملة.' USING ERRCODE='22023';
  END IF;
  IF p_year IS NULL OR p_month IS NULL OR p_year<2020 OR p_month NOT BETWEEN 1 AND 12 THEN
    RAISE EXCEPTION 'الفترة المالية غير صحيحة.' USING ERRCODE='22023';
  END IF;
  IF p_items IS NULL OR pg_catalog.jsonb_typeof(p_items)<>'array' THEN
    RAISE EXCEPTION 'قائمة المستحقات غير صحيحة.' USING ERRCODE='22023';
  END IF;

  v_item_count:=pg_catalog.jsonb_array_length(p_items);
  IF v_item_count<1 OR v_item_count>500 THEN
    RAISE EXCEPTION 'يجب إدخال مستحقات طالب واحد على الأقل وبحد أقصى 500 طالب.' USING ERRCODE='22023';
  END IF;
  SELECT count(DISTINCT item->>'student_id')::integer INTO v_unique_students
  FROM pg_catalog.jsonb_array_elements(p_items) e(item);
  IF v_unique_students<>v_item_count THEN
    RAISE EXCEPTION 'لا يمكن تكرار الطالب مرتين في قائمة المستحقات.' USING ERRCODE='22023';
  END IF;

  SELECT g.organization_id,g.grade_id INTO v_group_organization_id,v_group_grade_id
  FROM public.groups g WHERE g.id=p_group_id AND g.teacher_id=p_teacher_id;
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
    RAISE EXCEPTION 'ليست لديك صلاحية إعداد مستحقات هذه المجموعة.' USING ERRCODE='42501';
  END IF;

  FOR v_item IN
    SELECT item FROM pg_catalog.jsonb_array_elements(p_items) e(item)
    ORDER BY item->>'student_id'
  LOOP
    IF pg_catalog.jsonb_typeof(v_item)<>'object' THEN
      RAISE EXCEPTION 'عنصر غير صالح في قائمة المستحقات.' USING ERRCODE='22023';
    END IF;
    v_student_id:=NULLIF(v_item->>'student_id','')::uuid;
    v_due_amount:=NULLIF(v_item->>'due_amount','')::numeric;
    IF v_student_id IS NULL OR v_due_amount IS NULL OR v_due_amount<=0 THEN
      RAISE EXCEPTION 'يجب إدخال طالب ومبلغ مستحق أكبر من صفر لكل سجل.' USING ERRCODE='22023';
    END IF;

    SELECT s.organization_id INTO v_student_organization_id
    FROM public.students s
    WHERE s.id=v_student_id AND s.teacher_id=p_teacher_id
      AND s.group_id=p_group_id AND s.grade_id=v_group_grade_id
      AND s.deleted_at IS NULL;
    IF NOT FOUND OR v_student_organization_id IS DISTINCT FROM v_group_organization_id THEN
      RAISE EXCEPTION 'أحد الطلاب لا ينتمي إلى المجموعة المحددة أو لم يعد نشطًا.' USING ERRCODE='22023';
    END IF;

    INSERT INTO public.lesson_payments(
      teacher_id,student_id,year,month,amount,paid_amount,is_paid,organization_id
    )
    VALUES(p_teacher_id,v_student_id,p_year,p_month,v_due_amount,0,false,v_student_organization_id)
    ON CONFLICT(student_id,year,month) DO UPDATE
    SET amount=EXCLUDED.amount,
        is_paid=(public.lesson_payments.paid_amount>=EXCLUDED.amount),
        paid_at=CASE
          WHEN public.lesson_payments.paid_amount>=EXCLUDED.amount
          THEN COALESCE(public.lesson_payments.paid_at,now())
          ELSE NULL
        END,
        organization_id=COALESCE(public.lesson_payments.organization_id,EXCLUDED.organization_id),
        updated_at=now()
    WHERE public.lesson_payments.teacher_id=p_teacher_id
      AND public.lesson_payments.paid_amount<=EXCLUDED.amount
    RETURNING * INTO v_payment;

    IF NOT FOUND THEN
      RAISE EXCEPTION 'لا يمكن تخفيض المستحق إلى أقل من المبالغ المحصلة بالفعل.' USING ERRCODE='22023';
    END IF;

    v_count:=v_count+1;
    v_total_due:=v_total_due+v_due_amount;
  END LOOP;

  RETURN pg_catalog.jsonb_build_object(
    'teacher_id',p_teacher_id,'group_id',p_group_id,
    'year',p_year,'month',p_month,'students_count',v_count,'total_due',v_total_due
  );
END;
$function$;

REVOKE ALL ON FUNCTION public.set_monthly_payment_dues(uuid,uuid,integer,integer,jsonb) FROM PUBLIC,anon;
GRANT EXECUTE ON FUNCTION public.set_monthly_payment_dues(uuid,uuid,integer,integer,jsonb) TO authenticated;

CREATE OR REPLACE VIEW public.lesson_payment_collection_details
WITH (security_invoker=true)
AS
SELECT
  lp.id AS monthly_payment_id,lp.teacher_id,lp.student_id,s.full_name,s.student_code,
  COALESCE(lp.grade_id,s.grade_id) AS grade_id,
  COALESCE(lp.grade_name,gr.name) AS grade_name,
  COALESCE(lp.group_id,s.group_id) AS group_id,
  COALESCE(lp.group_name,gp.name) AS group_name,
  lp.year,lp.month,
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
LEFT JOIN public.grades gr ON gr.id=COALESCE(lp.grade_id,s.grade_id) AND gr.teacher_id=s.teacher_id
LEFT JOIN public.groups gp ON gp.id=COALESCE(lp.group_id,s.group_id) AND gp.teacher_id=s.teacher_id
LEFT JOIN (
  SELECT monthly_payment_id,count(*)::integer AS transaction_count,
         sum(amount)::numeric(12,2) AS transaction_total
  FROM public.lesson_payment_transactions GROUP BY monthly_payment_id
) tx ON tx.monthly_payment_id=lp.id
WHERE s.deleted_at IS NULL;

CREATE OR REPLACE VIEW public.lesson_payment_receipts
WITH (security_invoker=true)
AS
SELECT
  tx.id AS transaction_id,tx.collection_batch_id,
  ('LP-'||pg_catalog.upper(replace(tx.id::text,'-',''))) AS receipt_number,
  tx.teacher_id,tx.student_id,s.full_name,s.student_code,
  COALESCE(lp.grade_id,s.grade_id) AS grade_id,
  COALESCE(lp.grade_name,gr.name) AS grade_name,
  COALESCE(lp.group_id,s.group_id) AS group_id,
  COALESCE(lp.group_name,gp.name) AS group_name,
  tx.year,tx.month,
  lp.amount::numeric(12,2) AS due_amount,
  tx.amount::numeric(12,2) AS transaction_amount,
  lp.paid_amount::numeric(12,2) AS total_paid_to_date,
  GREATEST(lp.amount-lp.paid_amount,0)::numeric(12,2) AS current_remaining_amount,
  tx.balance_after,tx.payment_method,tx.note,tx.paid_at,tx.created_at
FROM public.lesson_payment_transactions tx
JOIN public.lesson_payments lp ON lp.id=tx.monthly_payment_id AND lp.teacher_id=tx.teacher_id
JOIN public.students s ON s.id=tx.student_id AND s.teacher_id=tx.teacher_id
LEFT JOIN public.grades gr ON gr.id=COALESCE(lp.grade_id,s.grade_id) AND gr.teacher_id=s.teacher_id
LEFT JOIN public.groups gp ON gp.id=COALESCE(lp.group_id,s.group_id) AND gp.teacher_id=s.teacher_id
WHERE s.deleted_at IS NULL;
