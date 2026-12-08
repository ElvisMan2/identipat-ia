WITH retired AS (
    UPDATE report_disclaimers
    SET status = 'RETIRED', retired_at = CURRENT_TIMESTAMP
    WHERE disclaimer_id = '00000000-0000-0000-0000-000000000001'
      AND version = 1
      AND status = 'ACTIVE'
      AND created_source = 'SYSTEM'
    RETURNING title
)
INSERT INTO report_disclaimers (
    disclaimer_id, version, title, content, content_sha256, status, created_source,
    created_by, created_at, updated_by, updated_at, activated_by, activated_at, retired_at
)
SELECT
    '00000000-0000-0000-0000-000000000002',
    nextval('report_disclaimer_version_seq'),
    title,
    'Este reporte constituye una guía de carácter orientativo basada en inteligencia artificial y tiene carácter orientativo. No reemplaza, bajo ninguna circunstancia, el juicio técnico, la evaluación experta ni las decisiones oficiales del personal examinador del Indecopi. Sus resultados deben interpretarse bajo el principio de supervisión humana.',
    '34a7dbe7ee272ef949240685020f4676d41b369fb42592bb18a903e5a0cea40c',
    'ACTIVE',
    'SYSTEM',
    NULL,
    CURRENT_TIMESTAMP,
    NULL,
    NULL,
    NULL,
    CURRENT_TIMESTAMP,
    NULL
FROM retired;

WITH retired AS (
    UPDATE protection_guides
    SET status = 'RETIRED', retired_at = CURRENT_TIMESTAMP
    WHERE guide_id = '00000000-0000-0000-0000-000000000101'
      AND protection_type = 'INVENTION_PATENT'
      AND version = 1
      AND status = 'ACTIVE'
      AND created_source = 'SYSTEM'
    RETURNING next_steps_content_html, last_verified_at
),
inserted AS (
    INSERT INTO protection_guides (
        guide_id, protection_type, version, status, short_description,
        next_steps_content_html, content_sha256, created_source, created_by, created_at,
        updated_by, updated_at, activated_by, activated_at, retired_at, last_verified_at
    )
    SELECT
        '00000000-0000-0000-0000-000000000201',
        'INVENTION_PATENT',
        counter.next_version,
        'ACTIVE',
        'Protege nuevas invenciones que resuelven problemas técnicos mediante una solución no evidente.',
        retired.next_steps_content_html,
        'b133f1f5e49d1ed6baa7c5c03d7f7362a793d59822abe8d3e4bc9c2d05e7461f',
        'SYSTEM',
        NULL,
        CURRENT_TIMESTAMP,
        NULL,
        NULL,
        NULL,
        CURRENT_TIMESTAMP,
        NULL,
        retired.last_verified_at
    FROM retired
    JOIN protection_guide_version_counters counter
      ON counter.protection_type = 'INVENTION_PATENT'
    RETURNING protection_type
)
UPDATE protection_guide_version_counters counter
SET next_version = counter.next_version + 1
WHERE counter.protection_type = 'INVENTION_PATENT'
  AND EXISTS (SELECT 1 FROM inserted);

WITH retired AS (
    UPDATE protection_guides
    SET status = 'RETIRED', retired_at = CURRENT_TIMESTAMP
    WHERE guide_id = '00000000-0000-0000-0000-000000000102'
      AND protection_type = 'UTILITY_MODEL'
      AND version = 1
      AND status = 'ACTIVE'
      AND created_source = 'SYSTEM'
    RETURNING next_steps_content_html, last_verified_at
),
inserted AS (
    INSERT INTO protection_guides (
        guide_id, protection_type, version, status, short_description,
        next_steps_content_html, content_sha256, created_source, created_by, created_at,
        updated_by, updated_at, activated_by, activated_at, retired_at, last_verified_at
    )
    SELECT
        '00000000-0000-0000-0000-000000000202',
        'UTILITY_MODEL',
        counter.next_version,
        'ACTIVE',
        'Protege mejoras en la forma o disposición de nuevos productos que aportan una ventaja técnica.',
        retired.next_steps_content_html,
        'eb4678c736b53a3ac3aff4c635fc4048b25316f7b04ae55e25d14f8316cd7594',
        'SYSTEM',
        NULL,
        CURRENT_TIMESTAMP,
        NULL,
        NULL,
        NULL,
        CURRENT_TIMESTAMP,
        NULL,
        retired.last_verified_at
    FROM retired
    JOIN protection_guide_version_counters counter
      ON counter.protection_type = 'UTILITY_MODEL'
    RETURNING protection_type
)
UPDATE protection_guide_version_counters counter
SET next_version = counter.next_version + 1
WHERE counter.protection_type = 'UTILITY_MODEL'
  AND EXISTS (SELECT 1 FROM inserted);
