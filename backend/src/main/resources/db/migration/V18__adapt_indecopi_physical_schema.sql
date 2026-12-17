/*
 * IDENTIPAT-IA — V18 — C.3 CONSOLIDATED IMPLEMENTATION
 * Static-reviewed SQL only. Flyway migration; do not execute outside the
 * authorized D runner and a genuinely new, isolated database.
 * C.2 guard/allowlist and C.1 transformation are one Flyway transaction.
 * No BEGIN/COMMIT, transaction control, bypass, broad delete, TRUNCATE, or
 * sequence reset. Failure in any block must roll back the complete migration.
 * Requires the C.2 provisioning contract documented in the C implementation
 * report and C.1 empty-table precondition. PostgreSQL execution is pending E.
 */
DO $c2_guard_and_remove$
DECLARE
  v_mode text;
  v_provision_id uuid;
  v_expected_database text;
  v_expected_addr text;
  v_expected_port integer;
  v_provision_started_at timestamptz;
  v_identity_seq regclass;
  v_seq_name text;
  v_seq_start bigint;
  v_seq_increment bigint;
  v_seq_min bigint;
  v_seq_max bigint;
  v_seq_cache bigint;
  v_seq_cycle boolean;
  v_last_value bigint;
  v_is_called boolean;
  v_bad bigint;
  v_rows bigint;
  v_table text;
  v_v1_created timestamptz;
  v_v1_activated timestamptz;
  v_v1_retired timestamptz;
  v_v2_created timestamptz;
  v_v2_activated timestamptz;
  v_v2_retired timestamptz;
BEGIN
  IF session_user <> current_user THEN
    RAISE EXCEPTION 'C.2: se requiere sesión directa del migrador, sin SET ROLE';
  END IF;
  IF pg_catalog.pg_is_in_recovery()
     OR current_setting('server_version_num')::integer < 160000
     OR current_setting('server_version_num')::integer >= 170000 THEN
    RAISE EXCEPTION 'C.2: destino no es PostgreSQL 16 primario';
  END IF;
  BEGIN
    v_mode := current_setting('identipat.provisioning_mode', true);
    v_provision_id := NULLIF(current_setting('identipat.provisioning_id', true), '')::uuid;
    v_expected_database := NULLIF(current_setting('identipat.expected_database', true), '');
    v_expected_addr := NULLIF(current_setting('identipat.expected_server_addr', true), '');
    v_expected_port := NULLIF(current_setting('identipat.expected_server_port', true), '')::integer;
    v_provision_started_at := NULLIF(current_setting('identipat.provisioning_started_at', true), '')::timestamptz;
  EXCEPTION WHEN OTHERS THEN
    RAISE EXCEPTION 'C.2: contrato de aprovisionamiento ausente o mal formado';
  END;
  IF v_mode IS DISTINCT FROM 'NEW_ISOLATED_DB'
     OR v_provision_id IS NULL
     OR v_provision_id = '00000000-0000-0000-0000-000000000000'::uuid
     OR v_expected_database IS DISTINCT FROM current_database()
     OR v_expected_addr IS NULL
     OR inet_server_addr() IS NULL
     OR v_expected_addr IS DISTINCT FROM inet_server_addr()::text
     OR v_expected_port IS NULL
     OR inet_server_port() IS NULL
     OR v_expected_port IS DISTINCT FROM inet_server_port()
     OR v_provision_started_at IS NULL
     OR v_provision_started_at > clock_timestamp()
     OR current_database() IN ('template0','template1') THEN
    RAISE EXCEPTION 'C.2: destino o autorización de aprovisionamiento no coinciden';
  END IF;
  IF to_regnamespace('"USR_IDENTIPAT_IA"') IS NOT NULL THEN
    RAISE EXCEPTION 'C.2: existe colisión con el esquema destino';
  END IF;
  IF to_regclass('public.flyway_schema_history') IS NULL THEN
    RAISE EXCEPTION 'C.2: historial Flyway esperado no existe en public';
  END IF;

  -- Serializa migraciones y protege las 19 tablas antes de inspeccionar datos.
  EXECUTE 'LOCK TABLE public.flyway_schema_history, public.users, public.standard_sessions, public.consent_events, public.analyses, public.analysis_inputs, public.ai_invocations, public.analysis_results, public.report_disclaimers, public.analysis_report_contexts, public.protection_guide_version_counters, public.protection_guides, public.guidance_views, public.legal_document_history, public.legal_document, public.user_terms_acceptances, public.analysis_admissions, public.analysis_idempotency_keys, public.analysis_pdf_documents, public.analysis_image_documents IN ACCESS EXCLUSIVE MODE';

  WITH expected(name,column_count) AS (VALUES
    ('users', 15),
    ('standard_sessions', 10),
    ('consent_events', 8),
    ('analyses', 17),
    ('analysis_inputs', 6),
    ('ai_invocations', 28),
    ('analysis_results', 4),
    ('report_disclaimers', 14),
    ('analysis_report_contexts', 4),
    ('protection_guide_version_counters', 2),
    ('protection_guides', 16),
    ('guidance_views', 5),
    ('legal_document_history', 4),
    ('legal_document', 7),
    ('user_terms_acceptances', 6),
    ('analysis_admissions', 10),
    ('analysis_idempotency_keys', 15),
    ('analysis_pdf_documents', 6),
    ('analysis_image_documents', 11)
  )
  SELECT count(*) INTO v_bad
  FROM expected e
  LEFT JOIN pg_class c ON c.relnamespace='public'::regnamespace AND c.relname=e.name
  WHERE c.oid IS NULL OR c.relkind <> 'r'
     OR (SELECT count(*) FROM pg_attribute a WHERE a.attrelid=c.oid AND a.attnum>0 AND NOT a.attisdropped) <> e.column_count;
  IF v_bad <> 0 THEN RAISE EXCEPTION 'C.2: inventario o columnas fuente no coinciden'; END IF;

  -- Firma exacta de nombres, tipos (incluye typmod) y nulabilidad de 188 columnas.
  WITH expected(table_name,column_name,type_name,typmod,not_null) AS (VALUES
    ('users','user_id','bigint',-1, TRUE),
    ('users','password','character varying',259, FALSE),
    ('users','first_name','character varying',259, FALSE),
    ('users','paternal_last_name','character varying',259, FALSE),
    ('users','maternal_last_name','character varying',259, FALSE),
    ('users','doi','character varying',259, TRUE),
    ('users','doi_type','character varying',259, FALSE),
    ('users','birth_date','date',-1, FALSE),
    ('users','gender','character varying',259, FALSE),
    ('users','email','character varying',259, FALSE),
    ('users','mobile_phone','character varying',259, FALSE),
    ('users','user_type','character varying',259, FALSE),
    ('users','profession','character varying',259, FALSE),
    ('users','status','character varying',5, TRUE),
    ('users','creation_date','timestamp without time zone',6, FALSE),
    ('standard_sessions','session_id','uuid',-1, TRUE),
    ('standard_sessions','user_id','bigint',-1, TRUE),
    ('standard_sessions','token_hash','bytea',-1, TRUE),
    ('standard_sessions','status','character varying',20, TRUE),
    ('standard_sessions','last_activity_at','timestamp with time zone',-1, TRUE),
    ('standard_sessions','expires_at','timestamp with time zone',-1, TRUE),
    ('standard_sessions','absolute_expires_at','timestamp with time zone',-1, TRUE),
    ('standard_sessions','closed_at','timestamp with time zone',-1, FALSE),
    ('standard_sessions','close_reason','character varying',36, FALSE),
    ('standard_sessions','created_at','timestamp with time zone',-1, TRUE),
    ('consent_events','consent_event_id','uuid',-1, TRUE),
    ('consent_events','session_id','uuid',-1, TRUE),
    ('consent_events','user_id','bigint',-1, TRUE),
    ('consent_events','consent_version','character varying',132, TRUE),
    ('consent_events','consent_document_hash','character varying',68, TRUE),
    ('consent_events','decision','character varying',20, TRUE),
    ('consent_events','source','character varying',36, FALSE),
    ('consent_events','decided_at','timestamp with time zone',-1, TRUE),
    ('analyses','analysis_id','uuid',-1, TRUE),
    ('analyses','user_id','bigint',-1, TRUE),
    ('analyses','session_id','uuid',-1, FALSE),
    ('analyses','consent_event_id','uuid',-1, FALSE),
    ('analyses','input_type','character varying',20, TRUE),
    ('analyses','status','character varying',24, TRUE),
    ('analyses','started_at','timestamp with time zone',-1, FALSE),
    ('analyses','completed_at','timestamp with time zone',-1, FALSE),
    ('analyses','failed_at','timestamp with time zone',-1, FALSE),
    ('analyses','updated_at','timestamp with time zone',-1, TRUE),
    ('analyses','failure_code','character varying',68, FALSE),
    ('analyses','failure_message','character varying',516, FALSE),
    ('analyses','next_attempt_at','timestamp with time zone',-1, FALSE),
    ('analyses','lease_owner','character varying',84, FALSE),
    ('analyses','lease_until','timestamp with time zone',-1, FALSE),
    ('analyses','terms_acceptance_id','uuid',-1, FALSE),
    ('analyses','created_at','timestamp with time zone',-1, TRUE),
    ('analysis_inputs','analysis_id','uuid',-1, TRUE),
    ('analysis_inputs','original_text','text',-1, FALSE),
    ('analysis_inputs','processed_text','text',-1, FALSE),
    ('analysis_inputs','source_metadata','jsonb',-1, TRUE),
    ('analysis_inputs','processed_at','timestamp with time zone',-1, FALSE),
    ('analysis_inputs','created_at','timestamp with time zone',-1, TRUE),
    ('ai_invocations','invocation_id','uuid',-1, TRUE),
    ('ai_invocations','analysis_id','uuid',-1, TRUE),
    ('ai_invocations','attempt_number','integer',-1, TRUE),
    ('ai_invocations','status','character varying',24, TRUE),
    ('ai_invocations','provider','character varying',68, FALSE),
    ('ai_invocations','model','character varying',259, FALSE),
    ('ai_invocations','provider_request_id','character varying',259, FALSE),
    ('ai_invocations','prompt_id','character varying',132, TRUE),
    ('ai_invocations','prompt_version','character varying',68, TRUE),
    ('ai_invocations','template_hash','character varying',68, TRUE),
    ('ai_invocations','rendered_hash','character varying',68, TRUE),
    ('ai_invocations','rendered_prompt_snapshot','text',-1, TRUE),
    ('ai_invocations','output_schema_id','character varying',132, TRUE),
    ('ai_invocations','output_schema_version','character varying',68, TRUE),
    ('ai_invocations','request_parameters','jsonb',-1, FALSE),
    ('ai_invocations','raw_provider_response','jsonb',-1, FALSE),
    ('ai_invocations','structured_provider_response','jsonb',-1, FALSE),
    ('ai_invocations','input_tokens','bigint',-1, FALSE),
    ('ai_invocations','output_tokens','bigint',-1, FALSE),
    ('ai_invocations','total_tokens','bigint',-1, FALSE),
    ('ai_invocations','token_usage','jsonb',-1, FALSE),
    ('ai_invocations','latency_ms','bigint',-1, FALSE),
    ('ai_invocations','finish_reason','character varying',259, FALSE),
    ('ai_invocations','error_code','character varying',68, FALSE),
    ('ai_invocations','error_message','character varying',516, FALSE),
    ('ai_invocations','retryable','boolean',-1, FALSE),
    ('ai_invocations','completed_at','timestamp with time zone',-1, FALSE),
    ('ai_invocations','created_at','timestamp with time zone',-1, TRUE),
    ('analysis_results','analysis_id','uuid',-1, TRUE),
    ('analysis_results','schema_version','character varying',132, TRUE),
    ('analysis_results','result_json','jsonb',-1, TRUE),
    ('analysis_results','created_at','timestamp with time zone',-1, TRUE),
    ('report_disclaimers','disclaimer_id','uuid',-1, TRUE),
    ('report_disclaimers','version','bigint',-1, TRUE),
    ('report_disclaimers','title','character varying',124, TRUE),
    ('report_disclaimers','content','text',-1, TRUE),
    ('report_disclaimers','content_sha256','character',68, TRUE),
    ('report_disclaimers','status','character varying',20, TRUE),
    ('report_disclaimers','created_source','character varying',20, TRUE),
    ('report_disclaimers','created_by','bigint',-1, FALSE),
    ('report_disclaimers','updated_by','bigint',-1, FALSE),
    ('report_disclaimers','updated_at','timestamp with time zone',-1, FALSE),
    ('report_disclaimers','activated_by','bigint',-1, FALSE),
    ('report_disclaimers','activated_at','timestamp with time zone',-1, FALSE),
    ('report_disclaimers','retired_at','timestamp with time zone',-1, FALSE),
    ('report_disclaimers','created_at','timestamp with time zone',-1, TRUE),
    ('analysis_report_contexts','analysis_id','uuid',-1, TRUE),
    ('analysis_report_contexts','disclaimer_id','uuid',-1, TRUE),
    ('analysis_report_contexts','report_version','character varying',68, TRUE),
    ('analysis_report_contexts','created_at','timestamp with time zone',-1, TRUE),
    ('protection_guide_version_counters','protection_type','character varying',44, TRUE),
    ('protection_guide_version_counters','next_version','bigint',-1, TRUE),
    ('protection_guides','guide_id','uuid',-1, TRUE),
    ('protection_guides','protection_type','character varying',44, TRUE),
    ('protection_guides','version','bigint',-1, TRUE),
    ('protection_guides','status','character varying',20, TRUE),
    ('protection_guides','short_description','character varying',244, TRUE),
    ('protection_guides','next_steps_content_html','text',-1, TRUE),
    ('protection_guides','content_sha256','character',68, TRUE),
    ('protection_guides','created_source','character varying',20, TRUE),
    ('protection_guides','created_by','bigint',-1, FALSE),
    ('protection_guides','updated_by','bigint',-1, FALSE),
    ('protection_guides','updated_at','timestamp with time zone',-1, FALSE),
    ('protection_guides','activated_by','bigint',-1, FALSE),
    ('protection_guides','activated_at','timestamp with time zone',-1, FALSE),
    ('protection_guides','retired_at','timestamp with time zone',-1, FALSE),
    ('protection_guides','last_verified_at','timestamp with time zone',-1, FALSE),
    ('protection_guides','created_at','timestamp with time zone',-1, TRUE),
    ('guidance_views','guidance_view_id','uuid',-1, TRUE),
    ('guidance_views','analysis_id','uuid',-1, TRUE),
    ('guidance_views','protection_type','character varying',44, TRUE),
    ('guidance_views','guide_version','bigint',-1, TRUE),
    ('guidance_views','first_viewed_at','timestamp with time zone',-1, TRUE),
    ('legal_document_history','content_sha256','character',68, TRUE),
    ('legal_document_history','title','character varying',259, TRUE),
    ('legal_document_history','content_html','text',-1, TRUE),
    ('legal_document_history','captured_at','timestamp with time zone',-1, TRUE),
    ('legal_document','document_id','uuid',-1, TRUE),
    ('legal_document','singleton_key','smallint',-1, TRUE),
    ('legal_document','title','character varying',259, TRUE),
    ('legal_document','content_html','text',-1, TRUE),
    ('legal_document','content_sha256','character',68, TRUE),
    ('legal_document','updated_by','bigint',-1, FALSE),
    ('legal_document','updated_at','timestamp with time zone',-1, TRUE),
    ('user_terms_acceptances','acceptance_id','uuid',-1, TRUE),
    ('user_terms_acceptances','user_id','bigint',-1, TRUE),
    ('user_terms_acceptances','accepted_content_sha256','character',68, TRUE),
    ('user_terms_acceptances','accepted_document_updated_at','timestamp with time zone',-1, TRUE),
    ('user_terms_acceptances','accepted_at','timestamp with time zone',-1, TRUE),
    ('user_terms_acceptances','source','character varying',36, TRUE),
    ('analysis_admissions','admission_id','uuid',-1, TRUE),
    ('analysis_admissions','user_id','bigint',-1, TRUE),
    ('analysis_admissions','analysis_id','uuid',-1, FALSE),
    ('analysis_admissions','input_type','character varying',20, TRUE),
    ('analysis_admissions','actor_mode','character varying',28, TRUE),
    ('analysis_admissions','state','character varying',20, TRUE),
    ('analysis_admissions','reserved_at','timestamp with time zone',-1, TRUE),
    ('analysis_admissions','expires_at','timestamp with time zone',-1, TRUE),
    ('analysis_admissions','accepted_at','timestamp with time zone',-1, FALSE),
    ('analysis_admissions','released_at','timestamp with time zone',-1, FALSE),
    ('analysis_idempotency_keys','idempotency_id','uuid',-1, TRUE),
    ('analysis_idempotency_keys','user_id','bigint',-1, TRUE),
    ('analysis_idempotency_keys','actor_mode','character varying',28, TRUE),
    ('analysis_idempotency_keys','session_id','uuid',-1, FALSE),
    ('analysis_idempotency_keys','key_digest','character varying',68, TRUE),
    ('analysis_idempotency_keys','payload_digest','character varying',68, TRUE),
    ('analysis_idempotency_keys','input_type','character varying',20, TRUE),
    ('analysis_idempotency_keys','state','character varying',20, TRUE),
    ('analysis_idempotency_keys','claim_token','uuid',-1, FALSE),
    ('analysis_idempotency_keys','analysis_id','uuid',-1, FALSE),
    ('analysis_idempotency_keys','updated_at','timestamp with time zone',-1, TRUE),
    ('analysis_idempotency_keys','claim_expires_at','timestamp with time zone',-1, FALSE),
    ('analysis_idempotency_keys','accepted_at','timestamp with time zone',-1, FALSE),
    ('analysis_idempotency_keys','expires_at','timestamp with time zone',-1, TRUE),
    ('analysis_idempotency_keys','created_at','timestamp with time zone',-1, TRUE),
    ('analysis_pdf_documents','analysis_id','uuid',-1, TRUE),
    ('analysis_pdf_documents','content','bytea',-1, TRUE),
    ('analysis_pdf_documents','media_type','character varying',104, TRUE),
    ('analysis_pdf_documents','size_bytes','bigint',-1, TRUE),
    ('analysis_pdf_documents','sha256','character varying',68, TRUE),
    ('analysis_pdf_documents','created_at','timestamp with time zone',-1, TRUE),
    ('analysis_image_documents','analysis_id','uuid',-1, TRUE),
    ('analysis_image_documents','content','bytea',-1, TRUE),
    ('analysis_image_documents','media_type','character varying',104, TRUE),
    ('analysis_image_documents','size_bytes','bigint',-1, TRUE),
    ('analysis_image_documents','sha256','character varying',68, TRUE),
    ('analysis_image_documents','original_sha256','character varying',68, TRUE),
    ('analysis_image_documents','original_size_bytes','bigint',-1, TRUE),
    ('analysis_image_documents','width','integer',-1, TRUE),
    ('analysis_image_documents','height','integer',-1, TRUE),
    ('analysis_image_documents','normalization_version','character varying',36, TRUE),
    ('analysis_image_documents','created_at','timestamp with time zone',-1, TRUE)
  ),
  actual AS (
    SELECT c.relname AS table_name,a.attname AS column_name,a.atttypid,a.atttypmod,a.attnotnull
    FROM pg_class c JOIN pg_attribute a ON a.attrelid=c.oid
    WHERE c.relnamespace='public'::regnamespace AND c.relname IN ('ai_invocations', 'analyses', 'analysis_admissions', 'analysis_idempotency_keys', 'analysis_image_documents', 'analysis_inputs', 'analysis_pdf_documents', 'analysis_report_contexts', 'analysis_results', 'consent_events', 'guidance_views', 'legal_document', 'legal_document_history', 'protection_guide_version_counters', 'protection_guides', 'report_disclaimers', 'standard_sessions', 'user_terms_acceptances', 'users')
      AND a.attnum>0 AND NOT a.attisdropped
  )
  SELECT count(*) INTO v_bad FROM expected e LEFT JOIN actual a USING(table_name,column_name)
  WHERE a.column_name IS NULL OR a.atttypid <> to_regtype(e.type_name)::oid
     OR a.atttypmod <> e.typmod OR a.attnotnull <> e.not_null;
  IF v_bad <> 0 THEN RAISE EXCEPTION 'C.2: firma de columnas fuente presenta deriva'; END IF;

  -- V1-V17 solo declaran DEFAULT 1 en legal_document; IDENTITY se valida aparte.
  SELECT count(*) INTO v_bad FROM pg_attrdef d JOIN pg_class c ON c.oid=d.adrelid
  WHERE c.relnamespace='public'::regnamespace AND c.relname IN ('ai_invocations', 'analyses', 'analysis_admissions', 'analysis_idempotency_keys', 'analysis_image_documents', 'analysis_inputs', 'analysis_pdf_documents', 'analysis_report_contexts', 'analysis_results', 'consent_events', 'guidance_views', 'legal_document', 'legal_document_history', 'protection_guide_version_counters', 'protection_guides', 'report_disclaimers', 'standard_sessions', 'user_terms_acceptances', 'users');
  IF v_bad <> 1 OR
     (SELECT pg_get_expr(d.adbin,d.adrelid) FROM pg_attrdef d
      WHERE d.adrelid='public.legal_document'::regclass
        AND d.adnum=(SELECT a.attnum FROM pg_attribute a
          WHERE a.attrelid='public.legal_document'::regclass AND a.attname='singleton_key'))
       IS DISTINCT FROM '1' THEN
    RAISE EXCEPTION 'C.2: defaults funcionales fuente presentan deriva';
  END IF;

  IF (SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
      WHERE n.nspname='public' AND c.relkind IN ('r','p','S','v','m','f')) <> 22 THEN
    RAISE EXCEPTION 'C.2: relaciones inesperadas o faltantes en public';
  END IF;

  WITH expected(installed_rank,version,script,checksum) AS (VALUES
    (1, '1', 'V1__baseline_schema.sql', -999498774),
    (2, '2', 'V2__standard_sessions_and_consent.sql', 1436777528),
    (3, '3', 'V3__analysis_domain.sql', 953931305),
    (4, '4', 'V4__admin_analysis_access.sql', -1376237713),
    (5, '5', 'V5__diagnostic_reporting.sql', -225169892),
    (6, '6', 'V6__protection_guidance_catalog.sql', 776596063),
    (7, '7', 'V7__seed_protection_guidance_catalog.sql', -1584092123),
    (8, '8', 'V8__guidance_views.sql', 1818428895),
    (9, '9', 'V9__persistent_user_consent.sql', -423815597),
    (10, '10', 'V10__analysis_admissions.sql', -2035956771),
    (11, '11', 'V11__analysis_idempotency.sql', 1540314381),
    (12, '12', 'V12__analysis_idempotency_claim_retention.sql', -1964629031),
    (13, '13', 'V13__drop_users_phone.sql', 601543764),
    (14, '14', 'V14__allow_diagnostic_report_v1_1.sql', 375497664),
    (15, '15', 'V15__analysis_pdf_documents.sql', 2018046065),
    (16, '16', 'V16__analysis_image_documents.sql', 541671683),
    (17, '17', 'V17__version_initial_report_content.sql', 1184384498)
  ),
  diff AS (
    SELECT 1 FROM expected e FULL JOIN public.flyway_schema_history h ON h.version=e.version
    WHERE e.version IS NULL OR h.version IS NULL
       OR h.installed_rank <> e.installed_rank
       OR h.script IS DISTINCT FROM e.script
       OR h.checksum IS DISTINCT FROM e.checksum
       OR h.type IS DISTINCT FROM 'SQL'
       OR h.success IS DISTINCT FROM TRUE
       OR h.installed_by IS DISTINCT FROM session_user
  )
  SELECT count(*) INTO v_bad FROM diff;
  IF v_bad <> 0 OR (SELECT count(*) FROM public.flyway_schema_history) <> 17 THEN
    RAISE EXCEPTION 'C.2: historial Flyway no es exactamente V1-V17 vigente';
  END IF;

  v_identity_seq := pg_get_serial_sequence('public.users','user_id')::regclass;
  IF v_identity_seq IS NULL THEN RAISE EXCEPTION 'C.2: identity de users.user_id ausente'; END IF;
  SELECT format('%I.%I',n.nspname,c.relname), s.seqstart, s.seqincrement, s.seqmin,
         s.seqmax, s.seqcache, s.seqcycle
    INTO STRICT v_seq_name, v_seq_start, v_seq_increment, v_seq_min,
                v_seq_max, v_seq_cache, v_seq_cycle
  FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
  JOIN pg_sequence s ON s.seqrelid=c.oid
  WHERE c.oid=v_identity_seq AND c.relkind='S' AND n.nspname='public'
    AND EXISTS (SELECT 1 FROM pg_depend d JOIN pg_attribute a
                ON a.attrelid=d.refobjid AND a.attnum=d.refobjsubid
                WHERE d.classid='pg_class'::regclass AND d.objid=c.oid
                  AND d.refclassid='pg_class'::regclass
                  AND d.refobjid='public.users'::regclass AND a.attname='user_id'
                  AND d.deptype='i')
    AND EXISTS (SELECT 1 FROM pg_attribute a WHERE a.attrelid='public.users'::regclass
                AND a.attname='user_id' AND a.attidentity='d' AND a.attnotnull);
  IF v_seq_start <> 1 OR v_seq_increment <> 1 OR v_seq_min <> 1
     OR v_seq_max <> 9223372036854775807 OR v_seq_cache <> 1 OR v_seq_cycle THEN
    RAISE EXCEPTION 'C.2: parámetros identity no coinciden con V1';
  END IF;
  EXECUTE format('SELECT last_value, is_called FROM %s',v_seq_name) INTO v_last_value,v_is_called;
  IF v_last_value <> 1 OR v_is_called THEN
    RAISE EXCEPTION 'C.2: estado inesperado de la secuencia identity';
  END IF;

  SELECT format('%I.%I',n.nspname,c.relname),s.seqstart,s.seqincrement
    INTO STRICT v_seq_name,v_seq_start,v_seq_increment
  FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
  JOIN pg_sequence s ON s.seqrelid=c.oid
  WHERE n.nspname='public' AND c.relname='report_disclaimer_version_seq' AND c.relkind='S';
  IF v_seq_start <> 2 OR v_seq_increment <> 1 THEN
    RAISE EXCEPTION 'C.2: parámetros de secuencia de avisos no coinciden';
  END IF;
  EXECUTE format('SELECT last_value, is_called FROM %s',v_seq_name) INTO v_last_value,v_is_called;
  IF v_last_value <> 2 OR NOT v_is_called THEN
    RAISE EXCEPTION 'C.2: estado esperado de secuencia de avisos no coincide';
  END IF;

  WITH expected(name) AS (VALUES
    ('idx_standard_sessions_user_id'),
    ('idx_standard_sessions_expires_at'),
    ('idx_standard_sessions_status'),
    ('idx_consent_events_user_id'),
    ('idx_consent_events_session_id'),
    ('idx_analyses_id_session'),
    ('idx_analyses_claim'),
    ('idx_ai_invocations_analysis_id'),
    ('uk_report_disclaimers_single_active'),
    ('idx_analysis_report_contexts_disclaimer_id'),
    ('uk_protection_guides_single_active'),
    ('idx_protection_guides_type_status'),
    ('idx_user_terms_acceptances_user_id'),
    ('idx_analysis_admissions_user_reserved'),
    ('idx_analysis_admissions_type_state_reserved'),
    ('idx_analysis_admissions_active_reservations'),
    ('uk_analysis_idempotency_standard_scope'),
    ('uk_analysis_idempotency_admin_scope'),
    ('idx_analysis_idempotency_claim_expiry'),
    ('idx_analysis_idempotency_retention_expiry'),
    ('idx_analysis_pdf_documents_created_at'),
    ('idx_analysis_image_documents_created_at')
  ),
  actual AS (
    SELECT ic.relname AS name
    FROM pg_index i JOIN pg_class ic ON ic.oid=i.indexrelid
    JOIN pg_namespace ns ON ns.oid=ic.relnamespace
    WHERE ns.nspname='public'
      AND i.indrelid IN (SELECT c.oid FROM pg_class c WHERE c.relnamespace='public'::regnamespace
                         AND c.relname IN ('users', 'standard_sessions', 'consent_events', 'analyses', 'analysis_inputs', 'ai_invocations', 'analysis_results', 'report_disclaimers', 'analysis_report_contexts', 'protection_guide_version_counters', 'protection_guides', 'guidance_views', 'legal_document_history', 'legal_document', 'user_terms_acceptances', 'analysis_admissions', 'analysis_idempotency_keys', 'analysis_pdf_documents', 'analysis_image_documents'))
      AND NOT EXISTS (SELECT 1 FROM pg_constraint con WHERE con.conindid=i.indexrelid)
  ),
  diff AS (
    SELECT e.name FROM expected e LEFT JOIN actual a USING(name) WHERE a.name IS NULL
    UNION ALL
    SELECT a.name FROM actual a LEFT JOIN expected e USING(name) WHERE e.name IS NULL
  )
  SELECT count(*) INTO v_bad FROM diff;
  IF v_bad <> 0 OR (SELECT count(*) FROM pg_constraint con
      WHERE con.conrelid IN (SELECT c.oid FROM pg_class c
        WHERE c.relnamespace='public'::regnamespace AND c.relname IN ('users', 'standard_sessions', 'consent_events', 'analyses', 'analysis_inputs', 'ai_invocations', 'analysis_results', 'report_disclaimers', 'analysis_report_contexts', 'protection_guide_version_counters', 'protection_guides', 'guidance_views', 'legal_document_history', 'legal_document', 'user_terms_acceptances', 'analysis_admissions', 'analysis_idempotency_keys', 'analysis_pdf_documents', 'analysis_image_documents'))) <> 128 THEN
    RAISE EXCEPTION 'C.2: constraints o índices fuente presentan deriva';
  END IF;

  -- Las 108 constraints nombradas deben permanecer iguales; se excluyen las
  -- 19 PK y la UK inline, resueltas mediante catálogo por C.1.
  WITH expected(name) AS (VALUES
    ('ck_ai_invocations_attempt_positive'),
    ('ck_ai_invocations_hashes'),
    ('ck_ai_invocations_status'),
    ('ck_ai_invocations_token_counts'),
    ('ck_analyses_access_context'),
    ('ck_analyses_input_type'),
    ('ck_analyses_lease_pair'),
    ('ck_analyses_status'),
    ('ck_analyses_terminal_timestamps'),
    ('ck_analysis_admissions_actor_mode'),
    ('ck_analysis_admissions_expiry'),
    ('ck_analysis_admissions_input_type'),
    ('ck_analysis_admissions_state'),
    ('ck_analysis_admissions_state_fields'),
    ('ck_analysis_idempotency_actor_mode'),
    ('ck_analysis_idempotency_claim_within_retention'),
    ('ck_analysis_idempotency_expiry'),
    ('ck_analysis_idempotency_input_type'),
    ('ck_analysis_idempotency_scope'),
    ('ck_analysis_idempotency_state'),
    ('ck_analysis_idempotency_state_fields'),
    ('ck_analysis_image_documents_dimensions'),
    ('ck_analysis_image_documents_hashes'),
    ('ck_analysis_image_documents_media_type'),
    ('ck_analysis_image_documents_size'),
    ('ck_analysis_image_documents_version'),
    ('ck_analysis_inputs_source_metadata_object'),
    ('ck_analysis_pdf_documents_media_type'),
    ('ck_analysis_pdf_documents_sha256'),
    ('ck_analysis_pdf_documents_size'),
    ('ck_analysis_report_contexts_version'),
    ('ck_analysis_results_json_object'),
    ('ck_consent_events_decision'),
    ('ck_consent_events_document_hash'),
    ('ck_guidance_views_type'),
    ('ck_guidance_views_version'),
    ('ck_legal_document_hash'),
    ('ck_legal_document_history_hash'),
    ('ck_legal_document_singleton'),
    ('ck_protection_guide_counters_next_version'),
    ('ck_protection_guide_counters_type'),
    ('ck_protection_guides_activation'),
    ('ck_protection_guides_content'),
    ('ck_protection_guides_hash'),
    ('ck_protection_guides_short_description'),
    ('ck_protection_guides_source'),
    ('ck_protection_guides_source_actor'),
    ('ck_protection_guides_status'),
    ('ck_protection_guides_type'),
    ('ck_protection_guides_version'),
    ('ck_report_disclaimers_activation'),
    ('ck_report_disclaimers_content'),
    ('ck_report_disclaimers_hash'),
    ('ck_report_disclaimers_source'),
    ('ck_report_disclaimers_source_actor'),
    ('ck_report_disclaimers_status'),
    ('ck_report_disclaimers_title'),
    ('ck_report_disclaimers_version'),
    ('ck_standard_sessions_absolute_expires_after_creation'),
    ('ck_standard_sessions_expires_after_creation'),
    ('ck_standard_sessions_expiry_within_absolute'),
    ('ck_standard_sessions_status'),
    ('ck_user_terms_acceptances_hash'),
    ('ck_user_terms_acceptances_source'),
    ('fk_ai_invocations_analysis'),
    ('fk_analyses_consent_session_user'),
    ('fk_analyses_session_user'),
    ('fk_analyses_terms_acceptance_user'),
    ('fk_analyses_user'),
    ('fk_analysis_admissions_analysis'),
    ('fk_analysis_admissions_user'),
    ('fk_analysis_idempotency_analysis'),
    ('fk_analysis_idempotency_session'),
    ('fk_analysis_idempotency_user'),
    ('fk_analysis_image_documents_analysis'),
    ('fk_analysis_inputs_analysis'),
    ('fk_analysis_pdf_documents_analysis'),
    ('fk_analysis_report_contexts_analysis'),
    ('fk_analysis_report_contexts_disclaimer'),
    ('fk_analysis_results_analysis'),
    ('fk_consent_events_session_user'),
    ('fk_guidance_views_analysis'),
    ('fk_guidance_views_guide'),
    ('fk_legal_document_history'),
    ('fk_legal_document_updated_by'),
    ('fk_protection_guides_activated_by'),
    ('fk_protection_guides_counter'),
    ('fk_protection_guides_created_by'),
    ('fk_protection_guides_updated_by'),
    ('fk_report_disclaimers_activated_by'),
    ('fk_report_disclaimers_created_by'),
    ('fk_report_disclaimers_updated_by'),
    ('fk_standard_sessions_user'),
    ('fk_user_terms_acceptances_history'),
    ('fk_user_terms_acceptances_user'),
    ('uk_ai_invocations_analysis_attempt'),
    ('uk_analysis_admissions_analysis'),
    ('uk_analysis_idempotency_analysis'),
    ('uk_consent_events_event_session_user'),
    ('uk_consent_events_session_version'),
    ('uk_guidance_views_analysis_type_version'),
    ('uk_legal_document_singleton'),
    ('uk_protection_guides_type_version'),
    ('uk_standard_sessions_session_user'),
    ('uk_standard_sessions_token_hash'),
    ('uk_user_terms_acceptances_id_user'),
    ('uk_user_terms_acceptances_user_hash_effective_at'),
    ('uk_users_doi')
  ),
  actual AS (
    SELECT con.conname AS name
    FROM pg_constraint con JOIN pg_class r ON r.oid=con.conrelid
    WHERE r.relnamespace='public'::regnamespace AND r.relname IN ('ai_invocations', 'analyses', 'analysis_admissions', 'analysis_idempotency_keys', 'analysis_image_documents', 'analysis_inputs', 'analysis_pdf_documents', 'analysis_report_contexts', 'analysis_results', 'consent_events', 'guidance_views', 'legal_document', 'legal_document_history', 'protection_guide_version_counters', 'protection_guides', 'report_disclaimers', 'standard_sessions', 'user_terms_acceptances', 'users')
      AND con.contype <> 'p'
      AND NOT (con.contype='u' AND r.relname='report_disclaimers'
        AND con.conkey=ARRAY[(SELECT a.attnum FROM pg_attribute a
          WHERE a.attrelid=r.oid AND a.attname='version')])
  ),
  diff AS (
    SELECT e.name FROM expected e LEFT JOIN actual a USING(name) WHERE a.name IS NULL
    UNION ALL
    SELECT a.name FROM actual a LEFT JOIN expected e USING(name) WHERE e.name IS NULL
  )
  SELECT count(*) INTO v_bad FROM diff;
  IF v_bad <> 0 OR (SELECT count(*) FROM pg_trigger t
      WHERE t.tgrelid IN (SELECT c.oid FROM pg_class c WHERE c.relnamespace='public'::regnamespace
        AND c.relname IN ('ai_invocations', 'analyses', 'analysis_admissions', 'analysis_idempotency_keys', 'analysis_image_documents', 'analysis_inputs', 'analysis_pdf_documents', 'analysis_report_contexts', 'analysis_results', 'consent_events', 'guidance_views', 'legal_document', 'legal_document_history', 'protection_guide_version_counters', 'protection_guides', 'report_disclaimers', 'standard_sessions', 'user_terms_acceptances', 'users')) AND NOT t.tgisinternal) <> 0 THEN
    RAISE EXCEPTION 'C.2: constraints nombradas o triggers presentan deriva';
  END IF;

  FOREACH v_table IN ARRAY ARRAY['users', 'standard_sessions', 'consent_events', 'analyses', 'analysis_inputs', 'ai_invocations', 'analysis_results', 'analysis_report_contexts', 'guidance_views', 'legal_document_history', 'legal_document', 'user_terms_acceptances', 'analysis_admissions', 'analysis_idempotency_keys', 'analysis_pdf_documents', 'analysis_image_documents'] LOOP
    EXECUTE format('SELECT count(*) FROM public.%I',v_table) INTO v_rows;
    IF v_rows <> 0 THEN RAISE EXCEPTION 'C.2: tabla operativa contiene filas'; END IF;
  END LOOP;

  WITH expected(disclaimer_id,version,title,content,content_sha256,status,created_source,
                created_by,updated_by,updated_at,activated_by) AS (VALUES
    ('00000000-0000-0000-0000-000000000001'::uuid, 1, $c2r1t$Importante$c2r1t$, $c2r1c$Este reporte constituye una guía complementaria basada en inteligencia artificial y tiene carácter orientativo. No reemplaza, bajo ninguna circunstancia, el juicio técnico, la evaluación experta ni las decisiones oficiales del personal examinador del Indecopi. Sus resultados deben interpretarse bajo el principio de supervisión humana.$c2r1c$, '4ec5ec3db0098b29667c1e3ba03359bfc1bc46542b0931dfb19937775e128967', 'RETIRED', 'SYSTEM', NULL::bigint, NULL::bigint, NULL::timestamptz, NULL::bigint),
    ('00000000-0000-0000-0000-000000000002'::uuid, 2, $c2r2t$Importante$c2r2t$, $c2r2c$Este reporte constituye una guía de carácter orientativo basada en inteligencia artificial y tiene carácter orientativo. No reemplaza, bajo ninguna circunstancia, el juicio técnico, la evaluación experta ni las decisiones oficiales del personal examinador del Indecopi. Sus resultados deben interpretarse bajo el principio de supervisión humana.$c2r2c$, '34a7dbe7ee272ef949240685020f4676d41b369fb42592bb18a903e5a0cea40c', 'ACTIVE', 'SYSTEM', NULL::bigint, NULL::bigint, NULL::timestamptz, NULL::bigint)
  ),
  diff AS (
    SELECT 1 FROM expected e FULL JOIN public.report_disclaimers a USING(disclaimer_id)
    WHERE e.disclaimer_id IS NULL OR a.disclaimer_id IS NULL
       OR a.version IS DISTINCT FROM e.version OR a.title IS DISTINCT FROM e.title
       OR a.content IS DISTINCT FROM e.content OR a.content_sha256 IS DISTINCT FROM e.content_sha256
       OR a.status IS DISTINCT FROM e.status OR a.created_source IS DISTINCT FROM e.created_source
       OR a.created_by IS DISTINCT FROM e.created_by OR a.updated_by IS DISTINCT FROM e.updated_by
       OR a.updated_at IS DISTINCT FROM e.updated_at OR a.activated_by IS DISTINCT FROM e.activated_by
  )
  SELECT count(*) INTO v_bad FROM diff;
  IF v_bad <> 0 OR (SELECT count(*) FROM public.report_disclaimers) <> 2 THEN
    RAISE EXCEPTION 'C.2: allowlist de avisos ausente, extra o modificada';
  END IF;
  SELECT a.created_at,a.activated_at,a.retired_at,b.created_at,b.activated_at,b.retired_at
    INTO v_v1_created,v_v1_activated,v_v1_retired,v_v2_created,v_v2_activated,v_v2_retired
  FROM public.report_disclaimers a
  JOIN public.report_disclaimers b ON b.disclaimer_id='00000000-0000-0000-0000-000000000002'::uuid
  WHERE a.disclaimer_id='00000000-0000-0000-0000-000000000001'::uuid;
  IF v_v1_created IS NULL OR v_v2_created IS NULL
     OR v_v1_created < v_provision_started_at OR v_v1_created > clock_timestamp()
     OR v_v2_created < v_provision_started_at OR v_v2_created > clock_timestamp()
     OR v_v1_created > v_v2_created OR v_v1_activated IS DISTINCT FROM v_v1_created
     OR v_v1_retired IS DISTINCT FROM v_v2_created
     OR v_v2_activated IS DISTINCT FROM v_v2_created OR v_v2_retired IS NOT NULL THEN
    RAISE EXCEPTION 'C.2: tiempos funcionales dinámicos de avisos no coinciden';
  END IF;

  WITH expected(guide_id,protection_type,version,status,short_description,next_steps_content_html,
                content_sha256,created_source,created_by,updated_by,updated_at,activated_by,
                created_kind,retired_target,last_verified_at) AS (VALUES
    ('00000000-0000-0000-0000-000000000101'::uuid, 'INVENTION_PATENT', 1, 'RETIRED', $c2gd1$Protege invenciones que ofrecen una solución técnica a un problema mediante un producto o procedimiento.$c2gd1$, $c2gh1$<h3>Requisitos a preparar</h3><ul><li>Plasma tu invención en un documento.</li><li>Prepara los dibujos que permitan identificar las piezas, su disposición y movimiento.</li><li>Identifica potenciales inventos similares.</li></ul><h3>Cómo avanzar</h3><ol><li>Ingresa a nuestra web Patenta y entérate de nuestros programas y capacitaciones.</li><li>Participa en nuestro Programa Patenta.</li><li>Si tienes dudas, agenda una cita o acércate a nuestras plataformas de atención al ciudadano.</li></ol><h3>Recursos de orientación</h3><ul><li><a href="https://www.patenta.pe/programa-patenta/" target="_blank" rel="noopener noreferrer">Programa Patenta</a></li><li><a href="https://www.patenta.pe/2025/06/01/guia-de-patentes-para-investigadores/" target="_blank" rel="noopener noreferrer">Guía de patentes</a></li><li><a href="https://www.patenta.pe/videos/?playlist&#61;834ed03&amp;video&#61;4ad21e2" target="_blank" rel="noopener noreferrer">Videos</a></li><li><a href="https://www.patenta.pe/canales-de-atencion/" target="_blank" rel="noopener noreferrer">Canales de atención</a></li></ul>$c2gh1$, 'f7965690ddb12e488a7c2db52978dbae348e9dea8f9c19716acb4a27718c1d44', 'SYSTEM', NULL::bigint, NULL::bigint, NULL::timestamptz, NULL::bigint, 'FIXED', '00000000-0000-0000-0000-000000000201'::uuid, TIMESTAMPTZ '2026-10-29 00:00:00-05'),
    ('00000000-0000-0000-0000-000000000102'::uuid, 'UTILITY_MODEL', 1, 'RETIRED', $c2gd1$Protege mejoras en la forma o disposición de objetos que aportan una ventaja práctica.$c2gd1$, $c2gh1$<h3>Requisitos a preparar</h3><ul><li>Plasma tu invención en un documento.</li><li>Prepara los dibujos que permitan identificar las piezas, su disposición y movimiento.</li><li>Identifica potenciales inventos similares.</li></ul><h3>Cómo avanzar</h3><ol><li>Ingresa a nuestra web Patenta y entérate de nuestros programas y capacitaciones.</li><li>Participa en nuestro Programa Patenta.</li><li>Si tienes dudas, agenda una cita o acércate a nuestras plataformas de atención al ciudadano.</li></ol><h3>Recursos de orientación</h3><ul><li><a href="https://www.patenta.pe/programa-patenta/" target="_blank" rel="noopener noreferrer">Programa Patenta</a></li><li><a href="https://www.patenta.pe/2025/06/01/guia-de-patentes-para-investigadores/" target="_blank" rel="noopener noreferrer">Guía de patentes</a></li><li><a href="https://www.patenta.pe/videos/?playlist&#61;834ed03&amp;video&#61;4ad21e2" target="_blank" rel="noopener noreferrer">Videos</a></li><li><a href="https://www.patenta.pe/canales-de-atencion/" target="_blank" rel="noopener noreferrer">Canales de atención</a></li></ul>$c2gh1$, 'd867154bb91ae947f7ca6eac5ec12a92d7cf524a3b4c48e8752da219f0d441ce', 'SYSTEM', NULL::bigint, NULL::bigint, NULL::timestamptz, NULL::bigint, 'FIXED', '00000000-0000-0000-0000-000000000202'::uuid, TIMESTAMPTZ '2026-10-29 00:00:00-05'),
    ('00000000-0000-0000-0000-000000000103'::uuid, 'INDUSTRIAL_DESIGN', 1, 'ACTIVE', $c2gd1$Protege la apariencia particular de un producto, no su funcionamiento técnico.$c2gd1$, $c2gh1$<h3>Requisitos a preparar</h3><ul><li>Prepara los dibujos que permitan identificar la apariencia particular de tu creación.</li><li>Identifica potenciales diseños similares.</li></ul><h3>Cómo avanzar</h3><ol><li>Ingresa a nuestra web Patenta y entérate de nuestros programas y capacitaciones.</li><li>Participa en nuestro Programa de Protección de Diseños.</li><li>Si tienes dudas, agenda una cita o acércate a nuestras plataformas de atención al ciudadano.</li></ol><h3>Recursos de orientación</h3><ul><li><a href="https://www.patenta.pe/ppd/" target="_blank" rel="noopener noreferrer">Programa de Protección de Diseños</a></li><li><a href="https://www.patenta.pe/2025/03/26/guia-para-el-registro-de-disenos-industriales/" target="_blank" rel="noopener noreferrer">Guía de Diseños Industriales</a></li><li><a href="https://www.patenta.pe/videos/?playlist&#61;834ed03&amp;video&#61;4ad21e2" target="_blank" rel="noopener noreferrer">Videos</a></li><li><a href="https://www.patenta.pe/canales-de-atencion/" target="_blank" rel="noopener noreferrer">Canales de atención</a></li></ul>$c2gh1$, '183d008212dacab39395716c4c5074c6496f8ec1ecf4b5880a764833afe1534e', 'SYSTEM', NULL::bigint, NULL::bigint, NULL::timestamptz, NULL::bigint, 'FIXED', NULL::uuid, TIMESTAMPTZ '2026-10-29 00:00:00-05'),
    ('00000000-0000-0000-0000-000000000104'::uuid, 'COPYRIGHT', 1, 'ACTIVE', $c2gd1$Protege la expresión original de obras creativas, textos, ilustraciones y programas de ordenador.$c2gd1$, $c2gh1$<h3>Requisitos a preparar</h3><ul><li>Identifica los componentes creativos que se desea documentar.</li><li>Organiza los archivos y versiones de la aplicación y sus contenidos.</li><li>Reúne la información de autoría y titularidad cuando corresponda.</li></ul><h3>Cómo avanzar</h3><ol><li>Ingresa a la web de la Dirección de Derecho de Autor (DDA).</li><li>Sigue los pasos para iniciar tu solicitud.</li><li>Si tienes dudas, agenda una cita o acércate a nuestras plataformas de atención al ciudadano.</li></ol><h3>Recursos de orientación</h3><ul><li><a href="https://www.gob.pe/83358-registrar-una-obra-en-el-indecopi" target="_blank" rel="noopener noreferrer">Web de la DDA</a></li><li><a href="https://repositorio.indecopi.gob.pe/item/f2f6ee01-f83a-4d1e-b815-add1fbfdeec7" target="_blank" rel="noopener noreferrer">Guía sobre Derecho de autor</a></li><li><a href="https://www.gob.pe/institucion/indecopi/contacto-y-numeros-de-emergencias" target="_blank" rel="noopener noreferrer">Canales de atención</a></li></ul>$c2gh1$, 'f8bb5c1c3c687e445ff4bd01b03d4eb72cd0bac92fdf78d423b54469700071de', 'SYSTEM', NULL::bigint, NULL::bigint, NULL::timestamptz, NULL::bigint, 'FIXED', NULL::uuid, TIMESTAMPTZ '2026-10-29 00:00:00-05'),
    ('00000000-0000-0000-0000-000000000105'::uuid, 'DISTINCTIVE_SIGN', 1, 'ACTIVE', $c2gd1$Protege signos que permiten distinguir productos o servicios en el mercado.$c2gd1$, $c2gh1$<h3>Requisitos a preparar</h3><ul><li>Identifica la clase a la que pertenece tu marca.</li><li>Descarga los formularios actualizados.</li></ul><h3>Cómo avanzar</h3><ol><li>Busca marcas similares a la tuya.</li><li>Si tienes dudas, agenda una cita o acércate a nuestras plataformas de atención al ciudadano.</li></ol><h3>Recursos de orientación</h3><ul><li><a href="https://servicio.indecopi.gob.pe/appNIZAWeb/index.seam#" target="_blank" rel="noopener noreferrer">Clasificador</a></li><li><a href="https://pi.indecopi.gob.pe/buscatumarca/#/inicio" target="_blank" rel="noopener noreferrer">Busca tu marca</a></li><li><a href="https://www.gob.pe/333-registrar-la-marca-de-producto-o-servicio-de-tu-negocio-en-indecopi" target="_blank" rel="noopener noreferrer">Inicia tu trámite</a></li><li><a href="https://repositorio.indecopi.gob.pe/backend/api/core/bitstreams/febd2efd-4d3e-4887-866a-7ed43cbfcd6a/content" target="_blank" rel="noopener noreferrer">Guía sobre Signos Distintivos</a></li><li><a href="https://www.gob.pe/institucion/indecopi/contacto-y-numeros-de-emergencias" target="_blank" rel="noopener noreferrer">Canales de atención</a></li></ul>$c2gh1$, '9a435e646783fe60ab3b36de7b900e0fb1e452a530d765d9bdc626a153c4e50e', 'SYSTEM', NULL::bigint, NULL::bigint, NULL::timestamptz, NULL::bigint, 'FIXED', NULL::uuid, TIMESTAMPTZ '2026-10-29 00:00:00-05'),
    ('00000000-0000-0000-0000-000000000106'::uuid, 'PLANT_BREEDER_CERTIFICATE', 1, 'ACTIVE', $c2gd1$Protege nuevas variedades vegetales obtenidas mediante un proceso de mejoramiento y que cumplen las condiciones aplicables.$c2gd1$, $c2gh1$<h3>Requisitos a preparar</h3><ul><li>Asegúrate de tramitar tu contrato de acceso al recurso biológico.</li><li>Prepara la documentación con la descripción del método y procedimiento de obtención de la variedad vegetal.</li><li>Descarga el formato vigente de solicitud de Certificado de Obtentor.</li></ul><h3>Cómo avanzar</h3><ol><li>Ingresa a nuestra web Patenta y entérate de nuestros programas y capacitaciones.</li><li>Participa en nuestro Programa Pro-Obtentor.</li><li>Si tienes dudas, agenda una cita o acércate a nuestras plataformas de atención al ciudadano.</li></ol><h3>Recursos de orientación</h3><ul><li><a href="https://www.patenta.pe/pro-obtentor/" target="_blank" rel="noopener noreferrer">Programa Pro-Obtentor</a></li><li><a href="https://www.patenta.pe/2025/03/26/certificado-de-obtentor-de-variedad-vegetal/" target="_blank" rel="noopener noreferrer">Guía sobre Certificado de Obtentor</a></li><li><a href="https://www.patenta.pe/videos/?playlist&#61;834ed03&amp;video&#61;4ad21e2" target="_blank" rel="noopener noreferrer">Videos</a></li><li><a href="https://www.patenta.pe/canales-de-atencion/" target="_blank" rel="noopener noreferrer">Canales de atención</a></li></ul>$c2gh1$, '07c93f5f4f36ba354c4f8e5d3530b095a48344d55c73d41b6e5c7a9b1f8e8e2a', 'SYSTEM', NULL::bigint, NULL::bigint, NULL::timestamptz, NULL::bigint, 'FIXED', NULL::uuid, TIMESTAMPTZ '2026-10-29 00:00:00-05'),
    ('00000000-0000-0000-0000-000000000107'::uuid, 'TRADE_SECRET', 1, 'ACTIVE', $c2gd1$Protege información empresarial confidencial con valor comercial cuando se mantiene bajo medidas razonables de reserva.$c2gd1$, $c2gh1$<h3>Requisitos a preparar</h3><ul><li>Asegúrate de mantener secreto tu proceso, producto o procedimiento.</li><li>Identifica el valor comercial de tu creación.</li><li>Asegúrate de establecer medidas razonables de protección, como contratos u otros.</li></ul><h3>Cómo avanzar</h3><ol><li>Ingresa a nuestra web Patenta y entérate de nuestros programas y capacitaciones.</li><li>Si tienes dudas, agenda una cita o acércate a nuestras plataformas de atención al ciudadano.</li></ol><h3>Recursos de orientación</h3><ul><li><a href="https://www.patenta.pe/" target="_blank" rel="noopener noreferrer">Web Patenta</a></li><li><a href="https://www.patenta.pe/2025/03/26/guia-de-secretos-empresariales/" target="_blank" rel="noopener noreferrer">Guía sobre Secretos Empresariales</a></li><li><a href="https://www.patenta.pe/videos/?playlist&#61;834ed03&amp;video&#61;4ad21e2" target="_blank" rel="noopener noreferrer">Videos</a></li><li><a href="https://www.patenta.pe/canales-de-atencion/" target="_blank" rel="noopener noreferrer">Canales de atención</a></li></ul>$c2gh1$, 'c29d44808ae9e6889ab76a432fb3284776202b72b7c62074b2f93ed9b1a985ff', 'SYSTEM', NULL::bigint, NULL::bigint, NULL::timestamptz, NULL::bigint, 'FIXED', NULL::uuid, TIMESTAMPTZ '2026-10-29 00:00:00-05'),
    ('00000000-0000-0000-0000-000000000201'::uuid, 'INVENTION_PATENT', 2, 'ACTIVE', $c2gd2$Protege nuevas invenciones que resuelven problemas técnicos mediante una solución no evidente.$c2gd2$, $c2gh2$<h3>Requisitos a preparar</h3><ul><li>Plasma tu invención en un documento.</li><li>Prepara los dibujos que permitan identificar las piezas, su disposición y movimiento.</li><li>Identifica potenciales inventos similares.</li></ul><h3>Cómo avanzar</h3><ol><li>Ingresa a nuestra web Patenta y entérate de nuestros programas y capacitaciones.</li><li>Participa en nuestro Programa Patenta.</li><li>Si tienes dudas, agenda una cita o acércate a nuestras plataformas de atención al ciudadano.</li></ol><h3>Recursos de orientación</h3><ul><li><a href="https://www.patenta.pe/programa-patenta/" target="_blank" rel="noopener noreferrer">Programa Patenta</a></li><li><a href="https://www.patenta.pe/2025/06/01/guia-de-patentes-para-investigadores/" target="_blank" rel="noopener noreferrer">Guía de patentes</a></li><li><a href="https://www.patenta.pe/videos/?playlist&#61;834ed03&amp;video&#61;4ad21e2" target="_blank" rel="noopener noreferrer">Videos</a></li><li><a href="https://www.patenta.pe/canales-de-atencion/" target="_blank" rel="noopener noreferrer">Canales de atención</a></li></ul>$c2gh2$, 'b133f1f5e49d1ed6baa7c5c03d7f7362a793d59822abe8d3e4bc9c2d05e7461f', 'SYSTEM', NULL::bigint, NULL::bigint, NULL::timestamptz, NULL::bigint, 'WINDOW', NULL::uuid, TIMESTAMPTZ '2026-10-29 00:00:00-05'),
    ('00000000-0000-0000-0000-000000000202'::uuid, 'UTILITY_MODEL', 2, 'ACTIVE', $c2gd2$Protege mejoras en la forma o disposición de nuevos productos que aportan una ventaja técnica.$c2gd2$, $c2gh2$<h3>Requisitos a preparar</h3><ul><li>Plasma tu invención en un documento.</li><li>Prepara los dibujos que permitan identificar las piezas, su disposición y movimiento.</li><li>Identifica potenciales inventos similares.</li></ul><h3>Cómo avanzar</h3><ol><li>Ingresa a nuestra web Patenta y entérate de nuestros programas y capacitaciones.</li><li>Participa en nuestro Programa Patenta.</li><li>Si tienes dudas, agenda una cita o acércate a nuestras plataformas de atención al ciudadano.</li></ol><h3>Recursos de orientación</h3><ul><li><a href="https://www.patenta.pe/programa-patenta/" target="_blank" rel="noopener noreferrer">Programa Patenta</a></li><li><a href="https://www.patenta.pe/2025/06/01/guia-de-patentes-para-investigadores/" target="_blank" rel="noopener noreferrer">Guía de patentes</a></li><li><a href="https://www.patenta.pe/videos/?playlist&#61;834ed03&amp;video&#61;4ad21e2" target="_blank" rel="noopener noreferrer">Videos</a></li><li><a href="https://www.patenta.pe/canales-de-atencion/" target="_blank" rel="noopener noreferrer">Canales de atención</a></li></ul>$c2gh2$, 'eb4678c736b53a3ac3aff4c635fc4048b25316f7b04ae55e25d14f8316cd7594', 'SYSTEM', NULL::bigint, NULL::bigint, NULL::timestamptz, NULL::bigint, 'WINDOW', NULL::uuid, TIMESTAMPTZ '2026-10-29 00:00:00-05')
  ),
  diff AS (
    SELECT 1 FROM expected e FULL JOIN public.protection_guides a USING(guide_id)
    LEFT JOIN public.protection_guides target ON target.guide_id=e.retired_target
    WHERE e.guide_id IS NULL OR a.guide_id IS NULL
       OR a.protection_type IS DISTINCT FROM e.protection_type OR a.version IS DISTINCT FROM e.version
       OR a.status IS DISTINCT FROM e.status OR a.short_description IS DISTINCT FROM e.short_description
       OR a.next_steps_content_html IS DISTINCT FROM e.next_steps_content_html
       OR a.content_sha256 IS DISTINCT FROM e.content_sha256
       OR a.created_source IS DISTINCT FROM e.created_source OR a.created_by IS DISTINCT FROM e.created_by
       OR a.updated_by IS DISTINCT FROM e.updated_by OR a.updated_at IS DISTINCT FROM e.updated_at
       OR a.activated_by IS DISTINCT FROM e.activated_by
       OR a.last_verified_at IS DISTINCT FROM e.last_verified_at
       OR a.activated_at IS DISTINCT FROM a.created_at
       OR (e.created_kind='FIXED' AND a.created_at IS DISTINCT FROM TIMESTAMPTZ '2026-10-29 00:00:00-05')
       OR (e.created_kind='WINDOW' AND
           (a.created_at < v_provision_started_at OR a.created_at > clock_timestamp()))
       OR (e.retired_target IS NULL AND a.retired_at IS NOT NULL)
       OR (e.retired_target IS NOT NULL AND
           (target.guide_id IS NULL OR a.retired_at IS DISTINCT FROM target.created_at))
  )
  SELECT count(*) INTO v_bad FROM diff;
  IF v_bad <> 0 OR (SELECT count(*) FROM public.protection_guides) <> 9 THEN
    RAISE EXCEPTION 'C.2: allowlist de guías ausente, extra o modificada';
  END IF;

  WITH expected(protection_type,next_version) AS (VALUES
    ('INVENTION_PATENT', 3),
    ('UTILITY_MODEL', 3),
    ('INDUSTRIAL_DESIGN', 2),
    ('COPYRIGHT', 2),
    ('DISTINCTIVE_SIGN', 2),
    ('PLANT_BREEDER_CERTIFICATE', 2),
    ('TRADE_SECRET', 2)
  ),
  diff AS (
    SELECT 1 FROM expected e FULL JOIN public.protection_guide_version_counters a USING(protection_type)
    WHERE e.protection_type IS NULL OR a.protection_type IS NULL
       OR a.next_version IS DISTINCT FROM e.next_version
  )
  SELECT count(*) INTO v_bad FROM diff;
  IF v_bad <> 0 OR (SELECT count(*) FROM public.protection_guide_version_counters) <> 7 THEN
    RAISE EXCEPTION 'C.2: allowlist de contadores ausente, extra o modificada';
  END IF;

  DELETE FROM public.protection_guides WHERE guide_id IN ('00000000-0000-0000-0000-000000000101', '00000000-0000-0000-0000-000000000102', '00000000-0000-0000-0000-000000000103', '00000000-0000-0000-0000-000000000104', '00000000-0000-0000-0000-000000000105', '00000000-0000-0000-0000-000000000106', '00000000-0000-0000-0000-000000000107', '00000000-0000-0000-0000-000000000201', '00000000-0000-0000-0000-000000000202');
  GET DIAGNOSTICS v_rows = ROW_COUNT;
  IF v_rows <> 9 THEN RAISE EXCEPTION 'C.2: conteo de guías retiradas inesperado'; END IF;

  DELETE FROM public.protection_guide_version_counters WHERE protection_type IN ('INVENTION_PATENT', 'UTILITY_MODEL', 'INDUSTRIAL_DESIGN', 'COPYRIGHT', 'DISTINCTIVE_SIGN', 'PLANT_BREEDER_CERTIFICATE', 'TRADE_SECRET');
  GET DIAGNOSTICS v_rows = ROW_COUNT;
  IF v_rows <> 7 THEN RAISE EXCEPTION 'C.2: conteo de contadores retirados inesperado'; END IF;

  DELETE FROM public.report_disclaimers WHERE disclaimer_id IN ('00000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000002');
  GET DIAGNOSTICS v_rows = ROW_COUNT;
  IF v_rows <> 2 THEN RAISE EXCEPTION 'C.2: conteo de avisos retirados inesperado'; END IF;

  FOREACH v_table IN ARRAY ARRAY['users', 'standard_sessions', 'consent_events', 'analyses', 'analysis_inputs', 'ai_invocations', 'analysis_results', 'report_disclaimers', 'analysis_report_contexts', 'protection_guide_version_counters', 'protection_guides', 'guidance_views', 'legal_document_history', 'legal_document', 'user_terms_acceptances', 'analysis_admissions', 'analysis_idempotency_keys', 'analysis_pdf_documents', 'analysis_image_documents'] LOOP
    EXECUTE format('SELECT count(*) FROM public.%I',v_table) INTO v_rows;
    IF v_rows <> 0 THEN RAISE EXCEPTION 'C.2: postcondición de tabla vacía incumplida'; END IF;
  END LOOP;
END
$c2_guard_and_remove$;

CREATE SCHEMA "USR_IDENTIPAT_IA";

-- 1. Mover y renombrar tablas (el historial Flyway no se toca).
ALTER TABLE public."users" SET SCHEMA "USR_IDENTIPAT_IA";
ALTER TABLE "USR_IDENTIPAT_IA"."users" RENAME TO "TM_USUARIO";
ALTER TABLE public."standard_sessions" SET SCHEMA "USR_IDENTIPAT_IA";
ALTER TABLE "USR_IDENTIPAT_IA"."standard_sessions" RENAME TO "TE_SESION_ESTANDAR";
ALTER TABLE public."consent_events" SET SCHEMA "USR_IDENTIPAT_IA";
ALTER TABLE "USR_IDENTIPAT_IA"."consent_events" RENAME TO "TH_EVENTO_CONSENTIMIENTO";
ALTER TABLE public."analyses" SET SCHEMA "USR_IDENTIPAT_IA";
ALTER TABLE "USR_IDENTIPAT_IA"."analyses" RENAME TO "TT_ANALISIS";
ALTER TABLE public."analysis_inputs" SET SCHEMA "USR_IDENTIPAT_IA";
ALTER TABLE "USR_IDENTIPAT_IA"."analysis_inputs" RENAME TO "TT_ENTRADA_ANALISIS";
ALTER TABLE public."ai_invocations" SET SCHEMA "USR_IDENTIPAT_IA";
ALTER TABLE "USR_IDENTIPAT_IA"."ai_invocations" RENAME TO "TE_INVOCACION_IA";
ALTER TABLE public."analysis_results" SET SCHEMA "USR_IDENTIPAT_IA";
ALTER TABLE "USR_IDENTIPAT_IA"."analysis_results" RENAME TO "TT_RESULTADO_ANALISIS";
ALTER TABLE public."report_disclaimers" SET SCHEMA "USR_IDENTIPAT_IA";
ALTER TABLE "USR_IDENTIPAT_IA"."report_disclaimers" RENAME TO "TG_AVISO_REPORTE";
ALTER TABLE public."analysis_report_contexts" SET SCHEMA "USR_IDENTIPAT_IA";
ALTER TABLE "USR_IDENTIPAT_IA"."analysis_report_contexts" RENAME TO "TT_CONTEXTO_REPORTE";
ALTER TABLE public."protection_guide_version_counters" SET SCHEMA "USR_IDENTIPAT_IA";
ALTER TABLE "USR_IDENTIPAT_IA"."protection_guide_version_counters" RENAME TO "TG_CONTADOR_VERSION_GUIA";
ALTER TABLE public."protection_guides" SET SCHEMA "USR_IDENTIPAT_IA";
ALTER TABLE "USR_IDENTIPAT_IA"."protection_guides" RENAME TO "TC_GUIA_PROTECCION";
ALTER TABLE public."guidance_views" SET SCHEMA "USR_IDENTIPAT_IA";
ALTER TABLE "USR_IDENTIPAT_IA"."guidance_views" RENAME TO "TE_VISUALIZACION_GUIA";
ALTER TABLE public."legal_document_history" SET SCHEMA "USR_IDENTIPAT_IA";
ALTER TABLE "USR_IDENTIPAT_IA"."legal_document_history" RENAME TO "TH_DOCUMENTO_LEGAL";
ALTER TABLE public."legal_document" SET SCHEMA "USR_IDENTIPAT_IA";
ALTER TABLE "USR_IDENTIPAT_IA"."legal_document" RENAME TO "TG_DOCUMENTO_LEGAL";
ALTER TABLE public."user_terms_acceptances" SET SCHEMA "USR_IDENTIPAT_IA";
ALTER TABLE "USR_IDENTIPAT_IA"."user_terms_acceptances" RENAME TO "TH_ACEPTACION_TERMINOS";
ALTER TABLE public."analysis_admissions" SET SCHEMA "USR_IDENTIPAT_IA";
ALTER TABLE "USR_IDENTIPAT_IA"."analysis_admissions" RENAME TO "TT_ADMISION_ANALISIS";
ALTER TABLE public."analysis_idempotency_keys" SET SCHEMA "USR_IDENTIPAT_IA";
ALTER TABLE "USR_IDENTIPAT_IA"."analysis_idempotency_keys" RENAME TO "TE_IDEMPOTENCIA_ANALISIS";
ALTER TABLE public."analysis_pdf_documents" SET SCHEMA "USR_IDENTIPAT_IA";
ALTER TABLE "USR_IDENTIPAT_IA"."analysis_pdf_documents" RENAME TO "TT_DOCUMENTO_PDF_ANALISIS";
ALTER TABLE public."analysis_image_documents" SET SCHEMA "USR_IDENTIPAT_IA";
ALTER TABLE "USR_IDENTIPAT_IA"."analysis_image_documents" RENAME TO "TT_DOCUMENTO_IMAGEN_ANALISIS";

-- 2. Renombramientos y adiciones de columnas; únicamente tablas vacías.

-- users -> TM_USUARIO
ALTER TABLE "USR_IDENTIPAT_IA"."TM_USUARIO" RENAME COLUMN "user_id" TO "NU_ID_USUARIO";
ALTER TABLE "USR_IDENTIPAT_IA"."TM_USUARIO" RENAME COLUMN "password" TO "VC_CLAVE";
ALTER TABLE "USR_IDENTIPAT_IA"."TM_USUARIO" RENAME COLUMN "first_name" TO "VC_NOMBRES";
ALTER TABLE "USR_IDENTIPAT_IA"."TM_USUARIO" RENAME COLUMN "paternal_last_name" TO "VC_APELLIDO_PATERNO";
ALTER TABLE "USR_IDENTIPAT_IA"."TM_USUARIO" RENAME COLUMN "maternal_last_name" TO "VC_APELLIDO_MATERNO";
ALTER TABLE "USR_IDENTIPAT_IA"."TM_USUARIO" RENAME COLUMN "doi" TO "VC_DOCUMENTO_IDENTIDAD";
ALTER TABLE "USR_IDENTIPAT_IA"."TM_USUARIO" RENAME COLUMN "doi_type" TO "VC_TIPO_DOCUMENTO";
ALTER TABLE "USR_IDENTIPAT_IA"."TM_USUARIO" RENAME COLUMN "birth_date" TO "DT_FECHA_NACIMIENTO";
ALTER TABLE "USR_IDENTIPAT_IA"."TM_USUARIO" RENAME COLUMN "gender" TO "VC_GENERO";
ALTER TABLE "USR_IDENTIPAT_IA"."TM_USUARIO" RENAME COLUMN "email" TO "VC_CORREO";
ALTER TABLE "USR_IDENTIPAT_IA"."TM_USUARIO" RENAME COLUMN "mobile_phone" TO "VC_CELULAR";
ALTER TABLE "USR_IDENTIPAT_IA"."TM_USUARIO" RENAME COLUMN "user_type" TO "VC_TIPO_USUARIO";
ALTER TABLE "USR_IDENTIPAT_IA"."TM_USUARIO" RENAME COLUMN "profession" TO "VC_PROFESION";
ALTER TABLE "USR_IDENTIPAT_IA"."TM_USUARIO" RENAME COLUMN "status" TO "VC_ESTADO";
ALTER TABLE "USR_IDENTIPAT_IA"."TM_USUARIO" ADD COLUMN "VC_USR_INS" VARCHAR(35) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TM_USUARIO" RENAME COLUMN "creation_date" TO "DT_FECHA_INS";
-- Sin filas por precondición: no se interpreta ni convierte una fecha histórica.
ALTER TABLE "USR_IDENTIPAT_IA"."TM_USUARIO" ALTER COLUMN "DT_FECHA_INS" TYPE TIMESTAMPTZ USING NULL::TIMESTAMPTZ;
ALTER TABLE "USR_IDENTIPAT_IA"."TM_USUARIO" ALTER COLUMN "DT_FECHA_INS" SET NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TM_USUARIO" ADD COLUMN "VC_HOST_INS" VARCHAR(80) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TM_USUARIO" ADD COLUMN "VC_USR_UPD" VARCHAR(35);
ALTER TABLE "USR_IDENTIPAT_IA"."TM_USUARIO" ADD COLUMN "DT_FECHA_UPD" TIMESTAMPTZ;
ALTER TABLE "USR_IDENTIPAT_IA"."TM_USUARIO" ADD COLUMN "VC_HOST_UPD" VARCHAR(80);

-- standard_sessions -> TE_SESION_ESTANDAR
ALTER TABLE "USR_IDENTIPAT_IA"."TE_SESION_ESTANDAR" RENAME COLUMN "session_id" TO "UU_ID_SESION";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_SESION_ESTANDAR" RENAME COLUMN "user_id" TO "NU_ID_USUARIO";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_SESION_ESTANDAR" RENAME COLUMN "token_hash" TO "BY_HASH_TOKEN";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_SESION_ESTANDAR" RENAME COLUMN "status" TO "VC_ESTADO";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_SESION_ESTANDAR" RENAME COLUMN "last_activity_at" TO "DT_ULTIMA_ACTIVIDAD";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_SESION_ESTANDAR" RENAME COLUMN "expires_at" TO "DT_FECHA_EXPIRACION";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_SESION_ESTANDAR" RENAME COLUMN "absolute_expires_at" TO "DT_EXPIRACION_ABSOLUTA";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_SESION_ESTANDAR" RENAME COLUMN "closed_at" TO "DT_FECHA_CIERRE";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_SESION_ESTANDAR" RENAME COLUMN "close_reason" TO "VC_MOTIVO_CIERRE";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_SESION_ESTANDAR" ADD COLUMN "VC_USR_INS" VARCHAR(35) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TE_SESION_ESTANDAR" RENAME COLUMN "created_at" TO "DT_FECHA_INS";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_SESION_ESTANDAR" ADD COLUMN "VC_HOST_INS" VARCHAR(80) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TE_SESION_ESTANDAR" ADD COLUMN "VC_USR_UPD" VARCHAR(35);
ALTER TABLE "USR_IDENTIPAT_IA"."TE_SESION_ESTANDAR" ADD COLUMN "DT_FECHA_UPD" TIMESTAMPTZ;
ALTER TABLE "USR_IDENTIPAT_IA"."TE_SESION_ESTANDAR" ADD COLUMN "VC_HOST_UPD" VARCHAR(80);

-- consent_events -> TH_EVENTO_CONSENTIMIENTO
ALTER TABLE "USR_IDENTIPAT_IA"."TH_EVENTO_CONSENTIMIENTO" RENAME COLUMN "consent_event_id" TO "UU_ID_EVENTO_CONSENTIMIENTO";
ALTER TABLE "USR_IDENTIPAT_IA"."TH_EVENTO_CONSENTIMIENTO" RENAME COLUMN "session_id" TO "UU_ID_SESION";
ALTER TABLE "USR_IDENTIPAT_IA"."TH_EVENTO_CONSENTIMIENTO" RENAME COLUMN "user_id" TO "NU_ID_USUARIO";
ALTER TABLE "USR_IDENTIPAT_IA"."TH_EVENTO_CONSENTIMIENTO" RENAME COLUMN "consent_version" TO "VC_VERSION_CONSENTIMIENTO";
ALTER TABLE "USR_IDENTIPAT_IA"."TH_EVENTO_CONSENTIMIENTO" RENAME COLUMN "consent_document_hash" TO "VC_HASH_DOCUMENTO";
ALTER TABLE "USR_IDENTIPAT_IA"."TH_EVENTO_CONSENTIMIENTO" RENAME COLUMN "decision" TO "VC_DECISION";
ALTER TABLE "USR_IDENTIPAT_IA"."TH_EVENTO_CONSENTIMIENTO" RENAME COLUMN "source" TO "VC_ORIGEN";
ALTER TABLE "USR_IDENTIPAT_IA"."TH_EVENTO_CONSENTIMIENTO" RENAME COLUMN "decided_at" TO "DT_FECHA_DECISION";
ALTER TABLE "USR_IDENTIPAT_IA"."TH_EVENTO_CONSENTIMIENTO" ADD COLUMN "VC_USR_INS" VARCHAR(35) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TH_EVENTO_CONSENTIMIENTO" ADD COLUMN "DT_FECHA_INS" TIMESTAMPTZ NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TH_EVENTO_CONSENTIMIENTO" ADD COLUMN "VC_HOST_INS" VARCHAR(80) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TH_EVENTO_CONSENTIMIENTO" ADD COLUMN "VC_USR_UPD" VARCHAR(35);
ALTER TABLE "USR_IDENTIPAT_IA"."TH_EVENTO_CONSENTIMIENTO" ADD COLUMN "DT_FECHA_UPD" TIMESTAMPTZ;
ALTER TABLE "USR_IDENTIPAT_IA"."TH_EVENTO_CONSENTIMIENTO" ADD COLUMN "VC_HOST_UPD" VARCHAR(80);

-- analyses -> TT_ANALISIS
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ANALISIS" RENAME COLUMN "analysis_id" TO "UU_ID_ANALISIS";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ANALISIS" RENAME COLUMN "user_id" TO "NU_ID_USUARIO";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ANALISIS" RENAME COLUMN "session_id" TO "UU_ID_SESION";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ANALISIS" RENAME COLUMN "consent_event_id" TO "UU_ID_EVENTO_CONSENTIMIENTO";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ANALISIS" RENAME COLUMN "input_type" TO "VC_TIPO_ENTRADA";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ANALISIS" RENAME COLUMN "status" TO "VC_ESTADO";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ANALISIS" RENAME COLUMN "started_at" TO "DT_FECHA_INICIO";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ANALISIS" RENAME COLUMN "completed_at" TO "DT_FECHA_COMPLETADO";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ANALISIS" RENAME COLUMN "failed_at" TO "DT_FECHA_FALLO";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ANALISIS" RENAME COLUMN "updated_at" TO "DT_ULTIMO_CAMBIO";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ANALISIS" RENAME COLUMN "failure_code" TO "VC_CODIGO_FALLO";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ANALISIS" RENAME COLUMN "failure_message" TO "VC_MENSAJE_FALLO";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ANALISIS" RENAME COLUMN "next_attempt_at" TO "DT_PROXIMO_INTENTO";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ANALISIS" RENAME COLUMN "lease_owner" TO "VC_PROPIETARIO_LEASE";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ANALISIS" RENAME COLUMN "lease_until" TO "DT_FIN_LEASE";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ANALISIS" RENAME COLUMN "terms_acceptance_id" TO "UU_ID_ACEPTACION";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ANALISIS" ADD COLUMN "VC_USR_INS" VARCHAR(35) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ANALISIS" RENAME COLUMN "created_at" TO "DT_FECHA_INS";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ANALISIS" ADD COLUMN "VC_HOST_INS" VARCHAR(80) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ANALISIS" ADD COLUMN "VC_USR_UPD" VARCHAR(35);
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ANALISIS" ADD COLUMN "DT_FECHA_UPD" TIMESTAMPTZ;
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ANALISIS" ADD COLUMN "VC_HOST_UPD" VARCHAR(80);

-- analysis_inputs -> TT_ENTRADA_ANALISIS
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ENTRADA_ANALISIS" RENAME COLUMN "analysis_id" TO "UU_ID_ANALISIS";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ENTRADA_ANALISIS" RENAME COLUMN "original_text" TO "CL_TEXTO_ORIGINAL";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ENTRADA_ANALISIS" RENAME COLUMN "processed_text" TO "CL_TEXTO_PROCESADO";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ENTRADA_ANALISIS" RENAME COLUMN "source_metadata" TO "JS_METADATA_ORIGEN";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ENTRADA_ANALISIS" RENAME COLUMN "processed_at" TO "DT_FECHA_PROCESAMIENTO";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ENTRADA_ANALISIS" ADD COLUMN "VC_USR_INS" VARCHAR(35) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ENTRADA_ANALISIS" RENAME COLUMN "created_at" TO "DT_FECHA_INS";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ENTRADA_ANALISIS" ADD COLUMN "VC_HOST_INS" VARCHAR(80) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ENTRADA_ANALISIS" ADD COLUMN "VC_USR_UPD" VARCHAR(35);
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ENTRADA_ANALISIS" ADD COLUMN "DT_FECHA_UPD" TIMESTAMPTZ;
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ENTRADA_ANALISIS" ADD COLUMN "VC_HOST_UPD" VARCHAR(80);

-- ai_invocations -> TE_INVOCACION_IA
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME COLUMN "invocation_id" TO "UU_ID_INVOCACION";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME COLUMN "analysis_id" TO "UU_ID_ANALISIS";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME COLUMN "attempt_number" TO "NU_NUMERO_INTENTO";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME COLUMN "status" TO "VC_ESTADO";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME COLUMN "provider" TO "VC_PROVEEDOR";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME COLUMN "model" TO "VC_MODELO";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME COLUMN "provider_request_id" TO "VC_ID_SOLICITUD_PROVEEDOR";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME COLUMN "prompt_id" TO "VC_ID_PROMPT";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME COLUMN "prompt_version" TO "VC_VERSION_PROMPT";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME COLUMN "template_hash" TO "VC_HASH_PLANTILLA";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME COLUMN "rendered_hash" TO "VC_HASH_RENDERIZADO";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME COLUMN "rendered_prompt_snapshot" TO "CL_PROMPT_RENDERIZADO";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME COLUMN "output_schema_id" TO "VC_ID_ESQUEMA_SALIDA";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME COLUMN "output_schema_version" TO "VC_VERSION_ESQUEMA_SALIDA";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME COLUMN "request_parameters" TO "JS_PARAMETROS_SOLICITUD";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME COLUMN "raw_provider_response" TO "JS_RESPUESTA_CRUDA";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME COLUMN "structured_provider_response" TO "JS_RESPUESTA_ESTRUCTURADA";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME COLUMN "input_tokens" TO "NU_TOKENS_ENTRADA";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME COLUMN "output_tokens" TO "NU_TOKENS_SALIDA";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME COLUMN "total_tokens" TO "NU_TOKENS_TOTAL";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME COLUMN "token_usage" TO "JS_USO_TOKENS";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME COLUMN "latency_ms" TO "NU_LATENCIA_MS";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME COLUMN "finish_reason" TO "VC_MOTIVO_FINALIZACION";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME COLUMN "error_code" TO "VC_CODIGO_ERROR";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME COLUMN "error_message" TO "VC_MENSAJE_ERROR";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME COLUMN "retryable" TO "BL_REINTENTABLE";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME COLUMN "completed_at" TO "DT_FECHA_COMPLETADO";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" ADD COLUMN "VC_USR_INS" VARCHAR(35) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME COLUMN "created_at" TO "DT_FECHA_INS";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" ADD COLUMN "VC_HOST_INS" VARCHAR(80) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" ADD COLUMN "VC_USR_UPD" VARCHAR(35);
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" ADD COLUMN "DT_FECHA_UPD" TIMESTAMPTZ;
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" ADD COLUMN "VC_HOST_UPD" VARCHAR(80);

-- analysis_results -> TT_RESULTADO_ANALISIS
ALTER TABLE "USR_IDENTIPAT_IA"."TT_RESULTADO_ANALISIS" RENAME COLUMN "analysis_id" TO "UU_ID_ANALISIS";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_RESULTADO_ANALISIS" RENAME COLUMN "schema_version" TO "VC_VERSION_ESQUEMA";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_RESULTADO_ANALISIS" RENAME COLUMN "result_json" TO "JS_RESULTADO";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_RESULTADO_ANALISIS" ADD COLUMN "VC_USR_INS" VARCHAR(35) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TT_RESULTADO_ANALISIS" RENAME COLUMN "created_at" TO "DT_FECHA_INS";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_RESULTADO_ANALISIS" ADD COLUMN "VC_HOST_INS" VARCHAR(80) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TT_RESULTADO_ANALISIS" ADD COLUMN "VC_USR_UPD" VARCHAR(35);
ALTER TABLE "USR_IDENTIPAT_IA"."TT_RESULTADO_ANALISIS" ADD COLUMN "DT_FECHA_UPD" TIMESTAMPTZ;
ALTER TABLE "USR_IDENTIPAT_IA"."TT_RESULTADO_ANALISIS" ADD COLUMN "VC_HOST_UPD" VARCHAR(80);

-- report_disclaimers -> TG_AVISO_REPORTE
ALTER TABLE "USR_IDENTIPAT_IA"."TG_AVISO_REPORTE" RENAME COLUMN "disclaimer_id" TO "UU_ID_AVISO";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_AVISO_REPORTE" RENAME COLUMN "version" TO "NU_VERSION";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_AVISO_REPORTE" RENAME COLUMN "title" TO "VC_TITULO";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_AVISO_REPORTE" RENAME COLUMN "content" TO "CL_CONTENIDO";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_AVISO_REPORTE" RENAME COLUMN "content_sha256" TO "CH_HASH_CONTENIDO";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_AVISO_REPORTE" RENAME COLUMN "status" TO "VC_ESTADO";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_AVISO_REPORTE" RENAME COLUMN "created_source" TO "VC_ORIGEN_REGISTRO";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_AVISO_REPORTE" RENAME COLUMN "created_by" TO "NU_ID_USUARIO_CREADOR";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_AVISO_REPORTE" RENAME COLUMN "updated_by" TO "NU_ID_USUARIO_EDITOR";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_AVISO_REPORTE" RENAME COLUMN "updated_at" TO "DT_FECHA_EDICION";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_AVISO_REPORTE" RENAME COLUMN "activated_by" TO "NU_ID_USUARIO_ACTIVADOR";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_AVISO_REPORTE" RENAME COLUMN "activated_at" TO "DT_FECHA_ACTIVACION";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_AVISO_REPORTE" RENAME COLUMN "retired_at" TO "DT_FECHA_RETIRO";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_AVISO_REPORTE" ADD COLUMN "VC_USR_INS" VARCHAR(35) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TG_AVISO_REPORTE" RENAME COLUMN "created_at" TO "DT_FECHA_INS";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_AVISO_REPORTE" ADD COLUMN "VC_HOST_INS" VARCHAR(80) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TG_AVISO_REPORTE" ADD COLUMN "VC_USR_UPD" VARCHAR(35);
ALTER TABLE "USR_IDENTIPAT_IA"."TG_AVISO_REPORTE" ADD COLUMN "DT_FECHA_UPD" TIMESTAMPTZ;
ALTER TABLE "USR_IDENTIPAT_IA"."TG_AVISO_REPORTE" ADD COLUMN "VC_HOST_UPD" VARCHAR(80);

-- analysis_report_contexts -> TT_CONTEXTO_REPORTE
ALTER TABLE "USR_IDENTIPAT_IA"."TT_CONTEXTO_REPORTE" RENAME COLUMN "analysis_id" TO "UU_ID_ANALISIS";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_CONTEXTO_REPORTE" RENAME COLUMN "disclaimer_id" TO "UU_ID_AVISO";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_CONTEXTO_REPORTE" RENAME COLUMN "report_version" TO "VC_VERSION_REPORTE";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_CONTEXTO_REPORTE" ADD COLUMN "VC_USR_INS" VARCHAR(35) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TT_CONTEXTO_REPORTE" RENAME COLUMN "created_at" TO "DT_FECHA_INS";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_CONTEXTO_REPORTE" ADD COLUMN "VC_HOST_INS" VARCHAR(80) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TT_CONTEXTO_REPORTE" ADD COLUMN "VC_USR_UPD" VARCHAR(35);
ALTER TABLE "USR_IDENTIPAT_IA"."TT_CONTEXTO_REPORTE" ADD COLUMN "DT_FECHA_UPD" TIMESTAMPTZ;
ALTER TABLE "USR_IDENTIPAT_IA"."TT_CONTEXTO_REPORTE" ADD COLUMN "VC_HOST_UPD" VARCHAR(80);

-- protection_guide_version_counters -> TG_CONTADOR_VERSION_GUIA
ALTER TABLE "USR_IDENTIPAT_IA"."TG_CONTADOR_VERSION_GUIA" RENAME COLUMN "protection_type" TO "VC_TIPO_PROTECCION";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_CONTADOR_VERSION_GUIA" RENAME COLUMN "next_version" TO "NU_SIGUIENTE_VERSION";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_CONTADOR_VERSION_GUIA" ADD COLUMN "VC_USR_INS" VARCHAR(35) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TG_CONTADOR_VERSION_GUIA" ADD COLUMN "DT_FECHA_INS" TIMESTAMPTZ NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TG_CONTADOR_VERSION_GUIA" ADD COLUMN "VC_HOST_INS" VARCHAR(80) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TG_CONTADOR_VERSION_GUIA" ADD COLUMN "VC_USR_UPD" VARCHAR(35);
ALTER TABLE "USR_IDENTIPAT_IA"."TG_CONTADOR_VERSION_GUIA" ADD COLUMN "DT_FECHA_UPD" TIMESTAMPTZ;
ALTER TABLE "USR_IDENTIPAT_IA"."TG_CONTADOR_VERSION_GUIA" ADD COLUMN "VC_HOST_UPD" VARCHAR(80);

-- protection_guides -> TC_GUIA_PROTECCION
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" RENAME COLUMN "guide_id" TO "UU_ID_GUIA";
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" RENAME COLUMN "protection_type" TO "VC_TIPO_PROTECCION";
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" RENAME COLUMN "version" TO "NU_VERSION";
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" RENAME COLUMN "status" TO "VC_ESTADO";
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" RENAME COLUMN "short_description" TO "VC_DESCRIPCION_CORTA";
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" RENAME COLUMN "next_steps_content_html" TO "CL_CONTENIDO_PASOS_HTML";
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" RENAME COLUMN "content_sha256" TO "CH_HASH_CONTENIDO";
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" RENAME COLUMN "created_source" TO "VC_ORIGEN_REGISTRO";
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" RENAME COLUMN "created_by" TO "NU_ID_USUARIO_CREADOR";
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" RENAME COLUMN "updated_by" TO "NU_ID_USUARIO_EDITOR";
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" RENAME COLUMN "updated_at" TO "DT_FECHA_EDICION";
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" RENAME COLUMN "activated_by" TO "NU_ID_USUARIO_ACTIVADOR";
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" RENAME COLUMN "activated_at" TO "DT_FECHA_ACTIVACION";
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" RENAME COLUMN "retired_at" TO "DT_FECHA_RETIRO";
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" RENAME COLUMN "last_verified_at" TO "DT_ULTIMA_VERIFICACION";
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" ADD COLUMN "VC_USR_INS" VARCHAR(35) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" RENAME COLUMN "created_at" TO "DT_FECHA_INS";
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" ADD COLUMN "VC_HOST_INS" VARCHAR(80) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" ADD COLUMN "VC_USR_UPD" VARCHAR(35);
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" ADD COLUMN "DT_FECHA_UPD" TIMESTAMPTZ;
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" ADD COLUMN "VC_HOST_UPD" VARCHAR(80);

-- guidance_views -> TE_VISUALIZACION_GUIA
ALTER TABLE "USR_IDENTIPAT_IA"."TE_VISUALIZACION_GUIA" RENAME COLUMN "guidance_view_id" TO "UU_ID_VISUALIZACION";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_VISUALIZACION_GUIA" RENAME COLUMN "analysis_id" TO "UU_ID_ANALISIS";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_VISUALIZACION_GUIA" RENAME COLUMN "protection_type" TO "VC_TIPO_PROTECCION";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_VISUALIZACION_GUIA" RENAME COLUMN "guide_version" TO "NU_VERSION_GUIA";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_VISUALIZACION_GUIA" RENAME COLUMN "first_viewed_at" TO "DT_PRIMERA_VISUALIZACION";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_VISUALIZACION_GUIA" ADD COLUMN "VC_USR_INS" VARCHAR(35) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TE_VISUALIZACION_GUIA" ADD COLUMN "DT_FECHA_INS" TIMESTAMPTZ NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TE_VISUALIZACION_GUIA" ADD COLUMN "VC_HOST_INS" VARCHAR(80) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TE_VISUALIZACION_GUIA" ADD COLUMN "VC_USR_UPD" VARCHAR(35);
ALTER TABLE "USR_IDENTIPAT_IA"."TE_VISUALIZACION_GUIA" ADD COLUMN "DT_FECHA_UPD" TIMESTAMPTZ;
ALTER TABLE "USR_IDENTIPAT_IA"."TE_VISUALIZACION_GUIA" ADD COLUMN "VC_HOST_UPD" VARCHAR(80);

-- legal_document_history -> TH_DOCUMENTO_LEGAL
ALTER TABLE "USR_IDENTIPAT_IA"."TH_DOCUMENTO_LEGAL" RENAME COLUMN "content_sha256" TO "CH_HASH_CONTENIDO";
ALTER TABLE "USR_IDENTIPAT_IA"."TH_DOCUMENTO_LEGAL" RENAME COLUMN "title" TO "VC_TITULO";
ALTER TABLE "USR_IDENTIPAT_IA"."TH_DOCUMENTO_LEGAL" RENAME COLUMN "content_html" TO "CL_CONTENIDO_HTML";
ALTER TABLE "USR_IDENTIPAT_IA"."TH_DOCUMENTO_LEGAL" RENAME COLUMN "captured_at" TO "DT_FECHA_CAPTURA";
ALTER TABLE "USR_IDENTIPAT_IA"."TH_DOCUMENTO_LEGAL" ADD COLUMN "VC_USR_INS" VARCHAR(35) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TH_DOCUMENTO_LEGAL" ADD COLUMN "DT_FECHA_INS" TIMESTAMPTZ NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TH_DOCUMENTO_LEGAL" ADD COLUMN "VC_HOST_INS" VARCHAR(80) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TH_DOCUMENTO_LEGAL" ADD COLUMN "VC_USR_UPD" VARCHAR(35);
ALTER TABLE "USR_IDENTIPAT_IA"."TH_DOCUMENTO_LEGAL" ADD COLUMN "DT_FECHA_UPD" TIMESTAMPTZ;
ALTER TABLE "USR_IDENTIPAT_IA"."TH_DOCUMENTO_LEGAL" ADD COLUMN "VC_HOST_UPD" VARCHAR(80);

-- legal_document -> TG_DOCUMENTO_LEGAL
ALTER TABLE "USR_IDENTIPAT_IA"."TG_DOCUMENTO_LEGAL" RENAME COLUMN "document_id" TO "UU_ID_DOCUMENTO_LEGAL";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_DOCUMENTO_LEGAL" RENAME COLUMN "singleton_key" TO "NU_CLAVE_UNICA";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_DOCUMENTO_LEGAL" RENAME COLUMN "title" TO "VC_TITULO";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_DOCUMENTO_LEGAL" RENAME COLUMN "content_html" TO "CL_CONTENIDO_HTML";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_DOCUMENTO_LEGAL" RENAME COLUMN "content_sha256" TO "CH_HASH_CONTENIDO";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_DOCUMENTO_LEGAL" RENAME COLUMN "updated_by" TO "NU_ID_USUARIO_EDITOR";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_DOCUMENTO_LEGAL" RENAME COLUMN "updated_at" TO "DT_FECHA_VIGENCIA";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_DOCUMENTO_LEGAL" ADD COLUMN "VC_USR_INS" VARCHAR(35) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TG_DOCUMENTO_LEGAL" ADD COLUMN "DT_FECHA_INS" TIMESTAMPTZ NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TG_DOCUMENTO_LEGAL" ADD COLUMN "VC_HOST_INS" VARCHAR(80) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TG_DOCUMENTO_LEGAL" ADD COLUMN "VC_USR_UPD" VARCHAR(35);
ALTER TABLE "USR_IDENTIPAT_IA"."TG_DOCUMENTO_LEGAL" ADD COLUMN "DT_FECHA_UPD" TIMESTAMPTZ;
ALTER TABLE "USR_IDENTIPAT_IA"."TG_DOCUMENTO_LEGAL" ADD COLUMN "VC_HOST_UPD" VARCHAR(80);

-- user_terms_acceptances -> TH_ACEPTACION_TERMINOS
ALTER TABLE "USR_IDENTIPAT_IA"."TH_ACEPTACION_TERMINOS" RENAME COLUMN "acceptance_id" TO "UU_ID_ACEPTACION";
ALTER TABLE "USR_IDENTIPAT_IA"."TH_ACEPTACION_TERMINOS" RENAME COLUMN "user_id" TO "NU_ID_USUARIO";
ALTER TABLE "USR_IDENTIPAT_IA"."TH_ACEPTACION_TERMINOS" RENAME COLUMN "accepted_content_sha256" TO "CH_HASH_CONTENIDO_ACEPTADO";
ALTER TABLE "USR_IDENTIPAT_IA"."TH_ACEPTACION_TERMINOS" RENAME COLUMN "accepted_document_updated_at" TO "DT_VIGENCIA_ACEPTADA";
ALTER TABLE "USR_IDENTIPAT_IA"."TH_ACEPTACION_TERMINOS" RENAME COLUMN "accepted_at" TO "DT_FECHA_ACEPTACION";
ALTER TABLE "USR_IDENTIPAT_IA"."TH_ACEPTACION_TERMINOS" RENAME COLUMN "source" TO "VC_ORIGEN";
ALTER TABLE "USR_IDENTIPAT_IA"."TH_ACEPTACION_TERMINOS" ADD COLUMN "VC_USR_INS" VARCHAR(35) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TH_ACEPTACION_TERMINOS" ADD COLUMN "DT_FECHA_INS" TIMESTAMPTZ NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TH_ACEPTACION_TERMINOS" ADD COLUMN "VC_HOST_INS" VARCHAR(80) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TH_ACEPTACION_TERMINOS" ADD COLUMN "VC_USR_UPD" VARCHAR(35);
ALTER TABLE "USR_IDENTIPAT_IA"."TH_ACEPTACION_TERMINOS" ADD COLUMN "DT_FECHA_UPD" TIMESTAMPTZ;
ALTER TABLE "USR_IDENTIPAT_IA"."TH_ACEPTACION_TERMINOS" ADD COLUMN "VC_HOST_UPD" VARCHAR(80);

-- analysis_admissions -> TT_ADMISION_ANALISIS
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS" RENAME COLUMN "admission_id" TO "UU_ID_ADMISION";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS" RENAME COLUMN "user_id" TO "NU_ID_USUARIO";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS" RENAME COLUMN "analysis_id" TO "UU_ID_ANALISIS";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS" RENAME COLUMN "input_type" TO "VC_TIPO_ENTRADA";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS" RENAME COLUMN "actor_mode" TO "VC_MODO_ACTOR";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS" RENAME COLUMN "state" TO "VC_ESTADO";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS" RENAME COLUMN "reserved_at" TO "DT_FECHA_RESERVA";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS" RENAME COLUMN "expires_at" TO "DT_FECHA_EXPIRACION";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS" RENAME COLUMN "accepted_at" TO "DT_FECHA_ADMISION";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS" RENAME COLUMN "released_at" TO "DT_FECHA_LIBERACION";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS" ADD COLUMN "VC_USR_INS" VARCHAR(35) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS" ADD COLUMN "DT_FECHA_INS" TIMESTAMPTZ NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS" ADD COLUMN "VC_HOST_INS" VARCHAR(80) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS" ADD COLUMN "VC_USR_UPD" VARCHAR(35);
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS" ADD COLUMN "DT_FECHA_UPD" TIMESTAMPTZ;
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS" ADD COLUMN "VC_HOST_UPD" VARCHAR(80);

-- analysis_idempotency_keys -> TE_IDEMPOTENCIA_ANALISIS
ALTER TABLE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" RENAME COLUMN "idempotency_id" TO "UU_ID_IDEMPOTENCIA";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" RENAME COLUMN "user_id" TO "NU_ID_USUARIO";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" RENAME COLUMN "actor_mode" TO "VC_MODO_ACTOR";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" RENAME COLUMN "session_id" TO "UU_ID_SESION";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" RENAME COLUMN "key_digest" TO "VC_HASH_CLAVE";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" RENAME COLUMN "payload_digest" TO "VC_HASH_SOLICITUD";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" RENAME COLUMN "input_type" TO "VC_TIPO_ENTRADA";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" RENAME COLUMN "state" TO "VC_ESTADO";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" RENAME COLUMN "claim_token" TO "UU_TOKEN_CLAIM";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" RENAME COLUMN "analysis_id" TO "UU_ID_ANALISIS";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" RENAME COLUMN "updated_at" TO "DT_ULTIMO_CAMBIO";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" RENAME COLUMN "claim_expires_at" TO "DT_EXPIRACION_CLAIM";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" RENAME COLUMN "accepted_at" TO "DT_FECHA_ADMISION";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" RENAME COLUMN "expires_at" TO "DT_FECHA_EXPIRACION";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" ADD COLUMN "VC_USR_INS" VARCHAR(35) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" RENAME COLUMN "created_at" TO "DT_FECHA_INS";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" ADD COLUMN "VC_HOST_INS" VARCHAR(80) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" ADD COLUMN "VC_USR_UPD" VARCHAR(35);
ALTER TABLE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" ADD COLUMN "DT_FECHA_UPD" TIMESTAMPTZ;
ALTER TABLE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" ADD COLUMN "VC_HOST_UPD" VARCHAR(80);

-- analysis_pdf_documents -> TT_DOCUMENTO_PDF_ANALISIS
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_PDF_ANALISIS" RENAME COLUMN "analysis_id" TO "UU_ID_ANALISIS";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_PDF_ANALISIS" RENAME COLUMN "content" TO "BY_CONTENIDO";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_PDF_ANALISIS" RENAME COLUMN "media_type" TO "VC_TIPO_MEDIA";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_PDF_ANALISIS" RENAME COLUMN "size_bytes" TO "NU_TAMANO_BYTES";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_PDF_ANALISIS" RENAME COLUMN "sha256" TO "VC_SHA256";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_PDF_ANALISIS" ADD COLUMN "VC_USR_INS" VARCHAR(35) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_PDF_ANALISIS" RENAME COLUMN "created_at" TO "DT_FECHA_INS";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_PDF_ANALISIS" ADD COLUMN "VC_HOST_INS" VARCHAR(80) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_PDF_ANALISIS" ADD COLUMN "VC_USR_UPD" VARCHAR(35);
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_PDF_ANALISIS" ADD COLUMN "DT_FECHA_UPD" TIMESTAMPTZ;
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_PDF_ANALISIS" ADD COLUMN "VC_HOST_UPD" VARCHAR(80);

-- analysis_image_documents -> TT_DOCUMENTO_IMAGEN_ANALISIS
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_IMAGEN_ANALISIS" RENAME COLUMN "analysis_id" TO "UU_ID_ANALISIS";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_IMAGEN_ANALISIS" RENAME COLUMN "content" TO "BY_CONTENIDO";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_IMAGEN_ANALISIS" RENAME COLUMN "media_type" TO "VC_TIPO_MEDIA";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_IMAGEN_ANALISIS" RENAME COLUMN "size_bytes" TO "NU_TAMANO_BYTES";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_IMAGEN_ANALISIS" RENAME COLUMN "sha256" TO "VC_SHA256";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_IMAGEN_ANALISIS" RENAME COLUMN "original_sha256" TO "VC_SHA256_ORIGINAL";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_IMAGEN_ANALISIS" RENAME COLUMN "original_size_bytes" TO "NU_TAMANO_ORIGINAL_BYTES";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_IMAGEN_ANALISIS" RENAME COLUMN "width" TO "NU_ANCHO";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_IMAGEN_ANALISIS" RENAME COLUMN "height" TO "NU_ALTO";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_IMAGEN_ANALISIS" RENAME COLUMN "normalization_version" TO "VC_VERSION_NORMALIZACION";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_IMAGEN_ANALISIS" ADD COLUMN "VC_USR_INS" VARCHAR(35) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_IMAGEN_ANALISIS" RENAME COLUMN "created_at" TO "DT_FECHA_INS";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_IMAGEN_ANALISIS" ADD COLUMN "VC_HOST_INS" VARCHAR(80) NOT NULL;
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_IMAGEN_ANALISIS" ADD COLUMN "VC_USR_UPD" VARCHAR(35);
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_IMAGEN_ANALISIS" ADD COLUMN "DT_FECHA_UPD" TIMESTAMPTZ;
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_IMAGEN_ANALISIS" ADD COLUMN "VC_HOST_UPD" VARCHAR(80);

-- 3. PK implícitas: resolver por tabla y clase p, sin adivinar nombre.
DO $c1_pk$
DECLARE r record; old_name text;
BEGIN
  FOR r IN SELECT * FROM (VALUES
    ('TM_USUARIO', 'PK_USUARIO'),
    ('TE_SESION_ESTANDAR', 'PK_SESION_ESTANDAR'),
    ('TH_EVENTO_CONSENTIMIENTO', 'PK_EVENTO_CONSENTIMIENTO'),
    ('TT_ANALISIS', 'PK_ANALISIS'),
    ('TT_ENTRADA_ANALISIS', 'PK_ENTRADA_ANALISIS'),
    ('TE_INVOCACION_IA', 'PK_INVOCACION_IA'),
    ('TT_RESULTADO_ANALISIS', 'PK_RESULTADO_ANALISIS'),
    ('TG_AVISO_REPORTE', 'PK_AVISO_REPORTE'),
    ('TT_CONTEXTO_REPORTE', 'PK_CONTEXTO_REPORTE'),
    ('TG_CONTADOR_VERSION_GUIA', 'PK_CONTADOR_VERSION_GUIA'),
    ('TC_GUIA_PROTECCION', 'PK_GUIA_PROTECCION'),
    ('TE_VISUALIZACION_GUIA', 'PK_VISUALIZACION_GUIA'),
    ('TH_DOCUMENTO_LEGAL', 'PK_H_DOCUMENTO_LEGAL'),
    ('TG_DOCUMENTO_LEGAL', 'PK_G_DOCUMENTO_LEGAL'),
    ('TH_ACEPTACION_TERMINOS', 'PK_ACEPTACION_TERMINOS'),
    ('TT_ADMISION_ANALISIS', 'PK_ADMISION_ANALISIS'),
    ('TE_IDEMPOTENCIA_ANALISIS', 'PK_IDEMPOTENCIA_ANALISIS'),
    ('TT_DOCUMENTO_PDF_ANALISIS', 'PK_DOCUMENTO_PDF_ANALISIS'),
    ('TT_DOCUMENTO_IMAGEN_ANALISIS', 'PK_DOCUMENTO_IMAGEN_ANALISIS')
  ) AS candidates(table_name, target_name) LOOP
    SELECT con.conname INTO STRICT old_name
    FROM pg_catalog.pg_constraint con
    JOIN pg_catalog.pg_class rel ON rel.oid = con.conrelid
    JOIN pg_catalog.pg_namespace ns ON ns.oid = rel.relnamespace
    WHERE ns.nspname = 'USR_IDENTIPAT_IA' AND rel.relname = r.table_name AND con.contype = 'p';
    EXECUTE format('ALTER TABLE %I.%I RENAME CONSTRAINT %I TO %I', 'USR_IDENTIPAT_IA', r.table_name, old_name, r.target_name);
  END LOOP;
END;
$c1_pk$;

-- 4. UK inline de versión del aviso: resolver por columna y clase u.
DO $c1_inline_uk$
DECLARE old_name text;
BEGIN
  SELECT con.conname INTO STRICT old_name
  FROM pg_catalog.pg_constraint con
  JOIN pg_catalog.pg_attribute a ON a.attrelid = con.conrelid AND con.conkey = ARRAY[a.attnum]
  WHERE con.conrelid = '"USR_IDENTIPAT_IA"."TG_AVISO_REPORTE"'::regclass AND con.contype = 'u' AND a.attname = 'NU_VERSION';
  EXECUTE format('ALTER TABLE %I.%I RENAME CONSTRAINT %I TO %I', 'USR_IDENTIPAT_IA', 'TG_AVISO_REPORTE', old_name, 'UK_AVISO_REPORTE_01');
END;
$c1_inline_uk$;

-- 5. FK, UK y CK funcionales: conservar definición y renombrar.

-- TM_USUARIO
ALTER TABLE "USR_IDENTIPAT_IA"."TM_USUARIO" RENAME CONSTRAINT "uk_users_doi" TO "UK_USUARIO_01";

-- TE_SESION_ESTANDAR
ALTER TABLE "USR_IDENTIPAT_IA"."TE_SESION_ESTANDAR" RENAME CONSTRAINT "fk_standard_sessions_user" TO "FK_SES_EST_USR";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_SESION_ESTANDAR" RENAME CONSTRAINT "uk_standard_sessions_token_hash" TO "UK_SESION_ESTANDAR_01";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_SESION_ESTANDAR" RENAME CONSTRAINT "uk_standard_sessions_session_user" TO "UK_SESION_ESTANDAR_02";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_SESION_ESTANDAR" RENAME CONSTRAINT "ck_standard_sessions_status" TO "CK_SESION_ESTANDAR_01";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_SESION_ESTANDAR" RENAME CONSTRAINT "ck_standard_sessions_expires_after_creation" TO "CK_SESION_ESTANDAR_02";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_SESION_ESTANDAR" RENAME CONSTRAINT "ck_standard_sessions_absolute_expires_after_creation" TO "CK_SESION_ESTANDAR_03";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_SESION_ESTANDAR" RENAME CONSTRAINT "ck_standard_sessions_expiry_within_absolute" TO "CK_SESION_ESTANDAR_04";

-- TH_EVENTO_CONSENTIMIENTO
ALTER TABLE "USR_IDENTIPAT_IA"."TH_EVENTO_CONSENTIMIENTO" RENAME CONSTRAINT "fk_consent_events_session_user" TO "FK_EVT_CONS_SES_EST";
ALTER TABLE "USR_IDENTIPAT_IA"."TH_EVENTO_CONSENTIMIENTO" RENAME CONSTRAINT "ck_consent_events_decision" TO "CK_EVENTO_CONSENTIMIENTO_01";
ALTER TABLE "USR_IDENTIPAT_IA"."TH_EVENTO_CONSENTIMIENTO" RENAME CONSTRAINT "ck_consent_events_document_hash" TO "CK_EVENTO_CONSENTIMIENTO_02";
ALTER TABLE "USR_IDENTIPAT_IA"."TH_EVENTO_CONSENTIMIENTO" RENAME CONSTRAINT "uk_consent_events_session_version" TO "UK_EVENTO_CONSENTIMIENTO_01";
ALTER TABLE "USR_IDENTIPAT_IA"."TH_EVENTO_CONSENTIMIENTO" RENAME CONSTRAINT "uk_consent_events_event_session_user" TO "UK_EVENTO_CONSENTIMIENTO_02";

-- TT_ANALISIS
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ANALISIS" RENAME CONSTRAINT "fk_analyses_user" TO "FK_ANALISIS_USR";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ANALISIS" RENAME CONSTRAINT "fk_analyses_session_user" TO "FK_ANALISIS_SES_EST";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ANALISIS" RENAME CONSTRAINT "fk_analyses_consent_session_user" TO "FK_ANALISIS_EVT_CONS";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ANALISIS" RENAME CONSTRAINT "ck_analyses_input_type" TO "CK_ANALISIS_01";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ANALISIS" RENAME CONSTRAINT "ck_analyses_status" TO "CK_ANALISIS_02";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ANALISIS" RENAME CONSTRAINT "ck_analyses_lease_pair" TO "CK_ANALISIS_03";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ANALISIS" RENAME CONSTRAINT "ck_analyses_terminal_timestamps" TO "CK_ANALISIS_04";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ANALISIS" RENAME CONSTRAINT "ck_analyses_access_context" TO "CK_ANALISIS_05";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ANALISIS" RENAME CONSTRAINT "fk_analyses_terms_acceptance_user" TO "FK_ANALISIS_ACEPT_TERM";

-- TT_ENTRADA_ANALISIS
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ENTRADA_ANALISIS" RENAME CONSTRAINT "fk_analysis_inputs_analysis" TO "FK_ENT_ANALISIS_ANALISIS";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ENTRADA_ANALISIS" RENAME CONSTRAINT "ck_analysis_inputs_source_metadata_object" TO "CK_ENTRADA_ANALISIS_01";

-- TE_INVOCACION_IA
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME CONSTRAINT "fk_ai_invocations_analysis" TO "FK_INV_IA_ANALISIS";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME CONSTRAINT "uk_ai_invocations_analysis_attempt" TO "UK_INVOCACION_IA_01";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME CONSTRAINT "ck_ai_invocations_attempt_positive" TO "CK_INVOCACION_IA_01";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME CONSTRAINT "ck_ai_invocations_status" TO "CK_INVOCACION_IA_02";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME CONSTRAINT "ck_ai_invocations_hashes" TO "CK_INVOCACION_IA_03";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" RENAME CONSTRAINT "ck_ai_invocations_token_counts" TO "CK_INVOCACION_IA_04";

-- TT_RESULTADO_ANALISIS
ALTER TABLE "USR_IDENTIPAT_IA"."TT_RESULTADO_ANALISIS" RENAME CONSTRAINT "fk_analysis_results_analysis" TO "FK_RES_ANALISIS_ANALISIS";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_RESULTADO_ANALISIS" RENAME CONSTRAINT "ck_analysis_results_json_object" TO "CK_RESULTADO_ANALISIS_01";

-- TG_AVISO_REPORTE
ALTER TABLE "USR_IDENTIPAT_IA"."TG_AVISO_REPORTE" RENAME CONSTRAINT "fk_report_disclaimers_created_by" TO "FK_AVISO_REP_USR_01";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_AVISO_REPORTE" RENAME CONSTRAINT "fk_report_disclaimers_updated_by" TO "FK_AVISO_REP_USR_02";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_AVISO_REPORTE" RENAME CONSTRAINT "fk_report_disclaimers_activated_by" TO "FK_AVISO_REP_USR_03";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_AVISO_REPORTE" RENAME CONSTRAINT "ck_report_disclaimers_version" TO "CK_AVISO_REPORTE_01";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_AVISO_REPORTE" RENAME CONSTRAINT "ck_report_disclaimers_title" TO "CK_AVISO_REPORTE_02";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_AVISO_REPORTE" RENAME CONSTRAINT "ck_report_disclaimers_content" TO "CK_AVISO_REPORTE_03";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_AVISO_REPORTE" RENAME CONSTRAINT "ck_report_disclaimers_hash" TO "CK_AVISO_REPORTE_04";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_AVISO_REPORTE" RENAME CONSTRAINT "ck_report_disclaimers_status" TO "CK_AVISO_REPORTE_05";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_AVISO_REPORTE" RENAME CONSTRAINT "ck_report_disclaimers_source" TO "CK_AVISO_REPORTE_06";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_AVISO_REPORTE" RENAME CONSTRAINT "ck_report_disclaimers_source_actor" TO "CK_AVISO_REPORTE_07";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_AVISO_REPORTE" RENAME CONSTRAINT "ck_report_disclaimers_activation" TO "CK_AVISO_REPORTE_08";

-- TT_CONTEXTO_REPORTE
ALTER TABLE "USR_IDENTIPAT_IA"."TT_CONTEXTO_REPORTE" RENAME CONSTRAINT "fk_analysis_report_contexts_analysis" TO "FK_CTX_REP_ANALISIS";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_CONTEXTO_REPORTE" RENAME CONSTRAINT "fk_analysis_report_contexts_disclaimer" TO "FK_CTX_REP_AVISO_REP";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_CONTEXTO_REPORTE" RENAME CONSTRAINT "ck_analysis_report_contexts_version" TO "CK_CONTEXTO_REPORTE_01";

-- TG_CONTADOR_VERSION_GUIA
ALTER TABLE "USR_IDENTIPAT_IA"."TG_CONTADOR_VERSION_GUIA" RENAME CONSTRAINT "ck_protection_guide_counters_type" TO "CK_CONTADOR_VERSION_GUIA_01";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_CONTADOR_VERSION_GUIA" RENAME CONSTRAINT "ck_protection_guide_counters_next_version" TO "CK_CONTADOR_VERSION_GUIA_02";

-- TC_GUIA_PROTECCION
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" RENAME CONSTRAINT "fk_protection_guides_counter" TO "FK_GUIA_PROT_CONT_GUIA";
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" RENAME CONSTRAINT "fk_protection_guides_created_by" TO "FK_GUIA_PROT_USR_01";
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" RENAME CONSTRAINT "fk_protection_guides_updated_by" TO "FK_GUIA_PROT_USR_02";
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" RENAME CONSTRAINT "fk_protection_guides_activated_by" TO "FK_GUIA_PROT_USR_03";
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" RENAME CONSTRAINT "uk_protection_guides_type_version" TO "UK_GUIA_PROTECCION_01";
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" RENAME CONSTRAINT "ck_protection_guides_type" TO "CK_GUIA_PROTECCION_01";
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" RENAME CONSTRAINT "ck_protection_guides_version" TO "CK_GUIA_PROTECCION_02";
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" RENAME CONSTRAINT "ck_protection_guides_status" TO "CK_GUIA_PROTECCION_03";
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" RENAME CONSTRAINT "ck_protection_guides_source" TO "CK_GUIA_PROTECCION_04";
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" RENAME CONSTRAINT "ck_protection_guides_short_description" TO "CK_GUIA_PROTECCION_05";
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" RENAME CONSTRAINT "ck_protection_guides_content" TO "CK_GUIA_PROTECCION_06";
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" RENAME CONSTRAINT "ck_protection_guides_hash" TO "CK_GUIA_PROTECCION_07";
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" RENAME CONSTRAINT "ck_protection_guides_source_actor" TO "CK_GUIA_PROTECCION_08";
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" RENAME CONSTRAINT "ck_protection_guides_activation" TO "CK_GUIA_PROTECCION_09";

-- TE_VISUALIZACION_GUIA
ALTER TABLE "USR_IDENTIPAT_IA"."TE_VISUALIZACION_GUIA" RENAME CONSTRAINT "fk_guidance_views_analysis" TO "FK_VIS_GUIA_ANALISIS";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_VISUALIZACION_GUIA" RENAME CONSTRAINT "fk_guidance_views_guide" TO "FK_VIS_GUIA_GUIA_PROT";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_VISUALIZACION_GUIA" RENAME CONSTRAINT "uk_guidance_views_analysis_type_version" TO "UK_VISUALIZACION_GUIA_01";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_VISUALIZACION_GUIA" RENAME CONSTRAINT "ck_guidance_views_version" TO "CK_VISUALIZACION_GUIA_01";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_VISUALIZACION_GUIA" RENAME CONSTRAINT "ck_guidance_views_type" TO "CK_VISUALIZACION_GUIA_02";

-- TH_DOCUMENTO_LEGAL
ALTER TABLE "USR_IDENTIPAT_IA"."TH_DOCUMENTO_LEGAL" RENAME CONSTRAINT "ck_legal_document_history_hash" TO "CK_H_DOCUMENTO_LEGAL_01";

-- TG_DOCUMENTO_LEGAL
ALTER TABLE "USR_IDENTIPAT_IA"."TG_DOCUMENTO_LEGAL" RENAME CONSTRAINT "uk_legal_document_singleton" TO "UK_G_DOCUMENTO_LEGAL_01";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_DOCUMENTO_LEGAL" RENAME CONSTRAINT "ck_legal_document_singleton" TO "CK_G_DOCUMENTO_LEGAL_01";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_DOCUMENTO_LEGAL" RENAME CONSTRAINT "ck_legal_document_hash" TO "CK_G_DOCUMENTO_LEGAL_02";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_DOCUMENTO_LEGAL" RENAME CONSTRAINT "fk_legal_document_history" TO "FK_G_DOC_LEGAL_H_DOC_LEGAL";
ALTER TABLE "USR_IDENTIPAT_IA"."TG_DOCUMENTO_LEGAL" RENAME CONSTRAINT "fk_legal_document_updated_by" TO "FK_G_DOC_LEGAL_USR";

-- TH_ACEPTACION_TERMINOS
ALTER TABLE "USR_IDENTIPAT_IA"."TH_ACEPTACION_TERMINOS" RENAME CONSTRAINT "fk_user_terms_acceptances_user" TO "FK_ACEPT_TERM_USR";
ALTER TABLE "USR_IDENTIPAT_IA"."TH_ACEPTACION_TERMINOS" RENAME CONSTRAINT "fk_user_terms_acceptances_history" TO "FK_ACEPT_TERM_H_DOC_LEGAL";
ALTER TABLE "USR_IDENTIPAT_IA"."TH_ACEPTACION_TERMINOS" RENAME CONSTRAINT "uk_user_terms_acceptances_user_hash_effective_at" TO "UK_ACEPTACION_TERMINOS_01";
ALTER TABLE "USR_IDENTIPAT_IA"."TH_ACEPTACION_TERMINOS" RENAME CONSTRAINT "uk_user_terms_acceptances_id_user" TO "UK_ACEPTACION_TERMINOS_02";
ALTER TABLE "USR_IDENTIPAT_IA"."TH_ACEPTACION_TERMINOS" RENAME CONSTRAINT "ck_user_terms_acceptances_hash" TO "CK_ACEPTACION_TERMINOS_01";
ALTER TABLE "USR_IDENTIPAT_IA"."TH_ACEPTACION_TERMINOS" RENAME CONSTRAINT "ck_user_terms_acceptances_source" TO "CK_ACEPTACION_TERMINOS_02";

-- TT_ADMISION_ANALISIS
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS" RENAME CONSTRAINT "fk_analysis_admissions_user" TO "FK_ADM_ANALISIS_USR";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS" RENAME CONSTRAINT "fk_analysis_admissions_analysis" TO "FK_ADM_ANALISIS_ANALISIS";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS" RENAME CONSTRAINT "uk_analysis_admissions_analysis" TO "UK_ADMISION_ANALISIS_01";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS" RENAME CONSTRAINT "ck_analysis_admissions_input_type" TO "CK_ADMISION_ANALISIS_01";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS" RENAME CONSTRAINT "ck_analysis_admissions_actor_mode" TO "CK_ADMISION_ANALISIS_02";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS" RENAME CONSTRAINT "ck_analysis_admissions_state" TO "CK_ADMISION_ANALISIS_03";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS" RENAME CONSTRAINT "ck_analysis_admissions_expiry" TO "CK_ADMISION_ANALISIS_04";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS" RENAME CONSTRAINT "ck_analysis_admissions_state_fields" TO "CK_ADMISION_ANALISIS_05";

-- TE_IDEMPOTENCIA_ANALISIS
ALTER TABLE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" RENAME CONSTRAINT "fk_analysis_idempotency_user" TO "FK_IDEMP_ANALISIS_USR";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" RENAME CONSTRAINT "fk_analysis_idempotency_session" TO "FK_IDEMP_ANALISIS_SES_EST";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" RENAME CONSTRAINT "fk_analysis_idempotency_analysis" TO "FK_IDEMP_ANALISIS_ANALISIS";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" RENAME CONSTRAINT "uk_analysis_idempotency_analysis" TO "UK_IDEMPOTENCIA_ANALISIS_01";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" RENAME CONSTRAINT "ck_analysis_idempotency_actor_mode" TO "CK_IDEMPOTENCIA_ANALISIS_01";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" RENAME CONSTRAINT "ck_analysis_idempotency_input_type" TO "CK_IDEMPOTENCIA_ANALISIS_02";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" RENAME CONSTRAINT "ck_analysis_idempotency_state" TO "CK_IDEMPOTENCIA_ANALISIS_03";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" RENAME CONSTRAINT "ck_analysis_idempotency_scope" TO "CK_IDEMPOTENCIA_ANALISIS_04";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" RENAME CONSTRAINT "ck_analysis_idempotency_expiry" TO "CK_IDEMPOTENCIA_ANALISIS_05";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" RENAME CONSTRAINT "ck_analysis_idempotency_state_fields" TO "CK_IDEMPOTENCIA_ANALISIS_06";
ALTER TABLE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" RENAME CONSTRAINT "ck_analysis_idempotency_claim_within_retention" TO "CK_IDEMPOTENCIA_ANALISIS_07";

-- TT_DOCUMENTO_PDF_ANALISIS
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_PDF_ANALISIS" RENAME CONSTRAINT "fk_analysis_pdf_documents_analysis" TO "FK_DOC_PDF_ANALISIS";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_PDF_ANALISIS" RENAME CONSTRAINT "ck_analysis_pdf_documents_media_type" TO "CK_DOCUMENTO_PDF_ANALISIS_01";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_PDF_ANALISIS" RENAME CONSTRAINT "ck_analysis_pdf_documents_size" TO "CK_DOCUMENTO_PDF_ANALISIS_02";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_PDF_ANALISIS" RENAME CONSTRAINT "ck_analysis_pdf_documents_sha256" TO "CK_DOCUMENTO_PDF_ANALISIS_03";

-- TT_DOCUMENTO_IMAGEN_ANALISIS
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_IMAGEN_ANALISIS" RENAME CONSTRAINT "fk_analysis_image_documents_analysis" TO "FK_DOC_IMG_ANALISIS";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_IMAGEN_ANALISIS" RENAME CONSTRAINT "ck_analysis_image_documents_media_type" TO "CK_DOC_IMG_01";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_IMAGEN_ANALISIS" RENAME CONSTRAINT "ck_analysis_image_documents_size" TO "CK_DOC_IMG_02";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_IMAGEN_ANALISIS" RENAME CONSTRAINT "ck_analysis_image_documents_hashes" TO "CK_DOC_IMG_03";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_IMAGEN_ANALISIS" RENAME CONSTRAINT "ck_analysis_image_documents_dimensions" TO "CK_DOC_IMG_04";
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_IMAGEN_ANALISIS" RENAME CONSTRAINT "ck_analysis_image_documents_version" TO "CK_DOC_IMG_05";

-- 6. Añadir los 19 CHECK de las tripletas UPD.
ALTER TABLE "USR_IDENTIPAT_IA"."TM_USUARIO" ADD CONSTRAINT "CK_USUARIO_01" CHECK (("VC_USR_UPD" IS NULL AND "DT_FECHA_UPD" IS NULL AND "VC_HOST_UPD" IS NULL) OR ("VC_USR_UPD" IS NOT NULL AND "DT_FECHA_UPD" IS NOT NULL AND "VC_HOST_UPD" IS NOT NULL));
ALTER TABLE "USR_IDENTIPAT_IA"."TE_SESION_ESTANDAR" ADD CONSTRAINT "CK_SESION_ESTANDAR_05" CHECK (("VC_USR_UPD" IS NULL AND "DT_FECHA_UPD" IS NULL AND "VC_HOST_UPD" IS NULL) OR ("VC_USR_UPD" IS NOT NULL AND "DT_FECHA_UPD" IS NOT NULL AND "VC_HOST_UPD" IS NOT NULL));
ALTER TABLE "USR_IDENTIPAT_IA"."TH_EVENTO_CONSENTIMIENTO" ADD CONSTRAINT "CK_EVENTO_CONSENTIMIENTO_03" CHECK (("VC_USR_UPD" IS NULL AND "DT_FECHA_UPD" IS NULL AND "VC_HOST_UPD" IS NULL) OR ("VC_USR_UPD" IS NOT NULL AND "DT_FECHA_UPD" IS NOT NULL AND "VC_HOST_UPD" IS NOT NULL));
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ANALISIS" ADD CONSTRAINT "CK_ANALISIS_06" CHECK (("VC_USR_UPD" IS NULL AND "DT_FECHA_UPD" IS NULL AND "VC_HOST_UPD" IS NULL) OR ("VC_USR_UPD" IS NOT NULL AND "DT_FECHA_UPD" IS NOT NULL AND "VC_HOST_UPD" IS NOT NULL));
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ENTRADA_ANALISIS" ADD CONSTRAINT "CK_ENTRADA_ANALISIS_02" CHECK (("VC_USR_UPD" IS NULL AND "DT_FECHA_UPD" IS NULL AND "VC_HOST_UPD" IS NULL) OR ("VC_USR_UPD" IS NOT NULL AND "DT_FECHA_UPD" IS NOT NULL AND "VC_HOST_UPD" IS NOT NULL));
ALTER TABLE "USR_IDENTIPAT_IA"."TE_INVOCACION_IA" ADD CONSTRAINT "CK_INVOCACION_IA_05" CHECK (("VC_USR_UPD" IS NULL AND "DT_FECHA_UPD" IS NULL AND "VC_HOST_UPD" IS NULL) OR ("VC_USR_UPD" IS NOT NULL AND "DT_FECHA_UPD" IS NOT NULL AND "VC_HOST_UPD" IS NOT NULL));
ALTER TABLE "USR_IDENTIPAT_IA"."TT_RESULTADO_ANALISIS" ADD CONSTRAINT "CK_RESULTADO_ANALISIS_02" CHECK (("VC_USR_UPD" IS NULL AND "DT_FECHA_UPD" IS NULL AND "VC_HOST_UPD" IS NULL) OR ("VC_USR_UPD" IS NOT NULL AND "DT_FECHA_UPD" IS NOT NULL AND "VC_HOST_UPD" IS NOT NULL));
ALTER TABLE "USR_IDENTIPAT_IA"."TG_AVISO_REPORTE" ADD CONSTRAINT "CK_AVISO_REPORTE_09" CHECK (("VC_USR_UPD" IS NULL AND "DT_FECHA_UPD" IS NULL AND "VC_HOST_UPD" IS NULL) OR ("VC_USR_UPD" IS NOT NULL AND "DT_FECHA_UPD" IS NOT NULL AND "VC_HOST_UPD" IS NOT NULL));
ALTER TABLE "USR_IDENTIPAT_IA"."TT_CONTEXTO_REPORTE" ADD CONSTRAINT "CK_CONTEXTO_REPORTE_02" CHECK (("VC_USR_UPD" IS NULL AND "DT_FECHA_UPD" IS NULL AND "VC_HOST_UPD" IS NULL) OR ("VC_USR_UPD" IS NOT NULL AND "DT_FECHA_UPD" IS NOT NULL AND "VC_HOST_UPD" IS NOT NULL));
ALTER TABLE "USR_IDENTIPAT_IA"."TG_CONTADOR_VERSION_GUIA" ADD CONSTRAINT "CK_CONTADOR_VERSION_GUIA_03" CHECK (("VC_USR_UPD" IS NULL AND "DT_FECHA_UPD" IS NULL AND "VC_HOST_UPD" IS NULL) OR ("VC_USR_UPD" IS NOT NULL AND "DT_FECHA_UPD" IS NOT NULL AND "VC_HOST_UPD" IS NOT NULL));
ALTER TABLE "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION" ADD CONSTRAINT "CK_GUIA_PROTECCION_10" CHECK (("VC_USR_UPD" IS NULL AND "DT_FECHA_UPD" IS NULL AND "VC_HOST_UPD" IS NULL) OR ("VC_USR_UPD" IS NOT NULL AND "DT_FECHA_UPD" IS NOT NULL AND "VC_HOST_UPD" IS NOT NULL));
ALTER TABLE "USR_IDENTIPAT_IA"."TE_VISUALIZACION_GUIA" ADD CONSTRAINT "CK_VISUALIZACION_GUIA_03" CHECK (("VC_USR_UPD" IS NULL AND "DT_FECHA_UPD" IS NULL AND "VC_HOST_UPD" IS NULL) OR ("VC_USR_UPD" IS NOT NULL AND "DT_FECHA_UPD" IS NOT NULL AND "VC_HOST_UPD" IS NOT NULL));
ALTER TABLE "USR_IDENTIPAT_IA"."TH_DOCUMENTO_LEGAL" ADD CONSTRAINT "CK_H_DOCUMENTO_LEGAL_02" CHECK (("VC_USR_UPD" IS NULL AND "DT_FECHA_UPD" IS NULL AND "VC_HOST_UPD" IS NULL) OR ("VC_USR_UPD" IS NOT NULL AND "DT_FECHA_UPD" IS NOT NULL AND "VC_HOST_UPD" IS NOT NULL));
ALTER TABLE "USR_IDENTIPAT_IA"."TG_DOCUMENTO_LEGAL" ADD CONSTRAINT "CK_G_DOCUMENTO_LEGAL_03" CHECK (("VC_USR_UPD" IS NULL AND "DT_FECHA_UPD" IS NULL AND "VC_HOST_UPD" IS NULL) OR ("VC_USR_UPD" IS NOT NULL AND "DT_FECHA_UPD" IS NOT NULL AND "VC_HOST_UPD" IS NOT NULL));
ALTER TABLE "USR_IDENTIPAT_IA"."TH_ACEPTACION_TERMINOS" ADD CONSTRAINT "CK_ACEPTACION_TERMINOS_03" CHECK (("VC_USR_UPD" IS NULL AND "DT_FECHA_UPD" IS NULL AND "VC_HOST_UPD" IS NULL) OR ("VC_USR_UPD" IS NOT NULL AND "DT_FECHA_UPD" IS NOT NULL AND "VC_HOST_UPD" IS NOT NULL));
ALTER TABLE "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS" ADD CONSTRAINT "CK_ADMISION_ANALISIS_06" CHECK (("VC_USR_UPD" IS NULL AND "DT_FECHA_UPD" IS NULL AND "VC_HOST_UPD" IS NULL) OR ("VC_USR_UPD" IS NOT NULL AND "DT_FECHA_UPD" IS NOT NULL AND "VC_HOST_UPD" IS NOT NULL));
ALTER TABLE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" ADD CONSTRAINT "CK_IDEMPOTENCIA_ANALISIS_08" CHECK (("VC_USR_UPD" IS NULL AND "DT_FECHA_UPD" IS NULL AND "VC_HOST_UPD" IS NULL) OR ("VC_USR_UPD" IS NOT NULL AND "DT_FECHA_UPD" IS NOT NULL AND "VC_HOST_UPD" IS NOT NULL));
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_PDF_ANALISIS" ADD CONSTRAINT "CK_DOCUMENTO_PDF_ANALISIS_04" CHECK (("VC_USR_UPD" IS NULL AND "DT_FECHA_UPD" IS NULL AND "VC_HOST_UPD" IS NULL) OR ("VC_USR_UPD" IS NOT NULL AND "DT_FECHA_UPD" IS NOT NULL AND "VC_HOST_UPD" IS NOT NULL));
ALTER TABLE "USR_IDENTIPAT_IA"."TT_DOCUMENTO_IMAGEN_ANALISIS" ADD CONSTRAINT "CK_DOC_IMG_06" CHECK (("VC_USR_UPD" IS NULL AND "DT_FECHA_UPD" IS NULL AND "VC_HOST_UPD" IS NULL) OR ("VC_USR_UPD" IS NOT NULL AND "DT_FECHA_UPD" IS NOT NULL AND "VC_HOST_UPD" IS NOT NULL));

-- 7. Renombrar índices explícitos trasladados con sus tablas; preservar predicados.
ALTER INDEX "USR_IDENTIPAT_IA"."idx_standard_sessions_user_id" RENAME TO "IDX_SESION_ESTANDAR_01";
ALTER INDEX "USR_IDENTIPAT_IA"."idx_standard_sessions_expires_at" RENAME TO "IDX_SESION_ESTANDAR_02";
ALTER INDEX "USR_IDENTIPAT_IA"."idx_standard_sessions_status" RENAME TO "IDX_SESION_ESTANDAR_03";
ALTER INDEX "USR_IDENTIPAT_IA"."idx_consent_events_user_id" RENAME TO "IDX_EVENTO_CONSENTIMIENTO_01";
ALTER INDEX "USR_IDENTIPAT_IA"."idx_consent_events_session_id" RENAME TO "IDX_EVENTO_CONSENTIMIENTO_02";
ALTER INDEX "USR_IDENTIPAT_IA"."idx_analyses_id_session" RENAME TO "IDX_ANALISIS_01";
ALTER INDEX "USR_IDENTIPAT_IA"."idx_analyses_claim" RENAME TO "IDX_ANALISIS_02";
ALTER INDEX "USR_IDENTIPAT_IA"."idx_ai_invocations_analysis_id" RENAME TO "IDX_INVOCACION_IA_01";
ALTER INDEX "USR_IDENTIPAT_IA"."uk_report_disclaimers_single_active" RENAME TO "UK_AVISO_REPORTE_02";
ALTER INDEX "USR_IDENTIPAT_IA"."idx_analysis_report_contexts_disclaimer_id" RENAME TO "IDX_CONTEXTO_REPORTE_01";
ALTER INDEX "USR_IDENTIPAT_IA"."uk_protection_guides_single_active" RENAME TO "UK_GUIA_PROTECCION_02";
ALTER INDEX "USR_IDENTIPAT_IA"."idx_protection_guides_type_status" RENAME TO "IDX_GUIA_PROTECCION_01";
ALTER INDEX "USR_IDENTIPAT_IA"."idx_user_terms_acceptances_user_id" RENAME TO "IDX_ACEPTACION_TERMINOS_01";
ALTER INDEX "USR_IDENTIPAT_IA"."idx_analysis_admissions_user_reserved" RENAME TO "IDX_ADMISION_ANALISIS_01";
ALTER INDEX "USR_IDENTIPAT_IA"."idx_analysis_admissions_type_state_reserved" RENAME TO "IDX_ADMISION_ANALISIS_02";
ALTER INDEX "USR_IDENTIPAT_IA"."idx_analysis_admissions_active_reservations" RENAME TO "IDX_ADMISION_ANALISIS_03";
ALTER INDEX "USR_IDENTIPAT_IA"."uk_analysis_idempotency_standard_scope" RENAME TO "UK_IDEMPOTENCIA_ANALISIS_02";
ALTER INDEX "USR_IDENTIPAT_IA"."uk_analysis_idempotency_admin_scope" RENAME TO "UK_IDEMPOTENCIA_ANALISIS_03";
ALTER INDEX "USR_IDENTIPAT_IA"."idx_analysis_idempotency_claim_expiry" RENAME TO "IDX_IDEMPOTENCIA_ANALISIS_01";
ALTER INDEX "USR_IDENTIPAT_IA"."idx_analysis_idempotency_retention_expiry" RENAME TO "IDX_IDEMPOTENCIA_ANALISIS_02";
ALTER INDEX "USR_IDENTIPAT_IA"."idx_analysis_pdf_documents_created_at" RENAME TO "IDX_DOCUMENTO_PDF_ANALISIS_01";
ALTER INDEX "USR_IDENTIPAT_IA"."idx_analysis_image_documents_created_at" RENAME TO "IDX_DOC_IMG_01";

-- 8. Secuencia identity: localizar mediante vínculo de propiedad a la columna.
-- ALTER TABLE ... SET SCHEMA trasladó la secuencia propiedad de users.user_id.
-- pg_get_serial_sequence resuelve el objeto por identity, no por nombre supuesto.
DO $c1_identity$
DECLARE seq_ref regclass; seq_schema text; seq_name text;
BEGIN
  seq_ref := pg_catalog.pg_get_serial_sequence('"USR_IDENTIPAT_IA"."TM_USUARIO"', 'NU_ID_USUARIO')::regclass;
  IF seq_ref IS NULL THEN RAISE EXCEPTION 'Secuencia de identidad de usuario ausente'; END IF;
  SELECT n.nspname, c.relname INTO STRICT seq_schema, seq_name
  FROM pg_catalog.pg_class c JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
  WHERE c.oid = seq_ref AND c.relkind = 'S';
  IF seq_schema <> 'USR_IDENTIPAT_IA' THEN RAISE EXCEPTION 'Secuencia identity no trasladada al esquema previsto'; END IF;
  EXECUTE format('ALTER SEQUENCE %I.%I RENAME TO %I', seq_schema, seq_name, 'SEQ_TM_USUARIO_NU_ID_USUARIO');
END;
$c1_identity$;

-- 9. Secuencia autónoma de aviso: origen verificado en V5.
-- Es independiente (sin OWNED BY ni DEFAULT en version); conserva START/INCREMENT
-- y su estado. El nextval() de V17 queda asociado al mismo objeto por OID.
ALTER SEQUENCE public."report_disclaimer_version_seq" SET SCHEMA "USR_IDENTIPAT_IA";
ALTER SEQUENCE "USR_IDENTIPAT_IA"."report_disclaimer_version_seq" RENAME TO "SEQ_TG_AVISO_REP_NU_VERSION";

-- C.3: postcondiciones del catálogo objetivo; toda discrepancia revierte V18.
DO $c3_catalog_postconditions$
DECLARE
  v_count bigint; v_schema oid; v_names text[]; v_table text;
  v_expected_tables text[] := ARRAY['TC_GUIA_PROTECCION','TE_IDEMPOTENCIA_ANALISIS','TE_INVOCACION_IA','TE_SESION_ESTANDAR','TE_VISUALIZACION_GUIA','TG_AVISO_REPORTE','TG_CONTADOR_VERSION_GUIA','TG_DOCUMENTO_LEGAL','TH_ACEPTACION_TERMINOS','TH_DOCUMENTO_LEGAL','TH_EVENTO_CONSENTIMIENTO','TM_USUARIO','TT_ADMISION_ANALISIS','TT_ANALISIS','TT_CONTEXTO_REPORTE','TT_DOCUMENTO_IMAGEN_ANALISIS','TT_DOCUMENTO_PDF_ANALISIS','TT_ENTRADA_ANALISIS','TT_RESULTADO_ANALISIS'];
  v_expected_constraints text[] := ARRAY['CK_ACEPTACION_TERMINOS_01','CK_ACEPTACION_TERMINOS_02','CK_ACEPTACION_TERMINOS_03','CK_ADMISION_ANALISIS_01','CK_ADMISION_ANALISIS_02','CK_ADMISION_ANALISIS_03','CK_ADMISION_ANALISIS_04','CK_ADMISION_ANALISIS_05','CK_ADMISION_ANALISIS_06','CK_ANALISIS_01','CK_ANALISIS_02','CK_ANALISIS_03','CK_ANALISIS_04','CK_ANALISIS_05','CK_ANALISIS_06','CK_AVISO_REPORTE_01','CK_AVISO_REPORTE_02','CK_AVISO_REPORTE_03','CK_AVISO_REPORTE_04','CK_AVISO_REPORTE_05','CK_AVISO_REPORTE_06','CK_AVISO_REPORTE_07','CK_AVISO_REPORTE_08','CK_AVISO_REPORTE_09','CK_CONTADOR_VERSION_GUIA_01','CK_CONTADOR_VERSION_GUIA_02','CK_CONTADOR_VERSION_GUIA_03','CK_CONTEXTO_REPORTE_01','CK_CONTEXTO_REPORTE_02','CK_DOCUMENTO_PDF_ANALISIS_01','CK_DOCUMENTO_PDF_ANALISIS_02','CK_DOCUMENTO_PDF_ANALISIS_03','CK_DOCUMENTO_PDF_ANALISIS_04','CK_DOC_IMG_01','CK_DOC_IMG_02','CK_DOC_IMG_03','CK_DOC_IMG_04','CK_DOC_IMG_05','CK_DOC_IMG_06','CK_ENTRADA_ANALISIS_01','CK_ENTRADA_ANALISIS_02','CK_EVENTO_CONSENTIMIENTO_01','CK_EVENTO_CONSENTIMIENTO_02','CK_EVENTO_CONSENTIMIENTO_03','CK_GUIA_PROTECCION_01','CK_GUIA_PROTECCION_02','CK_GUIA_PROTECCION_03','CK_GUIA_PROTECCION_04','CK_GUIA_PROTECCION_05','CK_GUIA_PROTECCION_06','CK_GUIA_PROTECCION_07','CK_GUIA_PROTECCION_08','CK_GUIA_PROTECCION_09','CK_GUIA_PROTECCION_10','CK_G_DOCUMENTO_LEGAL_01','CK_G_DOCUMENTO_LEGAL_02','CK_G_DOCUMENTO_LEGAL_03','CK_H_DOCUMENTO_LEGAL_01','CK_H_DOCUMENTO_LEGAL_02','CK_IDEMPOTENCIA_ANALISIS_01','CK_IDEMPOTENCIA_ANALISIS_02','CK_IDEMPOTENCIA_ANALISIS_03','CK_IDEMPOTENCIA_ANALISIS_04','CK_IDEMPOTENCIA_ANALISIS_05','CK_IDEMPOTENCIA_ANALISIS_06','CK_IDEMPOTENCIA_ANALISIS_07','CK_IDEMPOTENCIA_ANALISIS_08','CK_INVOCACION_IA_01','CK_INVOCACION_IA_02','CK_INVOCACION_IA_03','CK_INVOCACION_IA_04','CK_INVOCACION_IA_05','CK_RESULTADO_ANALISIS_01','CK_RESULTADO_ANALISIS_02','CK_SESION_ESTANDAR_01','CK_SESION_ESTANDAR_02','CK_SESION_ESTANDAR_03','CK_SESION_ESTANDAR_04','CK_SESION_ESTANDAR_05','CK_USUARIO_01','CK_VISUALIZACION_GUIA_01','CK_VISUALIZACION_GUIA_02','CK_VISUALIZACION_GUIA_03','FK_ACEPT_TERM_H_DOC_LEGAL','FK_ACEPT_TERM_USR','FK_ADM_ANALISIS_ANALISIS','FK_ADM_ANALISIS_USR','FK_ANALISIS_ACEPT_TERM','FK_ANALISIS_EVT_CONS','FK_ANALISIS_SES_EST','FK_ANALISIS_USR','FK_AVISO_REP_USR_01','FK_AVISO_REP_USR_02','FK_AVISO_REP_USR_03','FK_CTX_REP_ANALISIS','FK_CTX_REP_AVISO_REP','FK_DOC_IMG_ANALISIS','FK_DOC_PDF_ANALISIS','FK_ENT_ANALISIS_ANALISIS','FK_EVT_CONS_SES_EST','FK_GUIA_PROT_CONT_GUIA','FK_GUIA_PROT_USR_01','FK_GUIA_PROT_USR_02','FK_GUIA_PROT_USR_03','FK_G_DOC_LEGAL_H_DOC_LEGAL','FK_G_DOC_LEGAL_USR','FK_IDEMP_ANALISIS_ANALISIS','FK_IDEMP_ANALISIS_SES_EST','FK_IDEMP_ANALISIS_USR','FK_INV_IA_ANALISIS','FK_RES_ANALISIS_ANALISIS','FK_SES_EST_USR','FK_VIS_GUIA_ANALISIS','FK_VIS_GUIA_GUIA_PROT','PK_ACEPTACION_TERMINOS','PK_ADMISION_ANALISIS','PK_ANALISIS','PK_AVISO_REPORTE','PK_CONTADOR_VERSION_GUIA','PK_CONTEXTO_REPORTE','PK_DOCUMENTO_IMAGEN_ANALISIS','PK_DOCUMENTO_PDF_ANALISIS','PK_ENTRADA_ANALISIS','PK_EVENTO_CONSENTIMIENTO','PK_GUIA_PROTECCION','PK_G_DOCUMENTO_LEGAL','PK_H_DOCUMENTO_LEGAL','PK_IDEMPOTENCIA_ANALISIS','PK_INVOCACION_IA','PK_RESULTADO_ANALISIS','PK_SESION_ESTANDAR','PK_USUARIO','PK_VISUALIZACION_GUIA','UK_ACEPTACION_TERMINOS_01','UK_ACEPTACION_TERMINOS_02','UK_ADMISION_ANALISIS_01','UK_AVISO_REPORTE_01','UK_EVENTO_CONSENTIMIENTO_01','UK_EVENTO_CONSENTIMIENTO_02','UK_GUIA_PROTECCION_01','UK_G_DOCUMENTO_LEGAL_01','UK_IDEMPOTENCIA_ANALISIS_01','UK_INVOCACION_IA_01','UK_SESION_ESTANDAR_01','UK_SESION_ESTANDAR_02','UK_USUARIO_01','UK_VISUALIZACION_GUIA_01'];
  v_expected_indexes text[] := ARRAY['IDX_ACEPTACION_TERMINOS_01','IDX_ADMISION_ANALISIS_01','IDX_ADMISION_ANALISIS_02','IDX_ADMISION_ANALISIS_03','IDX_ANALISIS_01','IDX_ANALISIS_02','IDX_CONTEXTO_REPORTE_01','IDX_DOCUMENTO_PDF_ANALISIS_01','IDX_DOC_IMG_01','IDX_EVENTO_CONSENTIMIENTO_01','IDX_EVENTO_CONSENTIMIENTO_02','IDX_GUIA_PROTECCION_01','IDX_IDEMPOTENCIA_ANALISIS_01','IDX_IDEMPOTENCIA_ANALISIS_02','IDX_INVOCACION_IA_01','IDX_SESION_ESTANDAR_01','IDX_SESION_ESTANDAR_02','IDX_SESION_ESTANDAR_03','UK_AVISO_REPORTE_02','UK_GUIA_PROTECCION_02','UK_IDEMPOTENCIA_ANALISIS_02','UK_IDEMPOTENCIA_ANALISIS_03'];
BEGIN
  SELECT oid INTO STRICT v_schema FROM pg_namespace WHERE nspname='USR_IDENTIPAT_IA';
  SELECT count(*) INTO v_count FROM pg_class c WHERE c.relnamespace=v_schema AND c.relkind IN ('r','p');
  IF v_count <> 19 THEN RAISE EXCEPTION 'C.3: expected 19 tables, found %',v_count; END IF;
  SELECT array_agg(c.relname::text ORDER BY c.relname) INTO v_names FROM pg_class c WHERE c.relnamespace=v_schema AND c.relkind IN ('r','p');
  IF v_names IS DISTINCT FROM v_expected_tables THEN RAISE EXCEPTION 'C.3: table names do not match approved model'; END IF;
  SELECT count(*) INTO v_count FROM pg_attribute a JOIN pg_class c ON c.oid=a.attrelid WHERE c.relnamespace=v_schema AND c.relkind IN ('r','p') AND a.attnum>0 AND NOT a.attisdropped;
  IF v_count <> 290 THEN RAISE EXCEPTION 'C.3: expected 290 columns, found %',v_count; END IF;
  -- Check names and classes per table, not only global totals.
  IF EXISTS (SELECT 1 FROM pg_class t WHERE t.relnamespace=v_schema AND t.relkind IN ('r','p') AND (SELECT count(*) FROM pg_constraint c WHERE c.conrelid=t.oid AND c.contype='p')<>1) THEN RAISE EXCEPTION 'C.3: every table must have exactly one PK'; END IF;
  SELECT count(*) INTO v_count FROM pg_constraint c JOIN pg_class t ON t.oid=c.conrelid WHERE t.relnamespace=v_schema AND c.contype='p';
  IF v_count<>19 THEN RAISE EXCEPTION 'C.3: PK count differs'; END IF;
  SELECT count(*) INTO v_count FROM pg_constraint c JOIN pg_class t ON t.oid=c.conrelid WHERE t.relnamespace=v_schema AND c.contype='f';
  IF v_count<>31 THEN RAISE EXCEPTION 'C.3: FK count differs'; END IF;
  SELECT count(*) INTO v_count FROM pg_constraint c JOIN pg_class t ON t.oid=c.conrelid WHERE t.relnamespace=v_schema AND c.contype='u';
  IF v_count<>14 THEN RAISE EXCEPTION 'C.3: UK count differs'; END IF;
  SELECT count(*) INTO v_count FROM pg_constraint c JOIN pg_class t ON t.oid=c.conrelid WHERE t.relnamespace=v_schema AND c.contype='c' AND c.convalidated;
  IF v_count<>83 OR EXISTS (SELECT 1 FROM pg_constraint c JOIN pg_class t ON t.oid=c.conrelid WHERE t.relnamespace=v_schema AND c.contype='c' AND NOT c.convalidated) THEN RAISE EXCEPTION 'C.3: CK count/validation differs'; END IF;
  SELECT array_agg(c.conname::text ORDER BY c.conname) INTO v_names FROM pg_constraint c JOIN pg_class t ON t.oid=c.conrelid WHERE t.relnamespace=v_schema;
  IF v_names IS DISTINCT FROM v_expected_constraints THEN RAISE EXCEPTION 'C.3: constraint names differ from approved 147-name inventory'; END IF;
  SELECT array_agg(i.relname::text ORDER BY i.relname) INTO v_names FROM pg_index x JOIN pg_class t ON t.oid=x.indrelid JOIN pg_class i ON i.oid=x.indexrelid WHERE t.relnamespace=v_schema AND NOT EXISTS (SELECT 1 FROM pg_constraint c WHERE c.conindid=i.oid);
  IF v_names IS DISTINCT FROM v_expected_indexes THEN RAISE EXCEPTION 'C.3: explicit index names differ from approved 22-name inventory'; END IF;
  IF EXISTS (SELECT 1 FROM pg_index x JOIN pg_class t ON t.oid=x.indrelid JOIN pg_class i ON i.oid=x.indexrelid WHERE t.relnamespace=v_schema AND (NOT x.indisvalid OR NOT x.indisready)) THEN RAISE EXCEPTION 'C.3: invalid or not-ready index'; END IF;
  -- Firma de cada índice explícito: nombre, tabla propietaria, unicidad y predicado parcial.
  WITH expected(index_name,table_name,is_unique,has_predicate) AS (VALUES
    ('IDX_SESION_ESTANDAR_01','TE_SESION_ESTANDAR',FALSE,FALSE),
    ('IDX_SESION_ESTANDAR_02','TE_SESION_ESTANDAR',FALSE,FALSE),
    ('IDX_SESION_ESTANDAR_03','TE_SESION_ESTANDAR',FALSE,FALSE),
    ('IDX_EVENTO_CONSENTIMIENTO_01','TH_EVENTO_CONSENTIMIENTO',FALSE,FALSE),
    ('IDX_EVENTO_CONSENTIMIENTO_02','TH_EVENTO_CONSENTIMIENTO',FALSE,FALSE),
    ('IDX_ANALISIS_01','TT_ANALISIS',FALSE,FALSE),
    ('IDX_ANALISIS_02','TT_ANALISIS',FALSE,TRUE),
    ('IDX_INVOCACION_IA_01','TE_INVOCACION_IA',FALSE,FALSE),
    ('UK_AVISO_REPORTE_02','TG_AVISO_REPORTE',TRUE,TRUE),
    ('IDX_CONTEXTO_REPORTE_01','TT_CONTEXTO_REPORTE',FALSE,FALSE),
    ('UK_GUIA_PROTECCION_02','TC_GUIA_PROTECCION',TRUE,TRUE),
    ('IDX_GUIA_PROTECCION_01','TC_GUIA_PROTECCION',FALSE,FALSE),
    ('IDX_ACEPTACION_TERMINOS_01','TH_ACEPTACION_TERMINOS',FALSE,FALSE),
    ('IDX_ADMISION_ANALISIS_01','TT_ADMISION_ANALISIS',FALSE,FALSE),
    ('IDX_ADMISION_ANALISIS_02','TT_ADMISION_ANALISIS',FALSE,FALSE),
    ('IDX_ADMISION_ANALISIS_03','TT_ADMISION_ANALISIS',FALSE,TRUE),
    ('UK_IDEMPOTENCIA_ANALISIS_02','TE_IDEMPOTENCIA_ANALISIS',TRUE,TRUE),
    ('UK_IDEMPOTENCIA_ANALISIS_03','TE_IDEMPOTENCIA_ANALISIS',TRUE,TRUE),
    ('IDX_IDEMPOTENCIA_ANALISIS_01','TE_IDEMPOTENCIA_ANALISIS',FALSE,TRUE),
    ('IDX_IDEMPOTENCIA_ANALISIS_02','TE_IDEMPOTENCIA_ANALISIS',FALSE,FALSE),
    ('IDX_DOCUMENTO_PDF_ANALISIS_01','TT_DOCUMENTO_PDF_ANALISIS',FALSE,FALSE),
    ('IDX_DOC_IMG_01','TT_DOCUMENTO_IMAGEN_ANALISIS',FALSE,FALSE)
  ), actual AS (
    SELECT ix.relname index_name,t.relname table_name,i.indisunique is_unique,(i.indpred IS NOT NULL) has_predicate
    FROM pg_index i JOIN pg_class t ON t.oid=i.indrelid JOIN pg_class ix ON ix.oid=i.indexrelid
    WHERE t.relnamespace=v_schema AND t.relkind IN ('r','p')
      AND NOT EXISTS (SELECT 1 FROM pg_constraint c WHERE c.conindid=ix.oid)
  )
  SELECT count(*) INTO v_count FROM expected e FULL JOIN actual a USING(index_name)
  WHERE e.index_name IS NULL OR a.index_name IS NULL OR e.table_name<>a.table_name OR e.is_unique<>a.is_unique OR e.has_predicate<>a.has_predicate;
  IF v_count<>0 THEN RAISE EXCEPTION 'C.3: explicit index owner/unique/predicate signature differs by % rows',v_count; END IF;
  SELECT count(*) INTO v_count FROM pg_class WHERE relnamespace=v_schema AND relkind='S';
  IF v_count<>2 OR to_regclass('"USR_IDENTIPAT_IA"."SEQ_TM_USUARIO_NU_ID_USUARIO"') IS NULL OR to_regclass('"USR_IDENTIPAT_IA"."SEQ_TG_AVISO_REP_NU_VERSION"') IS NULL THEN RAISE EXCEPTION 'C.3: sequence inventory/names differ'; END IF;
  IF pg_get_serial_sequence('"USR_IDENTIPAT_IA"."TM_USUARIO"','NU_ID_USUARIO') IS NULL THEN RAISE EXCEPTION 'C.3: identity ownership missing'; END IF;
  IF to_regclass('public.flyway_schema_history') IS NULL THEN RAISE EXCEPTION 'C.3: public Flyway history missing'; END IF;
  IF EXISTS (SELECT 1 FROM pg_class WHERE relnamespace='public'::regnamespace AND relkind IN ('r','p','S','v','m','f') AND relname<>'flyway_schema_history') THEN RAISE EXCEPTION 'C.3: historical functional object remains in public'; END IF;

  -- Firma íntegra aprobada: 290 nombres, tipos/typmods y nullability esperados.
  WITH expected(table_name,column_name,type_name,typmod,not_null) AS (VALUES
    ('TM_USUARIO','NU_ID_USUARIO','bigint',-1,TRUE),
    ('TM_USUARIO','VC_CLAVE','character varying',259,FALSE),
    ('TM_USUARIO','VC_NOMBRES','character varying',259,FALSE),
    ('TM_USUARIO','VC_APELLIDO_PATERNO','character varying',259,FALSE),
    ('TM_USUARIO','VC_APELLIDO_MATERNO','character varying',259,FALSE),
    ('TM_USUARIO','VC_DOCUMENTO_IDENTIDAD','character varying',259,TRUE),
    ('TM_USUARIO','VC_TIPO_DOCUMENTO','character varying',259,FALSE),
    ('TM_USUARIO','DT_FECHA_NACIMIENTO','date',-1,FALSE),
    ('TM_USUARIO','VC_GENERO','character varying',259,FALSE),
    ('TM_USUARIO','VC_CORREO','character varying',259,FALSE),
    ('TM_USUARIO','VC_CELULAR','character varying',259,FALSE),
    ('TM_USUARIO','VC_TIPO_USUARIO','character varying',259,FALSE),
    ('TM_USUARIO','VC_PROFESION','character varying',259,FALSE),
    ('TM_USUARIO','VC_ESTADO','character varying',5,TRUE),
    ('TM_USUARIO','DT_FECHA_INS','timestamp with time zone',-1,TRUE),
    ('TE_SESION_ESTANDAR','UU_ID_SESION','uuid',-1,TRUE),
    ('TE_SESION_ESTANDAR','NU_ID_USUARIO','bigint',-1,TRUE),
    ('TE_SESION_ESTANDAR','BY_HASH_TOKEN','bytea',-1,TRUE),
    ('TE_SESION_ESTANDAR','VC_ESTADO','character varying',20,TRUE),
    ('TE_SESION_ESTANDAR','DT_ULTIMA_ACTIVIDAD','timestamp with time zone',-1,TRUE),
    ('TE_SESION_ESTANDAR','DT_FECHA_EXPIRACION','timestamp with time zone',-1,TRUE),
    ('TE_SESION_ESTANDAR','DT_EXPIRACION_ABSOLUTA','timestamp with time zone',-1,TRUE),
    ('TE_SESION_ESTANDAR','DT_FECHA_CIERRE','timestamp with time zone',-1,FALSE),
    ('TE_SESION_ESTANDAR','VC_MOTIVO_CIERRE','character varying',36,FALSE),
    ('TE_SESION_ESTANDAR','DT_FECHA_INS','timestamp with time zone',-1,TRUE),
    ('TH_EVENTO_CONSENTIMIENTO','UU_ID_EVENTO_CONSENTIMIENTO','uuid',-1,TRUE),
    ('TH_EVENTO_CONSENTIMIENTO','UU_ID_SESION','uuid',-1,TRUE),
    ('TH_EVENTO_CONSENTIMIENTO','NU_ID_USUARIO','bigint',-1,TRUE),
    ('TH_EVENTO_CONSENTIMIENTO','VC_VERSION_CONSENTIMIENTO','character varying',132,TRUE),
    ('TH_EVENTO_CONSENTIMIENTO','VC_HASH_DOCUMENTO','character varying',68,TRUE),
    ('TH_EVENTO_CONSENTIMIENTO','VC_DECISION','character varying',20,TRUE),
    ('TH_EVENTO_CONSENTIMIENTO','VC_ORIGEN','character varying',36,FALSE),
    ('TH_EVENTO_CONSENTIMIENTO','DT_FECHA_DECISION','timestamp with time zone',-1,TRUE),
    ('TT_ANALISIS','UU_ID_ANALISIS','uuid',-1,TRUE),
    ('TT_ANALISIS','NU_ID_USUARIO','bigint',-1,TRUE),
    ('TT_ANALISIS','UU_ID_SESION','uuid',-1,FALSE),
    ('TT_ANALISIS','UU_ID_EVENTO_CONSENTIMIENTO','uuid',-1,FALSE),
    ('TT_ANALISIS','VC_TIPO_ENTRADA','character varying',20,TRUE),
    ('TT_ANALISIS','VC_ESTADO','character varying',24,TRUE),
    ('TT_ANALISIS','DT_FECHA_INICIO','timestamp with time zone',-1,FALSE),
    ('TT_ANALISIS','DT_FECHA_COMPLETADO','timestamp with time zone',-1,FALSE),
    ('TT_ANALISIS','DT_FECHA_FALLO','timestamp with time zone',-1,FALSE),
    ('TT_ANALISIS','DT_ULTIMO_CAMBIO','timestamp with time zone',-1,TRUE),
    ('TT_ANALISIS','VC_CODIGO_FALLO','character varying',68,FALSE),
    ('TT_ANALISIS','VC_MENSAJE_FALLO','character varying',516,FALSE),
    ('TT_ANALISIS','DT_PROXIMO_INTENTO','timestamp with time zone',-1,FALSE),
    ('TT_ANALISIS','VC_PROPIETARIO_LEASE','character varying',84,FALSE),
    ('TT_ANALISIS','DT_FIN_LEASE','timestamp with time zone',-1,FALSE),
    ('TT_ANALISIS','UU_ID_ACEPTACION','uuid',-1,FALSE),
    ('TT_ANALISIS','DT_FECHA_INS','timestamp with time zone',-1,TRUE),
    ('TT_ENTRADA_ANALISIS','UU_ID_ANALISIS','uuid',-1,TRUE),
    ('TT_ENTRADA_ANALISIS','CL_TEXTO_ORIGINAL','text',-1,FALSE),
    ('TT_ENTRADA_ANALISIS','CL_TEXTO_PROCESADO','text',-1,FALSE),
    ('TT_ENTRADA_ANALISIS','JS_METADATA_ORIGEN','jsonb',-1,TRUE),
    ('TT_ENTRADA_ANALISIS','DT_FECHA_PROCESAMIENTO','timestamp with time zone',-1,FALSE),
    ('TT_ENTRADA_ANALISIS','DT_FECHA_INS','timestamp with time zone',-1,TRUE),
    ('TE_INVOCACION_IA','UU_ID_INVOCACION','uuid',-1,TRUE),
    ('TE_INVOCACION_IA','UU_ID_ANALISIS','uuid',-1,TRUE),
    ('TE_INVOCACION_IA','NU_NUMERO_INTENTO','integer',-1,TRUE),
    ('TE_INVOCACION_IA','VC_ESTADO','character varying',24,TRUE),
    ('TE_INVOCACION_IA','VC_PROVEEDOR','character varying',68,FALSE),
    ('TE_INVOCACION_IA','VC_MODELO','character varying',259,FALSE),
    ('TE_INVOCACION_IA','VC_ID_SOLICITUD_PROVEEDOR','character varying',259,FALSE),
    ('TE_INVOCACION_IA','VC_ID_PROMPT','character varying',132,TRUE),
    ('TE_INVOCACION_IA','VC_VERSION_PROMPT','character varying',68,TRUE),
    ('TE_INVOCACION_IA','VC_HASH_PLANTILLA','character varying',68,TRUE),
    ('TE_INVOCACION_IA','VC_HASH_RENDERIZADO','character varying',68,TRUE),
    ('TE_INVOCACION_IA','CL_PROMPT_RENDERIZADO','text',-1,TRUE),
    ('TE_INVOCACION_IA','VC_ID_ESQUEMA_SALIDA','character varying',132,TRUE),
    ('TE_INVOCACION_IA','VC_VERSION_ESQUEMA_SALIDA','character varying',68,TRUE),
    ('TE_INVOCACION_IA','JS_PARAMETROS_SOLICITUD','jsonb',-1,FALSE),
    ('TE_INVOCACION_IA','JS_RESPUESTA_CRUDA','jsonb',-1,FALSE),
    ('TE_INVOCACION_IA','JS_RESPUESTA_ESTRUCTURADA','jsonb',-1,FALSE),
    ('TE_INVOCACION_IA','NU_TOKENS_ENTRADA','bigint',-1,FALSE),
    ('TE_INVOCACION_IA','NU_TOKENS_SALIDA','bigint',-1,FALSE),
    ('TE_INVOCACION_IA','NU_TOKENS_TOTAL','bigint',-1,FALSE),
    ('TE_INVOCACION_IA','JS_USO_TOKENS','jsonb',-1,FALSE),
    ('TE_INVOCACION_IA','NU_LATENCIA_MS','bigint',-1,FALSE),
    ('TE_INVOCACION_IA','VC_MOTIVO_FINALIZACION','character varying',259,FALSE),
    ('TE_INVOCACION_IA','VC_CODIGO_ERROR','character varying',68,FALSE),
    ('TE_INVOCACION_IA','VC_MENSAJE_ERROR','character varying',516,FALSE),
    ('TE_INVOCACION_IA','BL_REINTENTABLE','boolean',-1,FALSE),
    ('TE_INVOCACION_IA','DT_FECHA_COMPLETADO','timestamp with time zone',-1,FALSE),
    ('TE_INVOCACION_IA','DT_FECHA_INS','timestamp with time zone',-1,TRUE),
    ('TT_RESULTADO_ANALISIS','UU_ID_ANALISIS','uuid',-1,TRUE),
    ('TT_RESULTADO_ANALISIS','VC_VERSION_ESQUEMA','character varying',132,TRUE),
    ('TT_RESULTADO_ANALISIS','JS_RESULTADO','jsonb',-1,TRUE),
    ('TT_RESULTADO_ANALISIS','DT_FECHA_INS','timestamp with time zone',-1,TRUE),
    ('TG_AVISO_REPORTE','UU_ID_AVISO','uuid',-1,TRUE),
    ('TG_AVISO_REPORTE','NU_VERSION','bigint',-1,TRUE),
    ('TG_AVISO_REPORTE','VC_TITULO','character varying',124,TRUE),
    ('TG_AVISO_REPORTE','CL_CONTENIDO','text',-1,TRUE),
    ('TG_AVISO_REPORTE','CH_HASH_CONTENIDO','character',68,TRUE),
    ('TG_AVISO_REPORTE','VC_ESTADO','character varying',20,TRUE),
    ('TG_AVISO_REPORTE','VC_ORIGEN_REGISTRO','character varying',20,TRUE),
    ('TG_AVISO_REPORTE','NU_ID_USUARIO_CREADOR','bigint',-1,FALSE),
    ('TG_AVISO_REPORTE','NU_ID_USUARIO_EDITOR','bigint',-1,FALSE),
    ('TG_AVISO_REPORTE','DT_FECHA_EDICION','timestamp with time zone',-1,FALSE),
    ('TG_AVISO_REPORTE','NU_ID_USUARIO_ACTIVADOR','bigint',-1,FALSE),
    ('TG_AVISO_REPORTE','DT_FECHA_ACTIVACION','timestamp with time zone',-1,FALSE),
    ('TG_AVISO_REPORTE','DT_FECHA_RETIRO','timestamp with time zone',-1,FALSE),
    ('TG_AVISO_REPORTE','DT_FECHA_INS','timestamp with time zone',-1,TRUE),
    ('TT_CONTEXTO_REPORTE','UU_ID_ANALISIS','uuid',-1,TRUE),
    ('TT_CONTEXTO_REPORTE','UU_ID_AVISO','uuid',-1,TRUE),
    ('TT_CONTEXTO_REPORTE','VC_VERSION_REPORTE','character varying',68,TRUE),
    ('TT_CONTEXTO_REPORTE','DT_FECHA_INS','timestamp with time zone',-1,TRUE),
    ('TG_CONTADOR_VERSION_GUIA','VC_TIPO_PROTECCION','character varying',44,TRUE),
    ('TG_CONTADOR_VERSION_GUIA','NU_SIGUIENTE_VERSION','bigint',-1,TRUE),
    ('TC_GUIA_PROTECCION','UU_ID_GUIA','uuid',-1,TRUE),
    ('TC_GUIA_PROTECCION','VC_TIPO_PROTECCION','character varying',44,TRUE),
    ('TC_GUIA_PROTECCION','NU_VERSION','bigint',-1,TRUE),
    ('TC_GUIA_PROTECCION','VC_ESTADO','character varying',20,TRUE),
    ('TC_GUIA_PROTECCION','VC_DESCRIPCION_CORTA','character varying',244,TRUE),
    ('TC_GUIA_PROTECCION','CL_CONTENIDO_PASOS_HTML','text',-1,TRUE),
    ('TC_GUIA_PROTECCION','CH_HASH_CONTENIDO','character',68,TRUE),
    ('TC_GUIA_PROTECCION','VC_ORIGEN_REGISTRO','character varying',20,TRUE),
    ('TC_GUIA_PROTECCION','NU_ID_USUARIO_CREADOR','bigint',-1,FALSE),
    ('TC_GUIA_PROTECCION','NU_ID_USUARIO_EDITOR','bigint',-1,FALSE),
    ('TC_GUIA_PROTECCION','DT_FECHA_EDICION','timestamp with time zone',-1,FALSE),
    ('TC_GUIA_PROTECCION','NU_ID_USUARIO_ACTIVADOR','bigint',-1,FALSE),
    ('TC_GUIA_PROTECCION','DT_FECHA_ACTIVACION','timestamp with time zone',-1,FALSE),
    ('TC_GUIA_PROTECCION','DT_FECHA_RETIRO','timestamp with time zone',-1,FALSE),
    ('TC_GUIA_PROTECCION','DT_ULTIMA_VERIFICACION','timestamp with time zone',-1,FALSE),
    ('TC_GUIA_PROTECCION','DT_FECHA_INS','timestamp with time zone',-1,TRUE),
    ('TE_VISUALIZACION_GUIA','UU_ID_VISUALIZACION','uuid',-1,TRUE),
    ('TE_VISUALIZACION_GUIA','UU_ID_ANALISIS','uuid',-1,TRUE),
    ('TE_VISUALIZACION_GUIA','VC_TIPO_PROTECCION','character varying',44,TRUE),
    ('TE_VISUALIZACION_GUIA','NU_VERSION_GUIA','bigint',-1,TRUE),
    ('TE_VISUALIZACION_GUIA','DT_PRIMERA_VISUALIZACION','timestamp with time zone',-1,TRUE),
    ('TH_DOCUMENTO_LEGAL','CH_HASH_CONTENIDO','character',68,TRUE),
    ('TH_DOCUMENTO_LEGAL','VC_TITULO','character varying',259,TRUE),
    ('TH_DOCUMENTO_LEGAL','CL_CONTENIDO_HTML','text',-1,TRUE),
    ('TH_DOCUMENTO_LEGAL','DT_FECHA_CAPTURA','timestamp with time zone',-1,TRUE),
    ('TG_DOCUMENTO_LEGAL','UU_ID_DOCUMENTO_LEGAL','uuid',-1,TRUE),
    ('TG_DOCUMENTO_LEGAL','NU_CLAVE_UNICA','smallint',-1,TRUE),
    ('TG_DOCUMENTO_LEGAL','VC_TITULO','character varying',259,TRUE),
    ('TG_DOCUMENTO_LEGAL','CL_CONTENIDO_HTML','text',-1,TRUE),
    ('TG_DOCUMENTO_LEGAL','CH_HASH_CONTENIDO','character',68,TRUE),
    ('TG_DOCUMENTO_LEGAL','NU_ID_USUARIO_EDITOR','bigint',-1,FALSE),
    ('TG_DOCUMENTO_LEGAL','DT_FECHA_VIGENCIA','timestamp with time zone',-1,TRUE),
    ('TH_ACEPTACION_TERMINOS','UU_ID_ACEPTACION','uuid',-1,TRUE),
    ('TH_ACEPTACION_TERMINOS','NU_ID_USUARIO','bigint',-1,TRUE),
    ('TH_ACEPTACION_TERMINOS','CH_HASH_CONTENIDO_ACEPTADO','character',68,TRUE),
    ('TH_ACEPTACION_TERMINOS','DT_VIGENCIA_ACEPTADA','timestamp with time zone',-1,TRUE),
    ('TH_ACEPTACION_TERMINOS','DT_FECHA_ACEPTACION','timestamp with time zone',-1,TRUE),
    ('TH_ACEPTACION_TERMINOS','VC_ORIGEN','character varying',36,TRUE),
    ('TT_ADMISION_ANALISIS','UU_ID_ADMISION','uuid',-1,TRUE),
    ('TT_ADMISION_ANALISIS','NU_ID_USUARIO','bigint',-1,TRUE),
    ('TT_ADMISION_ANALISIS','UU_ID_ANALISIS','uuid',-1,FALSE),
    ('TT_ADMISION_ANALISIS','VC_TIPO_ENTRADA','character varying',20,TRUE),
    ('TT_ADMISION_ANALISIS','VC_MODO_ACTOR','character varying',28,TRUE),
    ('TT_ADMISION_ANALISIS','VC_ESTADO','character varying',20,TRUE),
    ('TT_ADMISION_ANALISIS','DT_FECHA_RESERVA','timestamp with time zone',-1,TRUE),
    ('TT_ADMISION_ANALISIS','DT_FECHA_EXPIRACION','timestamp with time zone',-1,TRUE),
    ('TT_ADMISION_ANALISIS','DT_FECHA_ADMISION','timestamp with time zone',-1,FALSE),
    ('TT_ADMISION_ANALISIS','DT_FECHA_LIBERACION','timestamp with time zone',-1,FALSE),
    ('TE_IDEMPOTENCIA_ANALISIS','UU_ID_IDEMPOTENCIA','uuid',-1,TRUE),
    ('TE_IDEMPOTENCIA_ANALISIS','NU_ID_USUARIO','bigint',-1,TRUE),
    ('TE_IDEMPOTENCIA_ANALISIS','VC_MODO_ACTOR','character varying',28,TRUE),
    ('TE_IDEMPOTENCIA_ANALISIS','UU_ID_SESION','uuid',-1,FALSE),
    ('TE_IDEMPOTENCIA_ANALISIS','VC_HASH_CLAVE','character varying',68,TRUE),
    ('TE_IDEMPOTENCIA_ANALISIS','VC_HASH_SOLICITUD','character varying',68,TRUE),
    ('TE_IDEMPOTENCIA_ANALISIS','VC_TIPO_ENTRADA','character varying',20,TRUE),
    ('TE_IDEMPOTENCIA_ANALISIS','VC_ESTADO','character varying',20,TRUE),
    ('TE_IDEMPOTENCIA_ANALISIS','UU_TOKEN_CLAIM','uuid',-1,FALSE),
    ('TE_IDEMPOTENCIA_ANALISIS','UU_ID_ANALISIS','uuid',-1,FALSE),
    ('TE_IDEMPOTENCIA_ANALISIS','DT_ULTIMO_CAMBIO','timestamp with time zone',-1,TRUE),
    ('TE_IDEMPOTENCIA_ANALISIS','DT_EXPIRACION_CLAIM','timestamp with time zone',-1,FALSE),
    ('TE_IDEMPOTENCIA_ANALISIS','DT_FECHA_ADMISION','timestamp with time zone',-1,FALSE),
    ('TE_IDEMPOTENCIA_ANALISIS','DT_FECHA_EXPIRACION','timestamp with time zone',-1,TRUE),
    ('TE_IDEMPOTENCIA_ANALISIS','DT_FECHA_INS','timestamp with time zone',-1,TRUE),
    ('TT_DOCUMENTO_PDF_ANALISIS','UU_ID_ANALISIS','uuid',-1,TRUE),
    ('TT_DOCUMENTO_PDF_ANALISIS','BY_CONTENIDO','bytea',-1,TRUE),
    ('TT_DOCUMENTO_PDF_ANALISIS','VC_TIPO_MEDIA','character varying',104,TRUE),
    ('TT_DOCUMENTO_PDF_ANALISIS','NU_TAMANO_BYTES','bigint',-1,TRUE),
    ('TT_DOCUMENTO_PDF_ANALISIS','VC_SHA256','character varying',68,TRUE),
    ('TT_DOCUMENTO_PDF_ANALISIS','DT_FECHA_INS','timestamp with time zone',-1,TRUE),
    ('TT_DOCUMENTO_IMAGEN_ANALISIS','UU_ID_ANALISIS','uuid',-1,TRUE),
    ('TT_DOCUMENTO_IMAGEN_ANALISIS','BY_CONTENIDO','bytea',-1,TRUE),
    ('TT_DOCUMENTO_IMAGEN_ANALISIS','VC_TIPO_MEDIA','character varying',104,TRUE),
    ('TT_DOCUMENTO_IMAGEN_ANALISIS','NU_TAMANO_BYTES','bigint',-1,TRUE),
    ('TT_DOCUMENTO_IMAGEN_ANALISIS','VC_SHA256','character varying',68,TRUE),
    ('TT_DOCUMENTO_IMAGEN_ANALISIS','VC_SHA256_ORIGINAL','character varying',68,TRUE),
    ('TT_DOCUMENTO_IMAGEN_ANALISIS','NU_TAMANO_ORIGINAL_BYTES','bigint',-1,TRUE),
    ('TT_DOCUMENTO_IMAGEN_ANALISIS','NU_ANCHO','integer',-1,TRUE),
    ('TT_DOCUMENTO_IMAGEN_ANALISIS','NU_ALTO','integer',-1,TRUE),
    ('TT_DOCUMENTO_IMAGEN_ANALISIS','VC_VERSION_NORMALIZACION','character varying',36,TRUE),
    ('TT_DOCUMENTO_IMAGEN_ANALISIS','DT_FECHA_INS','timestamp with time zone',-1,TRUE),
    ('TM_USUARIO','VC_USR_INS','character varying',39,TRUE),
    ('TM_USUARIO','VC_HOST_INS','character varying',84,TRUE),
    ('TM_USUARIO','VC_USR_UPD','character varying',39,FALSE),
    ('TM_USUARIO','DT_FECHA_UPD','timestamp with time zone',-1,FALSE),
    ('TM_USUARIO','VC_HOST_UPD','character varying',84,FALSE),
    ('TE_SESION_ESTANDAR','VC_USR_INS','character varying',39,TRUE),
    ('TE_SESION_ESTANDAR','VC_HOST_INS','character varying',84,TRUE),
    ('TE_SESION_ESTANDAR','VC_USR_UPD','character varying',39,FALSE),
    ('TE_SESION_ESTANDAR','DT_FECHA_UPD','timestamp with time zone',-1,FALSE),
    ('TE_SESION_ESTANDAR','VC_HOST_UPD','character varying',84,FALSE),
    ('TH_EVENTO_CONSENTIMIENTO','VC_USR_INS','character varying',39,TRUE),
    ('TH_EVENTO_CONSENTIMIENTO','DT_FECHA_INS','timestamp with time zone',-1,TRUE),
    ('TH_EVENTO_CONSENTIMIENTO','VC_HOST_INS','character varying',84,TRUE),
    ('TH_EVENTO_CONSENTIMIENTO','VC_USR_UPD','character varying',39,FALSE),
    ('TH_EVENTO_CONSENTIMIENTO','DT_FECHA_UPD','timestamp with time zone',-1,FALSE),
    ('TH_EVENTO_CONSENTIMIENTO','VC_HOST_UPD','character varying',84,FALSE),
    ('TT_ANALISIS','VC_USR_INS','character varying',39,TRUE),
    ('TT_ANALISIS','VC_HOST_INS','character varying',84,TRUE),
    ('TT_ANALISIS','VC_USR_UPD','character varying',39,FALSE),
    ('TT_ANALISIS','DT_FECHA_UPD','timestamp with time zone',-1,FALSE),
    ('TT_ANALISIS','VC_HOST_UPD','character varying',84,FALSE),
    ('TT_ENTRADA_ANALISIS','VC_USR_INS','character varying',39,TRUE),
    ('TT_ENTRADA_ANALISIS','VC_HOST_INS','character varying',84,TRUE),
    ('TT_ENTRADA_ANALISIS','VC_USR_UPD','character varying',39,FALSE),
    ('TT_ENTRADA_ANALISIS','DT_FECHA_UPD','timestamp with time zone',-1,FALSE),
    ('TT_ENTRADA_ANALISIS','VC_HOST_UPD','character varying',84,FALSE),
    ('TE_INVOCACION_IA','VC_USR_INS','character varying',39,TRUE),
    ('TE_INVOCACION_IA','VC_HOST_INS','character varying',84,TRUE),
    ('TE_INVOCACION_IA','VC_USR_UPD','character varying',39,FALSE),
    ('TE_INVOCACION_IA','DT_FECHA_UPD','timestamp with time zone',-1,FALSE),
    ('TE_INVOCACION_IA','VC_HOST_UPD','character varying',84,FALSE),
    ('TT_RESULTADO_ANALISIS','VC_USR_INS','character varying',39,TRUE),
    ('TT_RESULTADO_ANALISIS','VC_HOST_INS','character varying',84,TRUE),
    ('TT_RESULTADO_ANALISIS','VC_USR_UPD','character varying',39,FALSE),
    ('TT_RESULTADO_ANALISIS','DT_FECHA_UPD','timestamp with time zone',-1,FALSE),
    ('TT_RESULTADO_ANALISIS','VC_HOST_UPD','character varying',84,FALSE),
    ('TG_AVISO_REPORTE','VC_USR_INS','character varying',39,TRUE),
    ('TG_AVISO_REPORTE','VC_HOST_INS','character varying',84,TRUE),
    ('TG_AVISO_REPORTE','VC_USR_UPD','character varying',39,FALSE),
    ('TG_AVISO_REPORTE','DT_FECHA_UPD','timestamp with time zone',-1,FALSE),
    ('TG_AVISO_REPORTE','VC_HOST_UPD','character varying',84,FALSE),
    ('TT_CONTEXTO_REPORTE','VC_USR_INS','character varying',39,TRUE),
    ('TT_CONTEXTO_REPORTE','VC_HOST_INS','character varying',84,TRUE),
    ('TT_CONTEXTO_REPORTE','VC_USR_UPD','character varying',39,FALSE),
    ('TT_CONTEXTO_REPORTE','DT_FECHA_UPD','timestamp with time zone',-1,FALSE),
    ('TT_CONTEXTO_REPORTE','VC_HOST_UPD','character varying',84,FALSE),
    ('TG_CONTADOR_VERSION_GUIA','VC_USR_INS','character varying',39,TRUE),
    ('TG_CONTADOR_VERSION_GUIA','DT_FECHA_INS','timestamp with time zone',-1,TRUE),
    ('TG_CONTADOR_VERSION_GUIA','VC_HOST_INS','character varying',84,TRUE),
    ('TG_CONTADOR_VERSION_GUIA','VC_USR_UPD','character varying',39,FALSE),
    ('TG_CONTADOR_VERSION_GUIA','DT_FECHA_UPD','timestamp with time zone',-1,FALSE),
    ('TG_CONTADOR_VERSION_GUIA','VC_HOST_UPD','character varying',84,FALSE),
    ('TC_GUIA_PROTECCION','VC_USR_INS','character varying',39,TRUE),
    ('TC_GUIA_PROTECCION','VC_HOST_INS','character varying',84,TRUE),
    ('TC_GUIA_PROTECCION','VC_USR_UPD','character varying',39,FALSE),
    ('TC_GUIA_PROTECCION','DT_FECHA_UPD','timestamp with time zone',-1,FALSE),
    ('TC_GUIA_PROTECCION','VC_HOST_UPD','character varying',84,FALSE),
    ('TE_VISUALIZACION_GUIA','VC_USR_INS','character varying',39,TRUE),
    ('TE_VISUALIZACION_GUIA','DT_FECHA_INS','timestamp with time zone',-1,TRUE),
    ('TE_VISUALIZACION_GUIA','VC_HOST_INS','character varying',84,TRUE),
    ('TE_VISUALIZACION_GUIA','VC_USR_UPD','character varying',39,FALSE),
    ('TE_VISUALIZACION_GUIA','DT_FECHA_UPD','timestamp with time zone',-1,FALSE),
    ('TE_VISUALIZACION_GUIA','VC_HOST_UPD','character varying',84,FALSE),
    ('TH_DOCUMENTO_LEGAL','VC_USR_INS','character varying',39,TRUE),
    ('TH_DOCUMENTO_LEGAL','DT_FECHA_INS','timestamp with time zone',-1,TRUE),
    ('TH_DOCUMENTO_LEGAL','VC_HOST_INS','character varying',84,TRUE),
    ('TH_DOCUMENTO_LEGAL','VC_USR_UPD','character varying',39,FALSE),
    ('TH_DOCUMENTO_LEGAL','DT_FECHA_UPD','timestamp with time zone',-1,FALSE),
    ('TH_DOCUMENTO_LEGAL','VC_HOST_UPD','character varying',84,FALSE),
    ('TG_DOCUMENTO_LEGAL','VC_USR_INS','character varying',39,TRUE),
    ('TG_DOCUMENTO_LEGAL','DT_FECHA_INS','timestamp with time zone',-1,TRUE),
    ('TG_DOCUMENTO_LEGAL','VC_HOST_INS','character varying',84,TRUE),
    ('TG_DOCUMENTO_LEGAL','VC_USR_UPD','character varying',39,FALSE),
    ('TG_DOCUMENTO_LEGAL','DT_FECHA_UPD','timestamp with time zone',-1,FALSE),
    ('TG_DOCUMENTO_LEGAL','VC_HOST_UPD','character varying',84,FALSE),
    ('TH_ACEPTACION_TERMINOS','VC_USR_INS','character varying',39,TRUE),
    ('TH_ACEPTACION_TERMINOS','DT_FECHA_INS','timestamp with time zone',-1,TRUE),
    ('TH_ACEPTACION_TERMINOS','VC_HOST_INS','character varying',84,TRUE),
    ('TH_ACEPTACION_TERMINOS','VC_USR_UPD','character varying',39,FALSE),
    ('TH_ACEPTACION_TERMINOS','DT_FECHA_UPD','timestamp with time zone',-1,FALSE),
    ('TH_ACEPTACION_TERMINOS','VC_HOST_UPD','character varying',84,FALSE),
    ('TT_ADMISION_ANALISIS','VC_USR_INS','character varying',39,TRUE),
    ('TT_ADMISION_ANALISIS','DT_FECHA_INS','timestamp with time zone',-1,TRUE),
    ('TT_ADMISION_ANALISIS','VC_HOST_INS','character varying',84,TRUE),
    ('TT_ADMISION_ANALISIS','VC_USR_UPD','character varying',39,FALSE),
    ('TT_ADMISION_ANALISIS','DT_FECHA_UPD','timestamp with time zone',-1,FALSE),
    ('TT_ADMISION_ANALISIS','VC_HOST_UPD','character varying',84,FALSE),
    ('TE_IDEMPOTENCIA_ANALISIS','VC_USR_INS','character varying',39,TRUE),
    ('TE_IDEMPOTENCIA_ANALISIS','VC_HOST_INS','character varying',84,TRUE),
    ('TE_IDEMPOTENCIA_ANALISIS','VC_USR_UPD','character varying',39,FALSE),
    ('TE_IDEMPOTENCIA_ANALISIS','DT_FECHA_UPD','timestamp with time zone',-1,FALSE),
    ('TE_IDEMPOTENCIA_ANALISIS','VC_HOST_UPD','character varying',84,FALSE),
    ('TT_DOCUMENTO_PDF_ANALISIS','VC_USR_INS','character varying',39,TRUE),
    ('TT_DOCUMENTO_PDF_ANALISIS','VC_HOST_INS','character varying',84,TRUE),
    ('TT_DOCUMENTO_PDF_ANALISIS','VC_USR_UPD','character varying',39,FALSE),
    ('TT_DOCUMENTO_PDF_ANALISIS','DT_FECHA_UPD','timestamp with time zone',-1,FALSE),
    ('TT_DOCUMENTO_PDF_ANALISIS','VC_HOST_UPD','character varying',84,FALSE),
    ('TT_DOCUMENTO_IMAGEN_ANALISIS','VC_USR_INS','character varying',39,TRUE),
    ('TT_DOCUMENTO_IMAGEN_ANALISIS','VC_HOST_INS','character varying',84,TRUE),
    ('TT_DOCUMENTO_IMAGEN_ANALISIS','VC_USR_UPD','character varying',39,FALSE),
    ('TT_DOCUMENTO_IMAGEN_ANALISIS','DT_FECHA_UPD','timestamp with time zone',-1,FALSE),
    ('TT_DOCUMENTO_IMAGEN_ANALISIS','VC_HOST_UPD','character varying',84,FALSE)
  ), actual AS (
    SELECT t.relname table_name,a.attname column_name,a.atttypid,a.atttypmod,a.attnotnull
    FROM pg_class t JOIN pg_attribute a ON a.attrelid=t.oid
    WHERE t.relnamespace=v_schema AND t.relkind IN ('r','p') AND a.attnum>0 AND NOT a.attisdropped
  )
  SELECT count(*) INTO v_count FROM expected e FULL JOIN actual a USING(table_name,column_name)
  WHERE a.column_name IS NULL OR e.column_name IS NULL OR a.atttypid<>to_regtype(e.type_name)::oid OR a.atttypmod<>e.typmod OR a.attnotnull<>e.not_null;
  IF v_count<>0 THEN RAISE EXCEPTION 'C.3: full 290-column name/type/nullability signature differs by % rows',v_count; END IF;
  -- Auditoría: seis columnas exactas por tabla, tipos/longitudes y nullability del modelo.
  FOREACH v_table IN ARRAY v_expected_tables LOOP
    IF NOT EXISTS (SELECT 1 FROM pg_attribute a JOIN pg_class t ON t.oid=a.attrelid WHERE t.relnamespace=v_schema AND t.relname=v_table AND a.attname='VC_USR_INS' AND a.atttypid='character varying'::regtype AND a.atttypmod=39 AND a.attnotnull)
       OR NOT EXISTS (SELECT 1 FROM pg_attribute a JOIN pg_class t ON t.oid=a.attrelid WHERE t.relnamespace=v_schema AND t.relname=v_table AND a.attname='DT_FECHA_INS' AND a.atttypid='timestamp with time zone'::regtype AND a.attnotnull)
       OR NOT EXISTS (SELECT 1 FROM pg_attribute a JOIN pg_class t ON t.oid=a.attrelid WHERE t.relnamespace=v_schema AND t.relname=v_table AND a.attname='VC_HOST_INS' AND a.atttypid='character varying'::regtype AND a.atttypmod=84 AND a.attnotnull)
       OR NOT EXISTS (SELECT 1 FROM pg_attribute a JOIN pg_class t ON t.oid=a.attrelid WHERE t.relnamespace=v_schema AND t.relname=v_table AND a.attname='VC_USR_UPD' AND a.atttypid='character varying'::regtype AND a.atttypmod=39 AND NOT a.attnotnull)
       OR NOT EXISTS (SELECT 1 FROM pg_attribute a JOIN pg_class t ON t.oid=a.attrelid WHERE t.relnamespace=v_schema AND t.relname=v_table AND a.attname='DT_FECHA_UPD' AND a.atttypid='timestamp with time zone'::regtype AND NOT a.attnotnull)
       OR NOT EXISTS (SELECT 1 FROM pg_attribute a JOIN pg_class t ON t.oid=a.attrelid WHERE t.relnamespace=v_schema AND t.relname=v_table AND a.attname='VC_HOST_UPD' AND a.atttypid='character varying'::regtype AND a.atttypmod=84 AND NOT a.attnotnull) THEN
      RAISE EXCEPTION 'C.3: audit column signature differs on %',v_table;
    END IF;
  END LOOP;
  FOREACH v_table IN ARRAY v_expected_tables LOOP
    EXECUTE format('SELECT count(*) FROM %I.%I','USR_IDENTIPAT_IA',v_table) INTO v_count;
    IF v_count<>0 THEN RAISE EXCEPTION 'C.3: target table %.% is not empty','USR_IDENTIPAT_IA',v_table; END IF;
  END LOOP;
END
$c3_catalog_postconditions$;
