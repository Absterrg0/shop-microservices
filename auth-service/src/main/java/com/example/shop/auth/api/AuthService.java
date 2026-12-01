package com.example.shop.auth.api;

import com.example.shop.auth.api.AuthDtos.LoginRequest;
import com.example.shop.auth.api.AuthDtos.RegisterRequest;
import com.example.shop.auth.token.TokenService;
import com.example.shop.auth.token.TokenService.IssuedToken;
import com.example.shop.auth.user.UserAccount;
import com.example.shop.auth.user.UserRepository;
import com.example.shop.common.security.AuthenticatedUser;
import com.example.shop.common.web.ApiException;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final TokenService tokenService;
    /** Compared against when the user does not exist, so both failure paths take the same time. */
    private final String dummyHash;

    public AuthService(UserRepository users, PasswordEncoder passwordEncoder, TokenService tokenService) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.tokenService = tokenService;
        this.dummyHash = passwordEncoder.encode("timing-equaliser-password");
    }

    @Transactional
    public UserAccount register(RegisterRequest request) {
        String username = request.username().trim();
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        if (users.existsByUsername(username)) {
            throw ApiException.conflict("Username '" + username + "' is already taken.");
        }
        if (users.existsByEmail(email)) {
            throw ApiException.conflict("An account with this email already exists.");
        }
        try {
            return users.saveAndFlush(new UserAccount(username, email, passwordEncoder.encode(request.password()),
                    Set.of(AuthenticatedUser.ROLE_USER)));
        } catch (DataIntegrityViolationException e) {
            // Lost a race with a concurrent registration for the same username or email.
            throw ApiException.conflict("Username or email is already registered.");
        }
    }

    @Transactional(readOnly = true)
    public IssuedToken login(LoginRequest request) {
        Optional<UserAccount> user = users.findByUsername(request.username().trim());
        String hash = user.map(UserAccount::getPasswordHash).orElse(dummyHash);
        boolean passwordMatches = passwordEncoder.matches(request.password(), hash);
        if (user.isEmpty() || !passwordMatches || !user.get().isEnabled()) {
            throw ApiException.unauthorized("Invalid username or password.");
        }
        return tokenService.issue(user.get());
    }
}
