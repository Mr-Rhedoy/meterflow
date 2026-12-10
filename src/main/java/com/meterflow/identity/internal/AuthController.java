package com.meterflow.identity.internal;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class AuthController {

    private final AccountService accounts;
    private final com.meterflow.catalogue.PlanCatalogue catalogue;
    private final boolean demo;
    private final boolean securityEnabled;

    AuthController(AccountService accounts, com.meterflow.catalogue.PlanCatalogue catalogue, Environment env,
                   @Value("${meterflow.security.enabled:true}") boolean securityEnabled) {
        this.accounts = accounts;
        this.catalogue = catalogue;
        this.demo = env.acceptsProfiles(Profiles.of("demo"));
        this.securityEnabled = securityEnabled;
    }

    /** Who is signed in (the pages use this to show the user and pick console vs portal). */
    @GetMapping("/me")
    Map<String, Object> me(Authentication auth) {
        var m = new LinkedHashMap<String, Object>();
        MeterflowUser u = AccessRules.user(auth);
        if (u == null) {   // only reachable with security switched off
            m.put("username", "anonymous");
            m.put("role", "ADMIN");
            m.put("securityEnabled", securityEnabled);
            return m;
        }
        m.put("username", u.getUsername());
        m.put("displayName", u.displayName() == null ? u.getUsername() : u.displayName());
        m.put("role", u.role());
        m.put("customerId", u.customerId());
        m.put("securityEnabled", securityEnabled);
        return m;
    }

    /** Public: what the login and sign-up pages need to show. */
    @GetMapping("/auth/info")
    Map<String, Object> info() {
        var m = new LinkedHashMap<String, Object>();
        m.put("signUp", true);
        m.put("demoAccounts", demo ? List.of(
                Map.of("username", "admin", "password", "admin123", "role", "ADMIN", "lands", "operator console"),
                Map.of("username", "acme", "password", "acme123", "role", "CUSTOMER", "lands", "Acme's portal"),
                Map.of("username", "globex", "password", "globex123", "role", "CUSTOMER", "lands", "Globex's portal"))
                : List.of());
        return m;
    }

    @GetMapping("/auth/plans")
    List<Map<String, Object>> plans() {
        return catalogue.latestVersions().stream().map(p -> Map.<String, Object>of("code", p.planCode(), "name", p.planName(),
                "currency", p.currency(), "trialDays", p.trialDays())).toList();
    }

    @PostMapping("/auth/signup")
    ResponseEntity<Map<String, Object>> signUp(@RequestBody AccountService.SignUp r) {
        return ResponseEntity.status(HttpStatus.CREATED).body(accounts.signUp(r));
    }

    // ------------------------------------------------------------------ admin: user management

    @GetMapping("/users")
    List<Map<String, Object>> users() {
        return accounts.list();
    }

    @PostMapping("/users")
    ResponseEntity<Map<String, Object>> create(@RequestBody AccountService.NewUser r) {
        return ResponseEntity.status(HttpStatus.CREATED).body(accounts.create(r));
    }

    @PutMapping("/users/{username}/enabled")
    Map<String, Object> enabled(@PathVariable String username, @RequestParam boolean value, Authentication auth) {
        accounts.setEnabled(username, value, auth == null ? null : auth.getName());
        return Map.of("username", username, "enabled", value);
    }

    record PasswordChange(String password) {
    }

    @PutMapping("/users/{username}/password")
    Map<String, Object> password(@PathVariable String username, @RequestBody PasswordChange r) {
        accounts.setPassword(username, r.password());
        return Map.of("username", username, "changed", true);
    }
}
