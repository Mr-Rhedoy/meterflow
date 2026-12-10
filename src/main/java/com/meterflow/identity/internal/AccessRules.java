package com.meterflow.identity.internal;

import com.meterflow.invoicing.InvoiceApi;
import com.meterflow.shared.ApiException;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.stereotype.Component;

/**
 * Ownership rules: an admin may see everything; a customer login only its own customer record,
 * live spend, budget, payment method, payments, notifications and invoices.
 */
@Component
class AccessRules {

    private final InvoiceApi invoices;

    AccessRules(InvoiceApi invoices) {
        this.invoices = invoices;
    }

    AuthorizationDecision ownCustomer(Supplier<? extends Authentication> auth, RequestAuthorizationContext ctx) {
        return decide(auth.get(), ctx.getVariables().get("id"));
    }

    /** GET /invoices: customers must filter on their own customerId. */
    AuthorizationDecision ownInvoiceList(Supplier<? extends Authentication> auth, RequestAuthorizationContext ctx) {
        return decide(auth.get(), ctx.getRequest().getParameter("customerId"));
    }

    AuthorizationDecision ownInvoice(Supplier<? extends Authentication> auth, RequestAuthorizationContext ctx) {
        Authentication a = auth.get();
        MeterflowUser u = user(a);
        if (u == null) return new AuthorizationDecision(false);
        if (u.isAdmin()) return new AuthorizationDecision(true);
        try {
            String owner = invoices.get(UUID.fromString(ctx.getVariables().get("id"))).customerId();
            return new AuthorizationDecision(owner.equals(u.customerId()));
        } catch (IllegalArgumentException | ApiException e) {
            return new AuthorizationDecision(false);
        }
    }

    private static AuthorizationDecision decide(Authentication a, String customerId) {
        MeterflowUser u = user(a);
        if (u == null) return new AuthorizationDecision(false);
        return new AuthorizationDecision(u.isAdmin() || (customerId != null && customerId.equals(u.customerId())));
    }

    static MeterflowUser user(Authentication a) {
        return a != null && a.isAuthenticated() && a.getPrincipal() instanceof MeterflowUser u ? u : null;
    }
}
