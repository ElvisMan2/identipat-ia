package com.mnk.identipatia.provisioning;

import com.mnk.identipatia.audit.AuditContext;
import com.mnk.identipatia.audit.AuditValuesFactory;
import com.mnk.identipatia.audit.JdbcAuditAdapter;
import com.mnk.identipatia.audit.TechnicalActor;
import com.mnk.identipatia.audit.TechnicalIdentityProvider;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Arrays;
import java.util.UUID;

/** Initial bootstrap only. It cannot edit institutional content. */
public final class BootstrapRunner {
    private final ProvisioningTarget target;
    private final DataSource migrator;
    private final TechnicalIdentityProvider hostname;
    private final JdbcAuditAdapter audit;
    private final PasswordEncoder encoder;

    public BootstrapRunner(ProvisioningTarget target, DataSource migrator, TechnicalIdentityProvider hostname,
            Clock utcClock) {
        this.target = target; this.migrator = migrator; this.hostname = hostname;
        this.audit = new JdbcAuditAdapter(new AuditValuesFactory(utcClock));
        this.encoder = new BCryptPasswordEncoder(); // Same encoder as SecurityConfig.
    }

    public boolean apply(ProvisioningRunner.Receipt receipt, BootstrapManifest manifest, byte[] rawManifest,
            String approvedSha256, char[] initialPassword) throws SQLException {
        requireReceipt(receipt);
        manifest.validate(target, rawManifest, approvedSha256);
        if (initialPassword == null || initialPassword.length < 12)
            throw new IllegalArgumentException("External ADMIN secret required");
        String secret = new String(initialPassword);
        java.util.Arrays.fill(initialPassword, '\0');
        try (Connection c = migrator.getConnection()) {
            DbIdentity.read(c).require(target, target.migratorRole(), receipt.oid());
            c.setAutoCommit(false);
            try {
                try (PreparedStatement lock = c.prepareStatement(
                        "SELECT pg_advisory_xact_lock(hashtextextended(?, 1))")) {
                    lock.setString(1, target.database()); lock.execute();
                }
                requireClosedTarget(c, target.runtimeRole());
                // Lock against a second writer within this database. Platform still blocks other principals.
                try (Statement s = c.createStatement()) {
                    s.execute("LOCK TABLE \"USR_IDENTIPAT_IA\".\"TG_CONTADOR_VERSION_GUIA\", "
                            + "\"USR_IDENTIPAT_IA\".\"TC_GUIA_PROTECCION\", "
                            + "\"USR_IDENTIPAT_IA\".\"TG_AVISO_REPORTE\", "
                            + "\"USR_IDENTIPAT_IA\".\"TH_DOCUMENTO_LEGAL\", "
                            + "\"USR_IDENTIPAT_IA\".\"TG_DOCUMENTO_LEGAL\", "
                            + "\"USR_IDENTIPAT_IA\".\"TM_USUARIO\" IN SHARE ROW EXCLUSIVE MODE");
                }
                SchemaContract.requireMigrated(c, false);
                requireNoOperationalRows(c);
                long total = bootstrapRows(c);
                if (total > 0) {
                    requireExactExisting(c, manifest, secret);
                    c.commit();
                    return false;
                }
                requireSequenceVersion(c, manifest.disclaimer().version());
                insertInitial(c, manifest, secret);
                requireExactExisting(c, manifest, secret);
                c.commit();
                return true;
            } catch (Exception failure) {
                c.rollback();
                if (failure instanceof SQLException sql) throw sql;
                throw new SQLException("Bootstrap rejected", failure);
            }
        } finally {
            // Do not include the password or encoded value in exceptions/receipts.
            secret = null;
        }
    }

    public void verify(ProvisioningRunner.Receipt receipt, BootstrapManifest manifest, byte[] rawManifest,
            String approvedSha256, char[] initialPassword) throws SQLException {
        requireReceipt(receipt);
        manifest.validate(target, rawManifest, approvedSha256);
        if (initialPassword == null || initialPassword.length < 12)
            throw new IllegalArgumentException("External ADMIN secret required");
        String secret = new String(initialPassword);
        java.util.Arrays.fill(initialPassword, '\0');
        try (Connection c = migrator.getConnection()) {
            DbIdentity.read(c).require(target, target.migratorRole(), receipt.oid());
            requireClosedTarget(c, target.runtimeRole());
            SchemaContract.requireMigrated(c, false);
            requireNoOperationalRows(c);
            requireExactExisting(c, manifest, secret);
        }
    }

    private void requireReceipt(ProvisioningRunner.Receipt receipt) {
        if (receipt == null || !target.operationId().equals(receipt.operationId())
                || !target.environment().equals(receipt.environment())
                || !target.database().equals(receipt.database()) || receipt.oid() <= 0
                || !target.expectedServerAddress().equals(receipt.address()) || target.port() != receipt.port()
                || receipt.startedAt() == null)
            throw new IllegalArgumentException("Receipt does not bind to the approved destination");
    }

    private static final List<String> BOOTSTRAP_TABLES = List.of("TG_CONTADOR_VERSION_GUIA",
            "TC_GUIA_PROTECCION", "TG_AVISO_REPORTE", "TH_DOCUMENTO_LEGAL", "TG_DOCUMENTO_LEGAL", "TM_USUARIO");
    private static String q(String table) { return "\"USR_IDENTIPAT_IA\".\"" + table + "\""; }

    private static long bootstrapRows(Connection c) throws SQLException {
        long total = 0;
        for (String table : BOOTSTRAP_TABLES) total += count(c, table);
        return total;
    }
    static void requireClosedTarget(Connection c, String runtimeRole) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(
                "SELECT has_database_privilege(?, current_database(), 'CONNECT')")) {
            p.setString(1, runtimeRole);
            try (ResultSet rs = p.executeQuery()) {
                if (!rs.next() || rs.getBoolean(1))
                    throw new SQLException("Bootstrap requires runtime CONNECT blocked");
            }
        }
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(
                "SELECT count(*) FROM pg_stat_activity WHERE datname=current_database() "
                + "AND pid<>pg_backend_pid()")) {
            if (!rs.next() || rs.getLong(1) != 0)
                throw new SQLException("Bootstrap requires exclusive database access");
        }
    }
    private static void requireNoOperationalRows(Connection c) throws SQLException {
        for (String table : SchemaContract.TABLES)
            if (!BOOTSTRAP_TABLES.contains(table) && count(c, table) != 0)
                throw new SQLException("Operational data exists before opening");
    }
    private static long count(Connection c, String table) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery("SELECT count(*) FROM " + q(table))) {
            rs.next(); return rs.getLong(1);
        }
    }
    private static void requireSequenceVersion(Connection c, long approvedVersion) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(
                "SELECT last_value, is_called FROM \"USR_IDENTIPAT_IA\".\"SEQ_TG_AVISO_REP_NU_VERSION\"")) {
            rs.next(); long next = rs.getLong(1) + (rs.getBoolean(2) ? 1 : 0);
            if (next != approvedVersion) throw new SQLException("Approved disclaimer version differs from sequence");
        }
    }

    private void insertInitial(Connection c, BootstrapManifest m, String password) throws SQLException {
        AuditContext guide = AuditContext.bootstrap(TechnicalActor.GUIDE_BOOTSTRAP, hostname);
        AuditContext report = AuditContext.bootstrap(TechnicalActor.REPORT_BOOTSTRAP, hostname);
        AuditContext legal = AuditContext.bootstrap(TechnicalActor.LEGAL_BOOTSTRAP, hostname);
        AuditContext admin = AuditContext.bootstrap(TechnicalActor.ADMIN_PROVISIONING, hostname);
        for (com.mnk.identipatia.analysis.result.v2.ProtectionType type
                : com.mnk.identipatia.analysis.result.v2.ProtectionType.values()) {
            long max = m.guides().stream().filter(g -> g.type() == type)
                    .mapToLong(BootstrapManifest.Guide::version).max().orElseThrow();
            insert(c, "TG_CONTADOR_VERSION_GUIA", guide,
                    List.of("VC_TIPO_PROTECCION", "NU_SIGUIENTE_VERSION"),
                    List.of(type.name(), Math.addExact(max, 1)));
        }
        for (BootstrapManifest.Guide g : m.guides()) {
            insert(c, "TC_GUIA_PROTECCION", guide,
                    List.of("UU_ID_GUIA", "VC_TIPO_PROTECCION", "NU_VERSION", "VC_ESTADO",
                            "VC_DESCRIPCION_CORTA", "CL_CONTENIDO_PASOS_HTML", "CH_HASH_CONTENIDO",
                            "VC_ORIGEN_REGISTRO", "DT_FECHA_ACTIVACION", "DT_ULTIMA_VERIFICACION"),
                    Arrays.asList(g.id(), g.type().name(), g.version(), g.status(), g.description(),
                            g.html(), g.sha256(), "SYSTEM", g.activatedAt(), g.lastVerifiedAt()));
        }
        BootstrapManifest.Disclaimer d = m.disclaimer();
        long generated;
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(
                "SELECT nextval('\"USR_IDENTIPAT_IA\".\"SEQ_TG_AVISO_REP_NU_VERSION\"')")) {
            rs.next(); generated = rs.getLong(1);
        }
        if (generated != d.version()) throw new SQLException("Disclaimer sequence changed");
        insert(c, "TG_AVISO_REPORTE", report,
                List.of("UU_ID_AVISO", "NU_VERSION", "VC_TITULO", "CL_CONTENIDO", "CH_HASH_CONTENIDO",
                        "VC_ESTADO", "VC_ORIGEN_REGISTRO", "DT_FECHA_ACTIVACION"),
                List.of(d.id(), generated, d.title(), d.content(), d.sha256(), "ACTIVE", "SYSTEM",
                        d.activatedAt()));
        BootstrapManifest.Legal l = m.legal();
        insert(c, "TH_DOCUMENTO_LEGAL", legal,
                List.of("CH_HASH_CONTENIDO", "VC_TITULO", "CL_CONTENIDO_HTML", "DT_FECHA_CAPTURA"),
                List.of(l.sha256(), l.title(), l.html(), l.capturedAt()));
        insert(c, "TG_DOCUMENTO_LEGAL", legal,
                List.of("UU_ID_DOCUMENTO_LEGAL", "NU_CLAVE_UNICA", "VC_TITULO", "CL_CONTENIDO_HTML",
                        "CH_HASH_CONTENIDO", "DT_FECHA_VIGENCIA"),
                List.of(l.id(), 1, l.title(), l.html(), l.sha256(), l.effectiveAt()));
        BootstrapManifest.Admin a = m.admin();
        insert(c, "TM_USUARIO", admin,
                List.of("VC_CLAVE", "VC_NOMBRES", "VC_APELLIDO_PATERNO", "VC_APELLIDO_MATERNO",
                        "VC_DOCUMENTO_IDENTIDAD", "VC_TIPO_DOCUMENTO", "DT_FECHA_NACIMIENTO", "VC_GENERO",
                        "VC_CORREO", "VC_CELULAR", "VC_TIPO_USUARIO", "VC_PROFESION", "VC_ESTADO"),
                List.of(encoder.encode(password), a.firstName(), a.paternalLastName(), a.maternalLastName(),
                        a.document(), a.documentType(), a.birthDate(), a.gender(), a.email(), a.phone(),
                        "ADMIN", a.profession(), "A"));
    }

    private void insert(Connection c, String table, AuditContext actor, List<String> columns,
            List<Object> values) throws SQLException {
        TechnicalActor permitted = switch (table) {
            case "TG_CONTADOR_VERSION_GUIA", "TC_GUIA_PROTECCION" -> TechnicalActor.GUIDE_BOOTSTRAP;
            case "TG_AVISO_REPORTE" -> TechnicalActor.REPORT_BOOTSTRAP;
            case "TH_DOCUMENTO_LEGAL", "TG_DOCUMENTO_LEGAL" -> TechnicalActor.LEGAL_BOOTSTRAP;
            case "TM_USUARIO" -> TechnicalActor.ADMIN_PROVISIONING;
            default -> throw new SQLException("Bootstrap table forbidden");
        };
        if (!actor.actor().equals("BST:" + permitted.name()) || columns.size() != values.size())
            throw new SQLException("Bootstrap actor or field mismatch");
        Map<String, Object> stamp = audit.insertion(actor);
        List<String> all = new ArrayList<>(columns);
        all.addAll(List.of("VC_USR_INS", "DT_FECHA_INS", "VC_HOST_INS", "VC_USR_UPD",
                "DT_FECHA_UPD", "VC_HOST_UPD"));
        String sql = "INSERT INTO " + q(table) + " (" + all.stream().map(x -> "\"" + x + "\"")
                .reduce((a,b) -> a + "," + b).orElseThrow() + ") VALUES ("
                + String.join(",", java.util.Collections.nCopies(all.size(), "?")) + ")";
        try (PreparedStatement p = c.prepareStatement(sql)) {
            int i = 1;
            for (Object value : values) bind(p, i++, value);
            for (String field : all.subList(columns.size(), all.size())) bind(p, i++, stamp.get(field));
            if (p.executeUpdate() != 1) throw new SQLException("Bootstrap insertion failed");
        }
    }
    private static void bind(PreparedStatement p, int index, Object value) throws SQLException {
        if (value instanceof Instant instant) p.setTimestamp(index, Timestamp.from(instant));
        else if (value instanceof LocalDate date) p.setObject(index, date);
        else p.setObject(index, value);
    }

    private void requireExactExisting(Connection c, BootstrapManifest m, String password) throws SQLException {
        if (count(c, "TG_CONTADOR_VERSION_GUIA") != 7 || count(c, "TC_GUIA_PROTECCION") != m.guides().size()
                || count(c, "TG_AVISO_REPORTE") != 1 || count(c, "TH_DOCUMENTO_LEGAL") != 1
                || count(c, "TG_DOCUMENTO_LEGAL") != 1 || count(c, "TM_USUARIO") != 1)
            throw new SQLException("Bootstrap set is partial or contains extra rows");
        for (com.mnk.identipatia.analysis.result.v2.ProtectionType type
                : com.mnk.identipatia.analysis.result.v2.ProtectionType.values()) {
            long max = m.guides().stream().filter(g -> g.type() == type)
                    .mapToLong(BootstrapManifest.Guide::version).max().orElseThrow();
            requireOne(c, "SELECT count(*) FROM " + q("TG_CONTADOR_VERSION_GUIA")
                    + " WHERE \"VC_TIPO_PROTECCION\"=? AND \"NU_SIGUIENTE_VERSION\"=? "
                    + "AND \"VC_USR_INS\"='BST:GUIDE_BOOTSTRAP' AND \"VC_USR_UPD\" IS NULL",
                    type.name(), max + 1);
        }
        for (BootstrapManifest.Guide g : m.guides()) {
            requireOne(c, "SELECT count(*) FROM " + q("TC_GUIA_PROTECCION")
                    + " WHERE \"UU_ID_GUIA\"=? AND \"VC_TIPO_PROTECCION\"=? "
                    + "AND \"NU_VERSION\"=? AND \"VC_ESTADO\"=? "
                    + "AND \"VC_DESCRIPCION_CORTA\"=? AND \"CL_CONTENIDO_PASOS_HTML\"=? "
                    + "AND \"CH_HASH_CONTENIDO\"=? AND \"VC_ORIGEN_REGISTRO\"='SYSTEM' "
                    + "AND \"DT_FECHA_ACTIVACION\" IS NOT DISTINCT FROM ? "
                    + "AND \"DT_ULTIMA_VERIFICACION\" IS NOT DISTINCT FROM ? "
                    + "AND \"VC_USR_INS\"='BST:GUIDE_BOOTSTRAP' AND \"VC_USR_UPD\" IS NULL",
                    g.id(), g.type().name(), g.version(), g.status(), g.description(), g.html(), g.sha256(),
                    g.activatedAt(), g.lastVerifiedAt());
        }
        BootstrapManifest.Disclaimer d = m.disclaimer();
        requireOne(c, "SELECT count(*) FROM " + q("TG_AVISO_REPORTE")
                + " WHERE \"UU_ID_AVISO\"=? AND \"NU_VERSION\"=? "
                + "AND \"VC_TITULO\"=? AND \"CL_CONTENIDO\"=? "
                + "AND \"CH_HASH_CONTENIDO\"=? AND \"VC_ESTADO\"='ACTIVE' "
                + "AND \"VC_ORIGEN_REGISTRO\"='SYSTEM' AND \"DT_FECHA_ACTIVACION\"=? "
                + "AND \"VC_USR_INS\"='BST:REPORT_BOOTSTRAP' AND \"VC_USR_UPD\" IS NULL",
                d.id(), d.version(), d.title(), d.content(), d.sha256(), d.activatedAt());
        BootstrapManifest.Legal l = m.legal();
        requireOne(c, "SELECT count(*) FROM " + q("TH_DOCUMENTO_LEGAL")
                + " WHERE \"CH_HASH_CONTENIDO\"=? AND \"VC_TITULO\"=? AND \"CL_CONTENIDO_HTML\"=? "
                + "AND \"DT_FECHA_CAPTURA\"=? AND \"VC_USR_INS\"='BST:LEGAL_BOOTSTRAP' "
                + "AND \"VC_USR_UPD\" IS NULL",
                l.sha256(), l.title(), l.html(), l.capturedAt());
        requireOne(c, "SELECT count(*) FROM " + q("TG_DOCUMENTO_LEGAL")
                + " WHERE \"UU_ID_DOCUMENTO_LEGAL\"=? AND \"NU_CLAVE_UNICA\"=1 "
                + "AND \"CH_HASH_CONTENIDO\"=? AND \"VC_TITULO\"=? "
                + "AND \"CL_CONTENIDO_HTML\"=? AND \"DT_FECHA_VIGENCIA\"=? "
                + "AND \"VC_USR_INS\"='BST:LEGAL_BOOTSTRAP' AND \"VC_USR_UPD\" IS NULL",
                l.id(), l.sha256(), l.title(), l.html(), l.effectiveAt());
        verifyInitialAdmin(c, m.admin(), password);
    }

    void verifyInitialAdmin(Connection c, BootstrapManifest.Admin a, String password)
            throws SQLException {
        try (PreparedStatement p = c.prepareStatement("SELECT \"VC_CLAVE\", \"VC_NOMBRES\", "
                + "\"VC_APELLIDO_PATERNO\", \"VC_APELLIDO_MATERNO\", \"VC_TIPO_DOCUMENTO\", "
                + "\"DT_FECHA_NACIMIENTO\", \"VC_GENERO\", \"VC_CORREO\", \"VC_CELULAR\", "
                + "\"VC_PROFESION\" FROM " + q("TM_USUARIO")
                + " WHERE \"VC_DOCUMENTO_IDENTIDAD\"=? AND \"VC_TIPO_USUARIO\"='ADMIN' "
                + "AND \"VC_ESTADO\"='A' AND \"VC_USR_INS\"='BST:ADMIN_PROVISIONING' "
                + "AND \"VC_USR_UPD\" IS NULL AND \"DT_FECHA_UPD\" IS NULL "
                + "AND \"VC_HOST_UPD\" IS NULL")) {
            p.setString(1, a.document());
            try (ResultSet rs = p.executeQuery()) {
                if (!rs.next() || !encoder.matches(password, rs.getString(1))
                        || !a.firstName().equals(rs.getString(2)) || !a.paternalLastName().equals(rs.getString(3))
                        || !a.maternalLastName().equals(rs.getString(4)) || !a.documentType().equals(rs.getString(5))
                        || !a.birthDate().equals(rs.getObject(6, LocalDate.class))
                        || !a.gender().equals(rs.getString(7)) || !a.email().equals(rs.getString(8))
                        || !a.phone().equals(rs.getString(9)) || !a.profession().equals(rs.getString(10))
                        || rs.next()) throw new SQLException("Initial ADMIN differs");
            }
        }
    }

    private static void requireOne(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(sql
                + " AND \"DT_FECHA_UPD\" IS NULL AND \"VC_HOST_UPD\" IS NULL")) {
            for (int i = 0; i < params.length; i++) bind(p, i + 1, params[i]);
            try (ResultSet rs = p.executeQuery()) {
                rs.next(); if (rs.getLong(1) != 1) throw new SQLException("Bootstrap content differs");
            }
        }
    }
}
