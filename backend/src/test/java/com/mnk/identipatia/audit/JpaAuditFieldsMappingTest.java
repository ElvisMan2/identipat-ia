package com.mnk.identipatia.audit;

import com.mnk.identipatia.analysis.model.Analysis;
import com.mnk.identipatia.model.User;
import jakarta.persistence.Column;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.*;

class JpaAuditFieldsMappingTest {
    @Test
    void insertionTripletUsesOneTimestampAndDoesNotRewriteOnUpdate() throws Exception {
        Analysis analysis = new Analysis();
        Instant inserted = Instant.parse("2026-12-17T12:00:00Z");
        analysis.setInsertionAudit(new AuditStamp("BST:MIGRATION", inserted, "host.example"));
        assertEquals(inserted, analysis.getCreatedAt());
        assertEquals("BST:MIGRATION", field("insertionActor").get(analysis));
        assertFalse(field("insertionActor").getAnnotation(Column.class).updatable());
        assertFalse(field("insertionHost").getAnnotation(Column.class).updatable());
        assertFalse(Analysis.class.getDeclaredField("createdAt").getAnnotation(Column.class).updatable());

        analysis.setUpdateAudit(new AuditStamp("PRC:ANALYSIS_WORKER", inserted.plusSeconds(1), "other.example"));
        assertEquals(inserted, analysis.getCreatedAt());
        assertEquals("BST:MIGRATION", field("insertionActor").get(analysis));
        assertEquals("PRC:ANALYSIS_WORKER", field("updateActor").get(analysis));
    }

    @Test
    void legacyUserDateHasExplicitUtcConversionAndOnePhysicalColumn() throws Exception {
        User user = new User();
        Instant at = Instant.parse("2026-12-17T12:00:00Z");
        user.setInsertionAudit(new AuditStamp("BST:MIGRATION", at, "host.example"));
        assertEquals(LocalDateTime.ofInstant(at, ZoneOffset.UTC), user.getCreationDate());
        assertEquals(at.atOffset(ZoneOffset.UTC),
                new com.mnk.identipatia.model.UtcCreationDateConverter()
                        .convertToDatabaseColumn(user.getCreationDate()));
        assertFalse(User.class.getDeclaredField("creationDate").getAnnotation(Column.class).updatable());
    }

    @Test
    void converterRoundTripsOffsetsToTheSameUtcInstant() {
        var converter = new com.mnk.identipatia.model.UtcCreationDateConverter();
        var local = LocalDateTime.of(2026, 12, 17, 7, 30, 15, 123456789);
        var db = converter.convertToDatabaseColumn(local);
        assertEquals(ZoneOffset.UTC, db.getOffset());
        assertEquals(local, converter.convertToEntityAttribute(db));
        var nonUtc = db.withOffsetSameInstant(ZoneOffset.ofHours(-5));
        assertEquals(local, converter.convertToEntityAttribute(nonUtc));
        assertNull(converter.convertToDatabaseColumn(null));
        assertNull(converter.convertToEntityAttribute(null));
    }

    private static Field field(String name) throws Exception {
        Field field = JpaAuditFields.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
