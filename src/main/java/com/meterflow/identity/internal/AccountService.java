package com.meterflow.identity.internal;

import com.meterflow.catalogue.PlanCatalogue;
import com.meterflow.shared.ApiException;
import com.meterflow.subscriptions.CustomerService;
import com.meterflow.subscriptions.SubscriptionService;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Accounts, sign-up and the UserDetailsService used by form login and HTTP Basic. */
@Service
class AccountService implements UserDetailsService {

    static final Pattern USERNAME = Pattern.compile("[a-z0-9][a-z0-9_-]{2,31}");

    private final UserStore users;
    private final PasswordEncoder encoder;
    private final CustomerService customers;
    private final SubscriptionService subscriptions;
    private final PlanCatalogue catalogue;
    private final Clock clock;

    AccountService(UserStore users, PasswordEncoder encoder, CustomerService customers, SubscriptionService subscriptions,
                   PlanCatalogue catalogue, Clock clock) {
        this.users = users;
        this.encoder = encoder;
        this.customers = customers;
        this.subscriptions = subscriptions;
        this.catalogue = catalogue;
        this.clock = clock;
    }

    @Override
    public UserDetails loadUserByUsername(String username) {
        return users.find(username == null ? "" : username.trim().toLowerCase())
                .map(MeterflowUser::new)
                .orElseThrow(() -> new UsernameNotFoundException(username));
    }

    record SignUp(String name, String email, String username, String password, String planCode) {
    }

    /** Self-service sign-up: creates the customer, subscribes it to the chosen plan and creates its login. */
    @Transactional
    public Map<String, Object> signUp(SignUp r) {
        String username = r.username() == null ? "" : r.username().trim().toLowerCase();
        checkUsername(username);
        checkPassword(r.password());
        if (r.name() == null || r.name().isBlank()) throw ApiException.badRequest("name is required");
        if (r.email() == null || !r.email().contains("@")) throw ApiException.badRequest("a valid e-mail is required");
        if (r.planCode() == null || r.planCode().isBlank()) throw ApiException.badRequest("choose a plan");
        if (users.find(username).isPresent() || customerExists(username)) throw ApiException.conflict("username already taken");
        var plan = catalogue.latest(r.planCode());
        customers.create(username, r.name().trim(), r.email().trim(), null);
        var sub = subscriptions.create(username, plan.id(), clock.instant(), true);
        users.insert(username, encoder.encode(r.password()), Role.CUSTOMER, username, r.name().trim());
        return Map.of("username", username, "customerId", username, "subscriptionStatus", sub.status(),
                "plan", plan.planName() + " v" + plan.version());
    }

    record NewUser(String username, String password, Role role, String customerId, String displayName) {
    }

    @Transactional
    public Map<String, Object> create(NewUser r) {
        String username = r.username() == null ? "" : r.username().trim().toLowerCase();
        checkUsername(username);
        checkPassword(r.password());
        if (r.role() == null) throw ApiException.badRequest("role is required");
        if (users.find(username).isPresent()) throw ApiException.conflict("username already taken");
        String customerId = null;
        if (r.role() == Role.CUSTOMER) {
            if (r.customerId() == null || r.customerId().isBlank()) throw ApiException.badRequest("customerId is required for a customer login");
            customerId = customers.get(r.customerId().trim()).id(); // 404 if unknown
        }
        users.insert(username, encoder.encode(r.password()), r.role(), customerId, r.displayName());
        return view(users.find(username).orElseThrow());
    }

    public List<Map<String, Object>> list() {
        return users.all().stream().map(AccountService::view).toList();
    }

    public void setEnabled(String username, boolean enabled, String actingUser) {
        users.find(username).orElseThrow(() -> ApiException.notFound("user " + username));
        if (!enabled && username.equals(actingUser)) throw ApiException.badRequest("you cannot disable your own account");
        users.setEnabled(username, enabled);
    }

    public void setPassword(String username, String password) {
        users.find(username).orElseThrow(() -> ApiException.notFound("user " + username));
        checkPassword(password);
        users.setPassword(username, encoder.encode(password));
    }

    void ensure(String username, String password, Role role, String customerId, String displayName) {
        if (users.find(username).isEmpty()) users.insert(username, encoder.encode(password), role, customerId, displayName);
    }

    boolean anyAdmin() {
        return users.anyAdmin();
    }

    void loggedIn(String username) {
        users.touchLogin(username, clock.instant());
    }

    private boolean customerExists(String id) {
        return users.customerExists(id);   // plain lookup: a 404 inside this transaction would mark it rollback-only
    }

    private static void checkUsername(String u) {
        if (!USERNAME.matcher(u).matches()) {
            throw ApiException.badRequest("username: 3-32 characters, lower-case letters, digits, '-' or '_'");
        }
    }

    private static void checkPassword(String p) {
        if (p == null || p.length() < 6) throw ApiException.badRequest("password must have at least 6 characters");
    }

    static Map<String, Object> view(UserStore.Account a) {
        var m = new java.util.LinkedHashMap<String, Object>();
        m.put("username", a.username());
        m.put("role", a.role());
        m.put("customerId", a.customerId());
        m.put("displayName", a.displayName());
        m.put("enabled", a.enabled());
        m.put("createdAt", a.createdAt());
        m.put("lastLoginAt", a.lastLoginAt());
        return m;
    }
}
