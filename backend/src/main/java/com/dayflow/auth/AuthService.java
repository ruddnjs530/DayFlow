package com.dayflow.auth;

import java.util.Locale;

import com.dayflow.user.User;
import com.dayflow.user.UserPreference;
import com.dayflow.user.UserPreferenceRepository;
import com.dayflow.user.UserRepository;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService implements UserDetailsService {

    private static final String EMAIL_CONSTRAINT = "uk_users_email";

    private final UserRepository users;
    private final UserPreferenceRepository preferences;
    private final PasswordEncoder passwordEncoder;

    public AuthService(UserRepository users, UserPreferenceRepository preferences, PasswordEncoder passwordEncoder) {
        this.users = users;
        this.preferences = preferences;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional
    public SignupResult signup(String email, String password, String displayName) {
        if (users.findByEmail(email).isPresent()) {
            throw new DuplicateEmailException();
        }

        User user = new User(email, passwordEncoder.encode(password), displayName);
        try {
            users.saveAndFlush(user);
        } catch (DataIntegrityViolationException exception) {
            if (exception.getCause() instanceof ConstraintViolationException violation) {
                String constraint = violation.getConstraintName();
                if (constraint != null && (constraint.equals(EMAIL_CONSTRAINT)
                        || constraint.endsWith("." + EMAIL_CONSTRAINT))) {
                    throw new DuplicateEmailException();
                }
            }
            throw exception;
        }

        preferences.save(new UserPreference(user));
        return new SignupResult(user.getId(), user.getEmail(), user.getDisplayName());
    }

    @Override
    @Transactional(readOnly = true)
    public DayFlowUserDetails loadUserByUsername(String email) {
        return users.findByEmail(email)
                .map(DayFlowUserDetails::new)
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));
    }

    static String normalizeEmail(String email) {
        return email == null ? null : email.strip().toLowerCase(Locale.ROOT);
    }

    public record SignupResult(long id, String email, String displayName) {
    }
}
