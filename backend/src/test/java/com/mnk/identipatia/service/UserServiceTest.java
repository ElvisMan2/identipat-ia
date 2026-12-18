package com.mnk.identipatia.service;

import com.mnk.identipatia.audit.AuditContext;
import com.mnk.identipatia.audit.AuditContextException;
import com.mnk.identipatia.audit.AuditValuesFactory;
import com.mnk.identipatia.audit.JpaAuditAdapter;
import com.mnk.identipatia.dto.DocumentRecognitionRequest;
import com.mnk.identipatia.dto.DocumentRecognitionResponse;
import com.mnk.identipatia.dto.StandardUserRegistrationRequest;
import com.mnk.identipatia.dto.StandardUserRegistrationResponse;
import com.mnk.identipatia.dto.LegalAcceptanceRequest;
import com.mnk.identipatia.dto.UserDTO;
import com.mnk.identipatia.dto.PagedResponse;
import com.mnk.identipatia.exception.InvalidUserDataException;
import com.mnk.identipatia.exception.UserNotFoundException;
import com.mnk.identipatia.mapper.UserMapper;
import com.mnk.identipatia.model.User;
import com.mnk.identipatia.repository.UserRepository;
import com.mnk.identipatia.repository.StandardSessionRepository;
import com.mnk.identipatia.legal.repository.UserTermsAcceptanceRepository;
import com.mnk.identipatia.legal.service.TermsAcceptanceService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentMatchers;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private UserMapper userMapper;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private StandardSessionRepository standardSessionRepository;

    @Mock
    private TermsAcceptanceService termsAcceptanceService;

    @Mock
    private UserTermsAcceptanceRepository termsAcceptanceRepository;

    @Mock
    private UserCsvExporter userCsvExporter;

    private UserService userService;

    private static final AuditContext REGISTRATION = AuditContext.registration("192.0.2.7");
    private static final AuditContext ADMIN = AuditContext.admin(42, "192.0.2.7");
    private static final Instant AUDIT_TIME = Instant.parse("2026-12-17T12:00:00Z");

    @BeforeEach
    void setUp() {
        userService = new UserService(userRepository, userMapper, passwordEncoder,
                standardSessionRepository, userCsvExporter, termsAcceptanceService,
                termsAcceptanceRepository,
                new JpaAuditAdapter(new AuditValuesFactory(Clock.fixed(AUDIT_TIME, ZoneOffset.UTC))));
    }

    @Test
    void registerStandardForcesStandardActiveAndPasswordlessUser() {
        StandardUserRegistrationRequest request = registrationRequest("12345678", "DNI");
        User mappedUser = new User();

        when(userRepository.existsByDoi(request.getDoi())).thenReturn(false);
        when(userMapper.toEntity(request)).thenReturn(mappedUser);
        when(userRepository.saveAndFlush(mappedUser)).thenAnswer(invocation -> {
            mappedUser.setUserId(17L);
            return mappedUser;
        });

        StandardUserRegistrationResponse response = userService.registerStandard(request, REGISTRATION);

        ArgumentCaptor<User> savedUser = ArgumentCaptor.forClass(User.class);
        verify(userRepository).saveAndFlush(savedUser.capture());
        assertEquals("STANDARD", savedUser.getValue().getUserType());
        assertEquals("A", savedUser.getValue().getStatus());
        assertNull(savedUser.getValue().getPassword());
        assertEquals(17L, savedUser.getValue().getUserId());
        assertEquals(LocalDateTime.ofInstant(AUDIT_TIME, ZoneOffset.UTC), savedUser.getValue().getCreationDate());
        assertEquals(true, response.isRegistered());
        verifyNoInteractions(passwordEncoder);
        verify(termsAcceptanceService).acceptCurrent(17L,
                "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                TermsAcceptanceService.STANDARD_REGISTRATION, AuditContext.registrationTerms("192.0.2.7"));
    }

    @Test
    void registerStandardRejectsDuplicateDocument() {
        StandardUserRegistrationRequest request = registrationRequest("12345678", "DNI");
        when(userRepository.existsByDoi(request.getDoi())).thenReturn(true);

        assertThrows(InvalidUserDataException.class, () -> userService.registerStandard(request, REGISTRATION));

        verify(userMapper, never()).toEntity(any(StandardUserRegistrationRequest.class));
        verify(userRepository, never()).saveAndFlush(any(User.class));
        verifyNoInteractions(passwordEncoder);
    }

    @Test
    void registrationStampsOnlyInitialInsertBeforeGeneratedIdAndKeepsInsAfterIdAssignment() {
        StandardUserRegistrationRequest request = registrationRequest("12345678", "DNI");
        User user = new User();
        when(userMapper.toEntity(request)).thenReturn(user);
        when(userRepository.saveAndFlush(user)).thenAnswer(invocation -> {
            assertNull(user.getUserId());
            assertEquals("REG:STANDARD", auditField(user, "insertionActor"));
            assertEquals("192.0.2.7", auditField(user, "insertionHost"));
            assertNull(auditField(user, "updateActor"));
            user.setUserId(17L);
            return user;
        });

        userService.registerStandard(request, REGISTRATION);

        assertEquals(17L, user.getUserId());
        assertEquals("REG:STANDARD", auditField(user, "insertionActor"));
        assertEquals(LocalDateTime.ofInstant(AUDIT_TIME, ZoneOffset.UTC), user.getCreationDate());
        verify(termsAcceptanceService).acceptCurrent(17L,
                request.getLegalAcceptance().contentHash(), TermsAcceptanceService.STANDARD_REGISTRATION,
                AuditContext.registrationTerms("192.0.2.7"));
    }

    @Test
    void registrationRejectsMissingOrHumanContextBeforeWriting() {
        StandardUserRegistrationRequest request = registrationRequest("12345678", "DNI");
        assertThrows(AuditContextException.class, () -> userService.registerStandard(request, null));
        assertThrows(AuditContextException.class, () -> userService.registerStandard(request, ADMIN));
        assertThrows(AuditContextException.class,
                () -> userService.registerStandard(request, AuditContext.registrationTerms("192.0.2.7")));
        verifyNoInteractions(userRepository, userMapper, termsAcceptanceService);
    }

    @Test
    void identifyDocumentRecognizesStandardWithoutRequestingPassword() {
        DocumentRecognitionRequest request = recognitionRequest("12345678", "DNI");
        User standard = user();
        standard.setDoi("12345678");
        standard.setDoiType("DNI");
        standard.setUserType("STANDARD");
        when(userRepository.findByDoi("12345678")).thenReturn(Optional.of(standard));

        assertEquals(true, userService.identifyDocument(request).isRegistered());
        assertFalse(userService.identifyDocument(request).isPasswordRequired());
    }

    @Test
    void identifyDocumentRequestsPasswordForAdmin() {
        DocumentRecognitionRequest request = recognitionRequest("87654321", "CE");
        User admin = user();
        admin.setDoi("87654321");
        admin.setDoiType("CE");
        admin.setUserType("ADMIN");
        when(userRepository.findByDoi("87654321")).thenReturn(Optional.of(admin));

        DocumentRecognitionResponse response = userService.identifyDocument(request);

        assertTrue(response.isRegistered());
        assertTrue(response.isPasswordRequired());
    }

    @Test
    void identifyDocumentReturnsFalseForUnknownDocument() {
        DocumentRecognitionRequest request = recognitionRequest("99999999", "CE");
        when(userRepository.findByDoi("99999999")).thenReturn(Optional.empty());

        assertFalse(userService.identifyDocument(request).isRegistered());
        assertFalse(userService.identifyDocument(request).isPasswordRequired());
    }

    @Test
    void findAllMapsARepositoryPageAndPreservesMetadata() {
        User first = user();
        User second = user();
        UserDTO firstDTO = userDTO(1L, "Ana", "Torres", "Salas", "12345678", "DNI");
        UserDTO secondDTO = userDTO(2L, "Luis", "Ramos", "Diaz", "87654321", "CE");
        UserSearchCriteria criteria = UserSearchCriteria.of(
                1, 2, null, null, null, null, "creationDate,desc");

        when(userRepository.findAll(
                ArgumentMatchers.<Specification<User>>any(),
                any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(first, second), criteria.toPageable(), 5));
        when(userMapper.toDto(first)).thenReturn(firstDTO);
        when(userMapper.toDto(second)).thenReturn(secondDTO);

        PagedResponse<UserDTO> response = userService.findAll(criteria);

        assertEquals(List.of(firstDTO, secondDTO), response.content());
        assertEquals(1, response.page());
        assertEquals(2, response.size());
        assertEquals(5, response.totalElements());
        assertEquals(3, response.totalPages());
        assertFalse(response.first());
        assertFalse(response.last());
        verify(userMapper).toDto(first);
        verify(userMapper).toDto(second);
    }

    @Test
    void findByIdReturnsMappedUser() {
        User user = user();
        UserDTO expected = userDTO(7L, "Ana", "Torres", "Salas", "12345678", "DNI");
        when(userRepository.findById(7L)).thenReturn(Optional.of(user));
        when(userMapper.toDto(user)).thenReturn(expected);

        assertEquals(expected, userService.findById(7L));
        verify(userRepository).findById(7L);
    }

    @Test
    void updateChangesBusinessFieldsAndPreservesIdAndCreationDate() {
        User existing = user();
        existing.setUserId(7L);
        LocalDateTime creationDate = LocalDateTime.of(2025, 1, 1, 10, 0);
        existing.setCreationDate(creationDate);
        existing.setDoi("12345678");
        existing.setDoiType("DNI");
        existing.setPassword("encoded-password");
        UserDTO request = userDTO(null, "Luis", "Ramos", "Diaz", "87654321", "CE");
        UserDTO expected = userDTO(7L, "Luis", "Ramos", "Diaz", "87654321", "CE");

        when(userRepository.findById(7L)).thenReturn(Optional.of(existing));
        when(userRepository.save(existing)).thenReturn(existing);
        when(userMapper.toDto(existing)).thenReturn(expected);

        assertEquals(expected, userService.update(7L, request, ADMIN));
        assertEquals(7L, existing.getUserId());
        assertEquals(creationDate, existing.getCreationDate());
        assertEquals("Luis", existing.getFirstName());
        assertEquals("Ramos", existing.getPaternalLastName());
        assertEquals("Diaz", existing.getMaternalLastName());
        assertEquals("12345678", existing.getDoi());
        assertEquals("DNI", existing.getDoiType());
        assertEquals("encoded-password", existing.getPassword());
        assertEquals(LocalDate.of(1990, 1, 1), existing.getBirthDate());
        assertEquals("FEMALE", existing.getGender());
        assertEquals("ana.torres@example.com", existing.getEmail());
        assertEquals("912345678", existing.getMobilePhone());
        assertEquals("STANDARD", existing.getUserType());
        assertEquals("Abogada", existing.getProfession());
        verify(userRepository).save(existing);
    }

    @Test
    void updateStampsAdminActorOnlyForARealChangeAndPreservesInsertion() {
        User user = user();
        user.setFirstName("Ana");
        user.setCreationDate(LocalDateTime.of(2025, 1, 1, 10, 0));
        UserDTO request = userDTO(null, "Luis", null, null, null, null);
        when(userRepository.findById(7L)).thenReturn(Optional.of(user));
        when(userRepository.save(user)).thenReturn(user);

        userService.update(7L, request, ADMIN);

        assertEquals("ADM:42", auditField(user, "updateActor"));
        assertEquals(AUDIT_TIME, auditField(user, "updateAt"));
        assertEquals("192.0.2.7", auditField(user, "updateHost"));
        assertEquals(LocalDateTime.of(2025, 1, 1, 10, 0), user.getCreationDate());
        assertNull(auditField(user, "insertionActor"));
    }

    @Test
    void unchangedPartialUpdateDoesNotCreateAuditUpdate() {
        User user = user();
        UserDTO request = userDTO(null, null, null, null, null, null);
        user.setBirthDate(request.getBirthDate());
        user.setGender(request.getGender());
        user.setEmail(request.getEmail());
        user.setMobilePhone(request.getMobilePhone());
        user.setUserType(request.getUserType());
        user.setProfession(request.getProfession());
        when(userRepository.findById(7L)).thenReturn(Optional.of(user));
        when(userRepository.save(user)).thenReturn(user);

        userService.update(7L, request, ADMIN);

        assertNull(auditField(user, "updateActor"));
        verify(userRepository).save(user);
    }

    @Test
    void unchangedFullUpdateDoesNotCreateAuditUpdate() {
        UserDTO request = userDTO(null, "Ana", "Torres", "Salas", "12345678", "DNI");
        User user = user();
        user.setFirstName(request.getFirstName());
        user.setPaternalLastName(request.getPaternalLastName());
        user.setMaternalLastName(request.getMaternalLastName());
        user.setDoi(request.getDoi());
        user.setDoiType(request.getDoiType());
        user.setBirthDate(request.getBirthDate());
        user.setGender(request.getGender());
        user.setEmail(request.getEmail());
        user.setMobilePhone(request.getMobilePhone());
        user.setUserType(request.getUserType());
        user.setProfession(request.getProfession());
        when(userRepository.findById(7L)).thenReturn(Optional.of(user));
        when(userRepository.save(user)).thenReturn(user);

        userService.updateAll(7L, request, ADMIN);

        assertNull(auditField(user, "updateActor"));
        verify(userRepository).save(user);
    }

    @Test
    void fullUpdateAuditsChangesButKeepsInsAndRejectsInvalidActor() {
        User user = user();
        user.setUserId(7L);
        user.setCreationDate(LocalDateTime.of(2025, 1, 1, 10, 0));
        UserDTO request = userDTO(null, "Luis", "Ramos", "Diaz", "87654321", "CE");
        when(userRepository.findById(7L)).thenReturn(Optional.of(user));
        when(userRepository.save(user)).thenReturn(user);

        userService.updateAll(7L, request, ADMIN);

        assertEquals("ADM:42", auditField(user, "updateActor"));
        assertEquals(LocalDateTime.of(2025, 1, 1, 10, 0), user.getCreationDate());
        assertThrows(AuditContextException.class, () -> userService.updateAll(7L, request, REGISTRATION));
    }

    @Test
    void deleteRemovesExistingUser() {
        User existing = user();
        when(userRepository.findById(7L)).thenReturn(Optional.of(existing));

        userService.delete(7L, ADMIN);

        verify(userRepository).delete(existing);
        assertNull(auditField(existing, "updateActor"));
    }

    @Test
    void deleteDeactivatesUserWhenHistoricalSessionsExist() {
        User existing = user();
        existing.setStatus("A");
        when(userRepository.findById(7L)).thenReturn(Optional.of(existing));
        when(standardSessionRepository.existsByUserUserId(7L)).thenReturn(true);

        userService.delete(7L, ADMIN);

        assertEquals("I", existing.getStatus());
        verify(userRepository).save(existing);
        verify(userRepository, never()).delete(existing);
        assertEquals("ADM:42", auditField(existing, "updateActor"));
        assertEquals(AUDIT_TIME, auditField(existing, "updateAt"));
    }

    @Test
    void deletingAlreadyInactiveUserDoesNotCreateAnotherAuditUpdate() {
        User user = user();
        user.setStatus("I");
        when(userRepository.findById(7L)).thenReturn(Optional.of(user));
        when(standardSessionRepository.existsByUserUserId(7L)).thenReturn(true);

        userService.delete(7L, ADMIN);

        assertNull(auditField(user, "updateActor"));
        verify(userRepository).save(user);
    }

    private static Object auditField(User user, String field) {
        return ReflectionTestUtils.getField(user, field);
    }

    @Test
    void operationsThrowWhenUserDoesNotExist() {
        when(userRepository.findById(7L)).thenReturn(Optional.empty());

        assertThrows(UserNotFoundException.class, () -> userService.findById(7L));
        assertThrows(UserNotFoundException.class, () -> userService.update(7L, userDTO(null, "Luis", "Ramos", "Diaz", "87654321", "CE"), ADMIN));
        assertThrows(UserNotFoundException.class, () -> userService.delete(7L, ADMIN));
        verifyNoInteractions(userMapper);
    }

    private static User user() {
        return new User();
    }

    private static DocumentRecognitionRequest recognitionRequest(String doi, String doiType) {
        DocumentRecognitionRequest request = new DocumentRecognitionRequest();
        request.setDoi(doi);
        request.setDoiType(doiType);
        return request;
    }

    private static StandardUserRegistrationRequest registrationRequest(String doi, String doiType) {
        StandardUserRegistrationRequest request = new StandardUserRegistrationRequest();
        request.setFirstName("Ana");
        request.setPaternalLastName("Torres");
        request.setMaternalLastName("Salas");
        request.setDoi(doi);
        request.setDoiType(doiType);
        request.setBirthDate(LocalDate.of(1990, 1, 1));
        request.setGender("FEMALE");
        request.setEmail("ana.torres@example.com");
        request.setMobilePhone("912345678");
        request.setProfession("Abogada");
        request.setLegalAcceptance(new LegalAcceptanceRequest(
                "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", true));
        return request;
    }

    private static UserDTO userDTO(Long id, String firstName, String paternalLastName,
            String maternalLastName, String doi, String doiType) {
        return UserDTO.builder()
                .userId(id)
                .firstName(firstName)
                .paternalLastName(paternalLastName)
                .maternalLastName(maternalLastName)
                .doi(doi)
                .doiType(doiType)
                .birthDate(LocalDate.of(1990, 1, 1))
                .gender("FEMALE")
                .email("ana.torres@example.com")
                .mobilePhone("912345678")
                .userType("STANDARD")
                .profession("Abogada")
                .build();
    }
}
