-- Payment reporting and receipt views are read-only API surfaces.
-- Writes must go through the authenticated, tenant-scoped payment RPCs.
REVOKE ALL PRIVILEGES ON TABLE public.lesson_payment_collection_details FROM PUBLIC, anon, authenticated;
REVOKE ALL PRIVILEGES ON TABLE public.lesson_payment_receipts FROM PUBLIC, anon, authenticated;

GRANT SELECT ON TABLE public.lesson_payment_collection_details TO authenticated;
GRANT SELECT ON TABLE public.lesson_payment_receipts TO authenticated;
