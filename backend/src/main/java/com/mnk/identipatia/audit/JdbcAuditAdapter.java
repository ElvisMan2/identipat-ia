package com.mnk.identipatia.audit;

import java.util.LinkedHashMap;
import java.util.Map;

/** Typed named parameters for future atomic INSERT/UPDATE SQL. No SQL is executed here. */
public final class JdbcAuditAdapter {
    private final AuditValuesFactory values;

    public JdbcAuditAdapter(AuditValuesFactory values) {
        if (values == null) {
            throw new AuditContextException("Audit values factory is required");
        }
        this.values = values;
    }

    public Map<String, Object> insertion(AuditContext context) {
        AuditStamp stamp = values.insertion(context);
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("VC_USR_INS", stamp.actor());
        params.put("DT_FECHA_INS", stamp.at());
        params.put("VC_HOST_INS", stamp.host());
        params.put("VC_USR_UPD", null);
        params.put("DT_FECHA_UPD", null);
        params.put("VC_HOST_UPD", null);
        return java.util.Collections.unmodifiableMap(params);
    }

    public Map<String, Object> update(AuditContext context) {
        AuditStamp stamp = values.update(context);
        return Map.of("VC_USR_UPD", stamp.actor(), "DT_FECHA_UPD", stamp.at(), "VC_HOST_UPD", stamp.host());
    }
}
