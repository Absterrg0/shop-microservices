package com.example.shop.common.security;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * The caller identity carried in the access token issued by auth-service.
 */
public record AuthenticatedUser(Long id, String username, String email, Set<String> roles) {

    public static final String CLAIM_USER_ID = "uid";
    public static final String CLAIM_EMAIL = "email";
    public static final String CLAIM_ROLES = "roles";
    public static final String ROLE_ADMIN = "ADMIN";
    public static final String ROLE_USER = "USER";

    public static AuthenticatedUser from(Jwt jwt) {
        Object uid = jwt.getClaims().get(CLAIM_USER_ID);
        Long id = uid instanceof Number number ? number.longValue() : null;
        Collection<String> roles = jwt.getClaimAsStringList(CLAIM_ROLES);
        return new AuthenticatedUser(id, jwt.getSubject(), jwt.getClaimAsString(CLAIM_EMAIL),
                Set.copyOf(roles == null ? List.of() : roles));
    }

    public boolean isAdmin() {
        return roles.contains(ROLE_ADMIN);
    }
}
