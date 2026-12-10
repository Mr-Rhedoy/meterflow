package com.meterflow.identity.internal;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Creates the first operator account when none exists (password from
 * {@code meterflow.security.admin-password}; change it after first login). In the demo profile it also
 * creates logins for the demo customers acme and globex.
 */
@Component
class AccountSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AccountSeeder.class);
    private final AccountService accounts;
    private final Environment env;
    private final String adminPassword;

    AccountSeeder(AccountService accounts, Environment env,
                  @Value("${meterflow.security.admin-password:admin123}") String adminPassword) {
        this.accounts = accounts;
        this.env = env;
        this.adminPassword = adminPassword;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!accounts.anyAdmin()) {
            accounts.ensure("admin", adminPassword, Role.ADMIN, null, "Billing operator");
            log.info("Created operator account 'admin' - change its password");
        }
        if (env.acceptsProfiles(Profiles.of("demo"))) {
            accounts.ensure("acme", "acme123", Role.CUSTOMER, "acme", "Acme Ltd (Dhaka)");
            accounts.ensure("globex", "globex123", Role.CUSTOMER, "globex", "Globex Inc");
        }
    }
}
