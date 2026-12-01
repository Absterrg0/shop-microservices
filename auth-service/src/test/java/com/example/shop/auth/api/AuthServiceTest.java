package com.example.shop.auth.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.shop.auth.api.AuthDtos.LoginRequest;
import com.example.shop.auth.api.AuthDtos.RegisterRequest;
import com.example.shop.auth.token.TokenService;
import com.example.shop.auth.user.UserAccount;
import com.example.shop.auth.user.UserRepository;
import com.example.shop.common.web.ApiException;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;

class AuthServiceTest {

    private final UserRepository users = mock(UserRepository.class);
    private final TokenService tokenService = mock(TokenService.class);
    private final PasswordEncoder encoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();
    private final AuthService authService = new AuthService(users, encoder, tokenService);

    @Test
    void registerRejectsTakenUsername() {
        when(users.existsByUsername("alice")).thenReturn(true);

        assertThatThrownBy(() -> authService.register(new RegisterRequest("alice", "a@example.com", "password123")))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT));
        verify(users, never()).saveAndFlush(any());
    }

    @Test
    void registerStoresHashedPasswordAndUserRole() {
        when(users.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));

        UserAccount created = authService.register(new RegisterRequest("bob", "Bob@Example.com", "password123"));

        assertThat(created.getEmail()).isEqualTo("bob@example.com");
        assertThat(created.getRoles()).containsExactly("USER");
        assertThat(created.getPasswordHash()).startsWith("{bcrypt}");
        assertThat(encoder.matches("password123", created.getPasswordHash())).isTrue();
    }

    @Test
    void loginWithWrongPasswordIsUnauthorized() {
        UserAccount user = new UserAccount("carol", "c@example.com", encoder.encode("right-password"), Set.of("USER"));
        when(users.findByUsername("carol")).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> authService.login(new LoginRequest("carol", "wrong-password")))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED));
        verify(tokenService, never()).issue(any());
    }

    @Test
    void loginForUnknownUserGivesSameError() {
        when(users.findByUsername("nobody")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authService.login(new LoginRequest("nobody", "whatever")))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
                    assertThat(e.getMessage()).isEqualTo("Invalid username or password.");
                });
    }

    @Test
    void loginWithRightPasswordIssuesToken() {
        UserAccount user = new UserAccount("dave", "d@example.com", encoder.encode("right-password"), Set.of("USER"));
        when(users.findByUsername("dave")).thenReturn(Optional.of(user));
        TokenService.IssuedToken token = new TokenService.IssuedToken("jwt", 3600, Instant.now());
        when(tokenService.issue(user)).thenReturn(token);

        assertThat(authService.login(new LoginRequest("dave", "right-password"))).isEqualTo(token);
    }
}
