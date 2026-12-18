package com.mnk.identipatia.service;

import com.mnk.identipatia.audit.AuditContext;
import com.mnk.identipatia.audit.AuditContextException;
import com.mnk.identipatia.audit.AuditOrigin;
import com.mnk.identipatia.audit.JpaAuditAdapter;
import com.mnk.identipatia.dto.DocumentRecognitionRequest;
import com.mnk.identipatia.dto.DocumentRecognitionResponse;
import com.mnk.identipatia.dto.StandardUserRegistrationRequest;
import com.mnk.identipatia.dto.StandardUserRegistrationResponse;
import com.mnk.identipatia.dto.UserDTO;
import com.mnk.identipatia.dto.PagedResponse;
import com.mnk.identipatia.exception.InvalidUserDataException;
import com.mnk.identipatia.exception.UserNotFoundException;
import com.mnk.identipatia.mapper.UserMapper;
import com.mnk.identipatia.exception.ApiException;
import com.mnk.identipatia.legal.repository.UserTermsAcceptanceRepository;
import com.mnk.identipatia.legal.service.TermsAcceptanceService;
import com.mnk.identipatia.model.User;
import com.mnk.identipatia.repository.UserRepository;
import com.mnk.identipatia.repository.UserSpecifications;
import com.mnk.identipatia.repository.StandardSessionRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;

import java.util.Objects;

@Service
public class UserService {

    private static final String ACTIVE_STATUS = "A";
    private static final String ADMIN_USER_TYPE = "ADMIN";
    private static final String STANDARD_USER_TYPE = "STANDARD";

    private final UserRepository userRepository;
    private final UserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final StandardSessionRepository standardSessionRepository;
    private final UserCsvExporter userCsvExporter;
    private final TermsAcceptanceService termsAcceptanceService;
    private final UserTermsAcceptanceRepository termsAcceptanceRepository;
    private final JpaAuditAdapter auditAdapter;

    public UserService(
            UserRepository userRepository,
            UserMapper userMapper,
            PasswordEncoder passwordEncoder,
            StandardSessionRepository standardSessionRepository,
            UserCsvExporter userCsvExporter,
            TermsAcceptanceService termsAcceptanceService,
            UserTermsAcceptanceRepository termsAcceptanceRepository,
            JpaAuditAdapter auditAdapter) {
        this.userRepository = userRepository;
        this.userMapper = userMapper;
        this.passwordEncoder = passwordEncoder;
        this.standardSessionRepository = standardSessionRepository;
        this.userCsvExporter = userCsvExporter;
        this.termsAcceptanceService = termsAcceptanceService;
        this.termsAcceptanceRepository = termsAcceptanceRepository;
        this.auditAdapter = auditAdapter;
    }

    public DocumentRecognitionResponse identifyDocument(DocumentRecognitionRequest request) {
        return userRepository.findByDoi(request.getDoi())
            .filter(user -> request.getDoiType().equalsIgnoreCase(user.getDoiType()))
            .map(user -> new DocumentRecognitionResponse(
                true,
                ADMIN_USER_TYPE.equals(user.getUserType()),
                "A".equalsIgnoreCase(user.getStatus())))
            .orElseGet(() -> new DocumentRecognitionResponse(false, false));
    }

    @Transactional
    public StandardUserRegistrationResponse registerStandard(StandardUserRegistrationRequest request,
            AuditContext auditContext) {
        requireOrigin(auditContext, AuditOrigin.REGISTRATION);
        if (!"REG:STANDARD".equals(auditContext.actor())) {
            throw new AuditContextException("User registration audit actor is invalid");
        }
        if (request.getLegalAcceptance() == null
                || !Boolean.TRUE.equals(request.getLegalAcceptance().accepted())
                || request.getLegalAcceptance().contentHash() == null
                || request.getLegalAcceptance().contentHash().isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "LEGAL_ACCEPTANCE_REQUIRED",
                    "Explicit acceptance of the current legal content is required");
        }
        termsAcceptanceService.requireMatchingCurrent(request.getLegalAcceptance().contentHash());
        validateUniqueDoi(request.getDoi());
        User user = userMapper.toEntity(request);
        user.setUserId(null);
        user.setUserType(STANDARD_USER_TYPE);
        user.setStatus(ACTIVE_STATUS);
        user.setPassword(null);
        auditAdapter.insert(user, auditContext);
        userRepository.saveAndFlush(user);
        if (user.getUserId() == null || user.getUserId() <= 0) {
            throw new AuditContextException("Registered user ID is required for terms acceptance");
        }
        termsAcceptanceService.acceptCurrent(user.getUserId(), request.getLegalAcceptance().contentHash(),
                TermsAcceptanceService.STANDARD_REGISTRATION,
                AuditContext.registrationTerms(auditContext.host()));
        return new StandardUserRegistrationResponse(true);
    }

    public PagedResponse<UserDTO> findAll(UserSearchCriteria criteria) {
        return PagedResponse.from(userRepository
                .findAll(UserSpecifications.matching(criteria), criteria.toPageable())
                .map(userMapper::toDto));
    }

    public byte[] exportCsv(UserSearchCriteria criteria) {
        return userCsvExporter.export(userRepository
                .findAll(UserSpecifications.matching(criteria), criteria.toSort())
                .stream()
                .map(userMapper::toDto)
                .toList());
    }

    public UserDTO findById(Long userId) {
        return userMapper.toDto(getUser(userId));
    }

    public UserDTO findByDoi(String doi) {
        return userMapper.toDto(userRepository.findByDoi(doi)
                .orElseThrow(() -> new UserNotFoundException(doi)));
    }

    public UserDTO update(Long userId, UserDTO userDTO, AuditContext auditContext) {
        requireOrigin(auditContext, AuditOrigin.ADMIN);
        User user = getUser(userId);
        String userType = userDTO.getUserType() != null && !userDTO.getUserType().isBlank()
                ? userDTO.getUserType() : user.getUserType();
        boolean changed = !Objects.equals(user.getFirstName(), userDTO.getFirstName())
                || !Objects.equals(user.getPaternalLastName(), userDTO.getPaternalLastName())
                || !Objects.equals(user.getMaternalLastName(), userDTO.getMaternalLastName())
                || !Objects.equals(user.getBirthDate(), userDTO.getBirthDate())
                || !Objects.equals(user.getGender(), userDTO.getGender())
                || !Objects.equals(user.getEmail(), userDTO.getEmail())
                || !Objects.equals(user.getMobilePhone(), userDTO.getMobilePhone())
                || !Objects.equals(user.getUserType(), userType)
                || !Objects.equals(user.getProfession(), userDTO.getProfession());
        user.setFirstName(userDTO.getFirstName());
        user.setPaternalLastName(userDTO.getPaternalLastName());
        user.setMaternalLastName(userDTO.getMaternalLastName());
        user.setBirthDate(userDTO.getBirthDate());
        user.setGender(userDTO.getGender());
        user.setEmail(userDTO.getEmail());
        user.setMobilePhone(userDTO.getMobilePhone());
        if (userDTO.getUserType() != null && !userDTO.getUserType().isBlank()) {
            user.setUserType(userDTO.getUserType());
        }
        user.setProfession(userDTO.getProfession());
        if (changed) {
            auditAdapter.update(user, auditContext);
        }
        return userMapper.toDto(userRepository.save(user));
    }

    public UserDTO updateAll(Long userId, UserDTO userDTO, AuditContext auditContext) {
        requireOrigin(auditContext, AuditOrigin.ADMIN);
        User user = getUser(userId);
        if (userRepository.existsByDoiAndUserIdNot(userDTO.getDoi(), userId)) {
            throw new InvalidUserDataException("A user with DOI " + userDTO.getDoi() + " already exists");
        }
        String userType = resolveUserType(userDTO);
        String password = resolvePassword(userDTO);
        String status = userDTO.getStatus() != null && !userDTO.getStatus().isBlank()
                ? userDTO.getStatus() : user.getStatus();
        boolean changed = !Objects.equals(user.getFirstName(), userDTO.getFirstName())
                || !Objects.equals(user.getPaternalLastName(), userDTO.getPaternalLastName())
                || !Objects.equals(user.getMaternalLastName(), userDTO.getMaternalLastName())
                || !Objects.equals(user.getDoi(), userDTO.getDoi())
                || !Objects.equals(user.getDoiType(), userDTO.getDoiType())
                || !Objects.equals(user.getBirthDate(), userDTO.getBirthDate())
                || !Objects.equals(user.getGender(), userDTO.getGender())
                || !Objects.equals(user.getEmail(), userDTO.getEmail())
                || !Objects.equals(user.getMobilePhone(), userDTO.getMobilePhone())
                || !Objects.equals(user.getUserType(), userType)
                || !Objects.equals(user.getProfession(), userDTO.getProfession())
                || !Objects.equals(user.getStatus(), status)
                || !Objects.equals(user.getPassword(), password);
        user.setFirstName(userDTO.getFirstName());
        user.setPaternalLastName(userDTO.getPaternalLastName());
        user.setMaternalLastName(userDTO.getMaternalLastName());
        user.setDoi(userDTO.getDoi());
        user.setDoiType(userDTO.getDoiType());
        user.setBirthDate(userDTO.getBirthDate());
        user.setGender(userDTO.getGender());
        user.setEmail(userDTO.getEmail());
        user.setMobilePhone(userDTO.getMobilePhone());
        user.setUserType(userType);
        user.setProfession(userDTO.getProfession());
        if (userDTO.getStatus() != null && !userDTO.getStatus().isBlank()) {
            user.setStatus(userDTO.getStatus());
        }
        user.setPassword(password);
        if (changed) {
            auditAdapter.update(user, auditContext);
        }
        return userMapper.toDto(userRepository.save(user));
    }

    public void delete(Long userId, AuditContext auditContext) {
        requireOrigin(auditContext, AuditOrigin.ADMIN);
        User user = getUser(userId);
        if (standardSessionRepository.existsByUserUserId(userId)
                || termsAcceptanceRepository.existsByUserId(userId)) {
            if (!"I".equals(user.getStatus())) {
                auditAdapter.update(user, auditContext);
            }
            user.setStatus("I");
            userRepository.save(user);
        } else {
            userRepository.delete(user);
        }
    }

    private static void requireOrigin(AuditContext context, AuditOrigin expected) {
        if (context == null || context.origin() != expected) {
            throw new AuditContextException("Audit context does not match user operation");
        }
    }

    private void validateUniqueDoi(String doi) {
        if (userRepository.existsByDoi(doi)) {
            throw new InvalidUserDataException("A user with DOI " + doi + " already exists");
        }
    }

    private String resolvePassword(UserDTO userDTO) {
        boolean isAdmin = ADMIN_USER_TYPE.equalsIgnoreCase(resolveUserType(userDTO));
        boolean hasPassword = userDTO.getPassword() != null && !userDTO.getPassword().isBlank();

        if (isAdmin && !hasPassword) {
            throw new InvalidUserDataException("Password is required for admin users");
        }
        if (!isAdmin && hasPassword) {
            throw new InvalidUserDataException("Standard users cannot have a password");
        }

        return hasPassword ? passwordEncoder.encode(userDTO.getPassword()) : null;
    }

    private String resolveUserType(UserDTO userDTO) {
        boolean hasUserType = userDTO.getUserType() != null && !userDTO.getUserType().isBlank();
        boolean hasPassword = userDTO.getPassword() != null && !userDTO.getPassword().isBlank();

        if (hasUserType) {
            return userDTO.getUserType();
        }
        if (hasPassword) {
            throw new InvalidUserDataException("userType is required");
        }

        return STANDARD_USER_TYPE;
    }

    private User getUser(Long userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new UserNotFoundException(userId));
    }
}
