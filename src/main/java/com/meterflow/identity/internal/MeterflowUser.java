package com.meterflow.identity.internal;

import java.util.List;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;

/** Signed-in principal; customers carry the one customer id they may see. */
class MeterflowUser extends User {

    private final Role role;
    private final String customerId;
    private final String displayName;

    MeterflowUser(UserStore.Account a) {
        super(a.username(), a.passwordHash(), a.enabled(), true, true, true,
                List.of(new SimpleGrantedAuthority("ROLE_" + a.role().name())));
        this.role = a.role();
        this.customerId = a.customerId();
        this.displayName = a.displayName();
    }

    Role role() {
        return role;
    }

    String customerId() {
        return customerId;
    }

    String displayName() {
        return displayName;
    }

    boolean isAdmin() {
        return role == Role.ADMIN;
    }
}
