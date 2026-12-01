package com.example.shop.auth.api;

import com.example.shop.auth.api.AuthDtos.LoginRequest;
import com.example.shop.auth.api.AuthDtos.RegisterRequest;
import com.example.shop.auth.api.AuthDtos.TokenResponse;
import com.example.shop.auth.api.AuthDtos.UserResponse;
import com.example.shop.auth.token.TokenService.IssuedToken;
import com.example.shop.auth.user.UserRepository;
import com.example.shop.common.security.AuthenticatedUser;
import com.example.shop.common.web.ApiException;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final UserRepository users;

    public AuthController(AuthService authService, UserRepository users) {
        this.authService = authService;
        this.users = users;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    UserResponse register(@Valid @RequestBody RegisterRequest request) {
        return UserResponse.from(authService.register(request));
    }

    @PostMapping("/login")
    TokenResponse login(@Valid @RequestBody LoginRequest request) {
        IssuedToken token = authService.login(request);
        return new TokenResponse(token.value(), "Bearer", token.expiresInSeconds(), token.expiresAt());
    }

    @GetMapping("/me")
    @Transactional(readOnly = true)
    UserResponse me(@AuthenticationPrincipal Jwt jwt) {
        AuthenticatedUser caller = AuthenticatedUser.from(jwt);
        if (caller.id() == null) {
            throw ApiException.forbidden("Service tokens have no user profile.");
        }
        return users.findById(caller.id())
                .map(UserResponse::from)
                .orElseThrow(() -> ApiException.notFound("User no longer exists."));
    }

    @GetMapping("/users")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    List<UserResponse> listUsers() {
        return users.findAll().stream().map(UserResponse::from).toList();
    }
}
