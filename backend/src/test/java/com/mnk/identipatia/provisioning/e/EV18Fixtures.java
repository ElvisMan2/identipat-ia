package com.mnk.identipatia.provisioning.e;

import com.fasterxml.jackson.databind.JsonNode;
import com.mnk.identipatia.analysis.service.AnalysisAccessContext;
import com.mnk.identipatia.audit.AuditContext;
import com.mnk.identipatia.audit.AuditTarget;
import com.mnk.identipatia.audit.AuditValuesFactory;
import com.mnk.identipatia.audit.JpaAuditAdapter;
import com.mnk.identipatia.audit.TechnicalActor;
import com.mnk.identipatia.audit.TechnicalIdentityProvider;
import com.mnk.identipatia.model.StandardSession;
import com.mnk.identipatia.model.User;
import com.mnk.identipatia.provisioning.DbIdentity;
import com.mnk.identipatia.provisioning.RuntimeDatabaseChecks;
import com.mnk.identipatia.provisioning.SchemaContract;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

/** V18 fixture operations, bound to a D.4-provisioned E destination. */
public final class EV18Fixtures {
    private static final String SCHEMA = "\"USR_IDENTIPAT_IA\".";
    private static final String IP = "127.0.0.1";
    private final EIsolatedDatabase database;
    private final JpaAuditAdapter audit = new JpaAuditAdapter(new AuditValuesFactory(Clock.systemUTC()));

    public EV18Fixtures(EIsolatedDatabase database) {
        this.database = database;
    }

    public AuditContext admin() {
        return AuditContext.admin(initialAdminId(), IP);
    }

    public static AnalysisAccessContext adminAccess(User admin) {
        return AnalysisAccessContext.admin(admin, AuditContext.admin(admin.getUserId(), IP));
    }

    public static AnalysisAccessContext standardAccess(User user, StandardSession session) {
        return AnalysisAccessContext.standard(user, session, AuditContext.standard(user.getUserId(), IP));
    }

    public <T extends AuditTarget> T inserted(T entity) {
        audit.insert(entity, admin());
        return entity;
    }

    public <T extends AuditTarget> T insertedAt(T entity, AuditContext actor, Instant at) {
        new JpaAuditAdapter(new AuditValuesFactory(Clock.fixed(at, ZoneOffset.UTC)))
                .insert(entity, actor);
        return entity;
    }

    public <T extends AuditTarget> T registered(T entity) {
        audit.insert(entity, AuditContext.registration(IP));
        return entity;
    }

    public <T extends AuditTarget> T preauthenticated(T entity) {
        audit.insert(entity, AuditContext.preauthenticationSessionCreate(IP));
        return entity;
    }

    public <T extends AuditTarget> T insertedByStandard(T entity, long userId) {
        audit.insert(entity, AuditContext.standard(userId, IP));
        return entity;
    }

    public <T extends AuditTarget> T processed(T entity) {
        audit.insert(entity, AuditContext.process(TechnicalActor.ANALYSIS_WORKER,
                TechnicalIdentityProvider.fromEnvironment()));
        return entity;
    }

    public <T extends AuditTarget> T updated(T entity) {
        audit.update(entity, admin());
        return entity;
    }

    public <T extends AuditTarget> T updatedByProcess(T entity, TechnicalActor actor) {
        audit.update(entity, AuditContext.process(actor, TechnicalIdentityProvider.fromEnvironment()));
        return entity;
    }

    public String currentLegalHash() {
        try (Connection c = database.runtimeConnection();
             Statement s = c.createStatement();
             ResultSet rows = s.executeQuery("SELECT \"CH_HASH_CONTENIDO\" FROM "
                     + SCHEMA + "\"TG_DOCUMENTO_LEGAL\"")) {
            if (!rows.next()) throw new IllegalStateException("Approved legal document missing");
            String hash = rows.getString(1);
            if (rows.next()) throw new IllegalStateException("Legal document is not a singleton");
            return hash;
        } catch (SQLException ex) {
            throw new IllegalStateException("Cannot read approved legal document", ex);
        }
    }

    public Instant currentLegalEffectiveAt() {
        try (Connection c = database.runtimeConnection();
             Statement s = c.createStatement();
             ResultSet rows = s.executeQuery("SELECT \"DT_FECHA_VIGENCIA\" FROM "
                     + SCHEMA + "\"TG_DOCUMENTO_LEGAL\"")) {
            if (!rows.next()) throw new IllegalStateException("Approved legal document missing");
            Instant effective = rows.getObject(1, java.time.OffsetDateTime.class).toInstant();
            if (rows.next()) throw new IllegalStateException("Legal document is not a singleton");
            return effective;
        } catch (SQLException ex) {
            throw new IllegalStateException("Cannot read approved legal effective date", ex);
        }
    }

    /** Advances only the effective instant in this scenario to exercise reacceptance. */
    public void advanceLegalEffectivePeriodForScenario() {
        String hash = currentLegalHash();
        try (Connection c = database.migratorConnection()) {
            DbIdentity.read(c).require(database.target(), database.target().migratorRole(),
                    database.receipt().oid());
            try (PreparedStatement p = c.prepareStatement("UPDATE " + SCHEMA
                    + "\"TG_DOCUMENTO_LEGAL\" SET \"DT_FECHA_VIGENCIA\"="
                    + "\"DT_FECHA_VIGENCIA\" + interval '1 microsecond', "
                    + "\"VC_USR_UPD\"=?, \"DT_FECHA_UPD\"=clock_timestamp(), "
                    + "\"VC_HOST_UPD\"=? WHERE \"CH_HASH_CONTENIDO\"=?")) {
                p.setString(1, admin().actor());
                p.setString(2, admin().host());
                p.setString(3, hash);
                if (p.executeUpdate() != 1) throw new IllegalStateException("Current legal period missing");
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Cannot advance isolated legal period", ex);
        }
    }

    public java.util.UUID initialDisclaimerId() {
        try (Connection c = database.runtimeConnection();
             Statement s = c.createStatement();
             ResultSet rows = s.executeQuery("SELECT \"UU_ID_AVISO\" FROM "
                     + SCHEMA + "\"TG_AVISO_REPORTE\" WHERE \"VC_ORIGEN_REGISTRO\"='SYSTEM'")) {
            if (!rows.next()) throw new IllegalStateException("Approved disclaimer missing");
            java.util.UUID id = (java.util.UUID) rows.getObject(1);
            if (rows.next()) throw new IllegalStateException("Multiple system disclaimers");
            return id;
        } catch (SQLException ex) {
            throw new IllegalStateException("Cannot read approved disclaimer", ex);
        }
    }

    public long activeGuideVersion(String type) {
        return database.manifest().guides().stream()
                .filter(guide -> guide.type().name().equals(type) && "ACTIVE".equals(guide.status()))
                .findFirst().orElseThrow(() -> new IllegalStateException("Approved active guide missing"))
                .version();
    }

    public long nextGuideVersion(String type) {
        try (Connection c = database.runtimeConnection();
             PreparedStatement p = c.prepareStatement("SELECT \"NU_SIGUIENTE_VERSION\" FROM "
                     + SCHEMA + "\"TG_CONTADOR_VERSION_GUIA\" WHERE \"VC_TIPO_PROTECCION\"=?")) {
            p.setString(1, type);
            try (ResultSet rows = p.executeQuery()) {
                if (!rows.next()) throw new IllegalStateException("Approved guide counter missing");
                long version = rows.getLong(1);
                if (rows.next()) throw new IllegalStateException("Guide counter duplicated");
                return version;
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Cannot read guide counter", ex);
        }
    }

    public long initialAdminId() {
        try (Connection c = database.runtimeConnection();
             PreparedStatement p = c.prepareStatement("SELECT \"NU_ID_USUARIO\" FROM "
                     + SCHEMA + "\"TM_USUARIO\" WHERE \"VC_USR_INS\"='BST:ADMIN_PROVISIONING'")) {
            try (ResultSet rows = p.executeQuery()) {
                if (!rows.next()) throw new IllegalStateException("Initial ADMIN missing");
                long id = rows.getLong(1);
                if (rows.next()) throw new IllegalStateException("Multiple initial ADMIN users");
                return id;
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Cannot read initial ADMIN", ex);
        }
    }

    /** A missing-context negative case uses the owner role only for one operational row. */
    public void removeReportContext(UUID analysisId) {
        try (Connection c = database.migratorConnection()) {
            DbIdentity.read(c).require(database.target(), database.target().migratorRole(),
                    database.receipt().oid());
            SchemaContract.requireMigrated(c, false);
            try (PreparedStatement p = c.prepareStatement("DELETE FROM " + SCHEMA
                    + "\"TT_CONTEXTO_REPORTE\" WHERE \"UU_ID_ANALISIS\"=?")) {
                p.setObject(1, analysisId);
                if (p.executeUpdate() != 1) throw new IllegalStateException("Expected report context missing");
            }
            RuntimeDatabaseChecks.requireContent(c);
        } catch (SQLException ex) {
            throw new IllegalStateException("Cannot remove operational report context", ex);
        }
    }

    /** Construct an unsupported historical payload without granting UPDATE to runtime. */
    public void replaceResultForNegativeCase(UUID analysisId, JsonNode result) {
        replaceResultForNegativeCase(analysisId, result.path("schemaVersion").asText(), result);
    }

    public void replaceResultForNegativeCase(UUID analysisId, String version, JsonNode result) {
        if (!version.matches("analysis-result/[0-9]+\\.[0-9]+"))
            throw new IllegalArgumentException("A versioned result is required");
        AuditContext actor = AuditContext.process(TechnicalActor.ANALYSIS_WORKER,
                TechnicalIdentityProvider.fromEnvironment());
        try (Connection c = database.migratorConnection()) {
            DbIdentity.read(c).require(database.target(), database.target().migratorRole(),
                    database.receipt().oid());
            SchemaContract.requireMigrated(c, false);
            try (PreparedStatement p = c.prepareStatement("UPDATE " + SCHEMA
                    + "\"TT_RESULTADO_ANALISIS\" SET \"VC_VERSION_ESQUEMA\"=?, "
                    + "\"JS_RESULTADO\"=?::jsonb, \"VC_USR_UPD\"=?, "
                    + "\"DT_FECHA_UPD\"=CURRENT_TIMESTAMP, \"VC_HOST_UPD\"=? "
                    + "WHERE \"UU_ID_ANALISIS\"=?")) {
                p.setString(1, version);
                p.setString(2, result.toString());
                p.setString(3, actor.actor());
                p.setString(4, actor.host());
                p.setObject(5, analysisId);
                if (p.executeUpdate() != 1) throw new IllegalStateException("Expected result missing");
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Cannot prepare unsupported result", ex);
        }
    }

    public void corruptImageShaForNegativeCase(UUID analysisId, String sha) {
        if (!sha.matches("[a-f0-9]{64}")) throw new IllegalArgumentException("SHA-256 required");
        updateOperationalJsonOrSha("UPDATE " + SCHEMA + "\"TT_DOCUMENTO_IMAGEN_ANALISIS\" "
                + "SET \"VC_SHA256\"=?, \"VC_USR_UPD\"=?, \"DT_FECHA_UPD\"=clock_timestamp(), "
                + "\"VC_HOST_UPD\"=? WHERE \"UU_ID_ANALISIS\"=?", sha, analysisId);
    }

    public void replaceInputMetadataForNegativeCase(UUID analysisId, JsonNode metadata) {
        updateOperationalJsonOrSha("UPDATE " + SCHEMA + "\"TT_ENTRADA_ANALISIS\" "
                + "SET \"JS_METADATA_ORIGEN\"=?::jsonb, \"VC_USR_UPD\"=?, "
                + "\"DT_FECHA_UPD\"=clock_timestamp(), \"VC_HOST_UPD\"=? "
                + "WHERE \"UU_ID_ANALISIS\"=?", metadata.toString(), analysisId);
    }

    private void updateOperationalJsonOrSha(String sql, String value, UUID analysisId) {
        try (Connection c = database.migratorConnection()) {
            DbIdentity.read(c).require(database.target(), database.target().migratorRole(),
                    database.receipt().oid());
            try (PreparedStatement p = c.prepareStatement(sql)) {
                p.setString(1, value);
                p.setString(2, admin().actor());
                p.setString(3, admin().host());
                p.setObject(4, analysisId);
                if (p.executeUpdate() != 1) throw new IllegalStateException("Operational row missing");
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Cannot prepare isolated negative case", ex);
        }
    }

    /** Test-only DDL is confined to the single E destination opened for this scenario. */
    public void installAdmissionFailureTrigger() {
        executeScenarioDdl("""
                CREATE FUNCTION "USR_IDENTIPAT_IA".reject_test_admission_acceptance() RETURNS trigger
                LANGUAGE plpgsql AS $$ BEGIN
                  IF NEW."VC_ESTADO" = 'ACCEPTED' THEN
                    RAISE EXCEPTION 'synthetic acceptance failure';
                  END IF;
                  RETURN NEW;
                END $$
                """);
        executeScenarioDdl("""
                CREATE TRIGGER reject_test_admission_acceptance_trigger
                BEFORE UPDATE ON "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS"
                FOR EACH ROW EXECUTE FUNCTION "USR_IDENTIPAT_IA".reject_test_admission_acceptance()
                """);
    }

    public void removeAdmissionFailureTrigger() {
        executeScenarioDdl("DROP TRIGGER IF EXISTS reject_test_admission_acceptance_trigger ON "
                + SCHEMA + "\"TT_ADMISION_ANALISIS\"");
        executeScenarioDdl("DROP FUNCTION IF EXISTS " + SCHEMA
                + "reject_test_admission_acceptance()");
    }

    public void installIdempotencyFailureTrigger() {
        executeScenarioDdl("""
                CREATE FUNCTION "USR_IDENTIPAT_IA".reject_test_idempotency_acceptance() RETURNS trigger
                LANGUAGE plpgsql AS $$ BEGIN
                  IF NEW."VC_ESTADO" = 'ACCEPTED' THEN
                    RAISE EXCEPTION 'synthetic idempotency acceptance failure';
                  END IF;
                  RETURN NEW;
                END $$
                """);
        executeScenarioDdl("""
                CREATE TRIGGER reject_test_idempotency_acceptance_trigger
                BEFORE UPDATE ON "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS"
                FOR EACH ROW EXECUTE FUNCTION "USR_IDENTIPAT_IA".reject_test_idempotency_acceptance()
                """);
    }

    public void removeIdempotencyFailureTrigger() {
        executeScenarioDdl("DROP TRIGGER IF EXISTS reject_test_idempotency_acceptance_trigger ON "
                + SCHEMA + "\"TE_IDEMPOTENCIA_ANALISIS\"");
        executeScenarioDdl("DROP FUNCTION IF EXISTS " + SCHEMA
                + "reject_test_idempotency_acceptance()");
    }

    public void dropClaimRetentionConstraint() {
        executeScenarioDdl("ALTER TABLE " + SCHEMA + "\"TE_IDEMPOTENCIA_ANALISIS\" "
                + "DROP CONSTRAINT \"CK_IDEMPOTENCIA_ANALISIS_07\"");
    }

    public void restoreClaimRetentionConstraint() {
        executeScenarioDdl("ALTER TABLE " + SCHEMA + "\"TE_IDEMPOTENCIA_ANALISIS\" "
                + "ADD CONSTRAINT \"CK_IDEMPOTENCIA_ANALISIS_07\" CHECK ("
                + "\"VC_ESTADO\" <> 'IN_PROGRESS' OR "
                + "\"DT_EXPIRACION_CLAIM\" < \"DT_FECHA_EXPIRACION\")");
    }

    private void executeScenarioDdl(String sql) {
        try (Connection c = database.migratorConnection()) {
            DbIdentity.read(c).require(database.target(), database.target().migratorRole(),
                    database.receipt().oid());
            try (Statement s = c.createStatement()) {
                s.execute(sql);
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Isolated scenario DDL failed", ex);
        }
    }

    /** Only operational rows are removed; institutional rows and sequences are never reset. */
    public void clearOperationalRows() {
        try (Connection c = database.migratorConnection()) {
            DbIdentity.read(c).require(database.target(), database.target().migratorRole(),
                    database.receipt().oid());
            SchemaContract.requireMigrated(c, false);
            RuntimeDatabaseChecks.requireContent(c);
            c.setAutoCommit(false);
            try (Statement s = c.createStatement()) {
                for (String table : new String[]{"TE_VISUALIZACION_GUIA", "TT_CONTEXTO_REPORTE",
                        "TT_RESULTADO_ANALISIS", "TE_INVOCACION_IA", "TT_DOCUMENTO_IMAGEN_ANALISIS",
                        "TT_DOCUMENTO_PDF_ANALISIS", "TT_ENTRADA_ANALISIS", "TE_IDEMPOTENCIA_ANALISIS",
                        "TT_ADMISION_ANALISIS", "TT_ANALISIS", "TH_ACEPTACION_TERMINOS",
                        "TH_EVENTO_CONSENTIMIENTO", "TE_SESION_ESTANDAR"}) {
                    s.executeUpdate("DELETE FROM " + SCHEMA + "\"" + table + "\"");
                }
                s.executeUpdate("DELETE FROM " + SCHEMA + "\"TM_USUARIO\" "
                        + "WHERE \"VC_USR_INS\" <> 'BST:ADMIN_PROVISIONING'");
                RuntimeDatabaseChecks.requireContent(c);
                c.commit();
            } catch (Exception failure) {
                c.rollback();
                throw failure;
            }
        } catch (Exception ex) {
            throw new IllegalStateException("Safe operational fixture cleanup failed", ex);
        }
    }
}
