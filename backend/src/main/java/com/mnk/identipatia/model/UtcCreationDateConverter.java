package com.mnk.identipatia.model;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/** Preserves the historical LocalDateTime API with an explicit UTC database instant. */
@Converter
public class UtcCreationDateConverter implements AttributeConverter<LocalDateTime, OffsetDateTime> {
    @Override
    public OffsetDateTime convertToDatabaseColumn(LocalDateTime value) {
        return value == null ? null : value.atOffset(ZoneOffset.UTC);
    }

    @Override
    public LocalDateTime convertToEntityAttribute(OffsetDateTime value) {
        return value == null ? null : value.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }
}
