package com.example.shop.auth.user;

import com.example.shop.common.security.AuthenticatedUser;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates the first administrator from ADMIN_USERNAME / ADMIN_EMAIL / ADMIN_PASSWORD when the
 * password is set and the account does not exist. The password never lives in source control.
 */
@Component
class AdminUserInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminUserInitializer.class);

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final String username;
    private final String email;
    private final String password;

    AdminUserInitializer(UserRepository users, PasswordEncoder passwordEncoder,
            @Value("${app.admin.username:admin}") String username,
            @Value("${app.admin.email:admin@shop.local}") String email,
            @Value("${app.admin.password:}") String password) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.username = username;
        this.email = email;
        this.password = password;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (password.isBlank()) {
            log.info("app.admin.password not set: skipping admin bootstrap");
            return;
        }
        if (users.existsByUsername(username)) {
            return;
        }
        users.save(new UserAccount(username, email, passwordEncoder.encode(password),
                Set.of(AuthenticatedUser.ROLE_USER, AuthenticatedUser.ROLE_ADMIN)));
        log.info("Created admin user '{}'", username);
    }
}
