package com.meterflow.identity.internal;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Two ways in: a session via the login page (browsers) and HTTP Basic (API clients, e.g. the
 * systems that send usage events). Browser requests are protected against CSRF with a cookie token
 * that the pages send back in the X-XSRF-TOKEN header.
 * {@code meterflow.security.enabled=false} switches it all off (used by most tests).
 */
@Configuration
@EnableWebSecurity
class SecurityConfig {

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    @ConditionalOnProperty(name = "meterflow.security.enabled", havingValue = "true", matchIfMissing = true)
    SecurityFilterChain secured(HttpSecurity http, AccessRules rules, AccountService accounts) throws Exception {
        http.authorizeHttpRequests(a -> a
                // public
                .requestMatchers("/login.html", "/signup.html", "/css/**", "/js/auth.js", "/favicon.ico", "/error").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/auth/**").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/auth/signup").permitAll()
                .requestMatchers("/actuator/health/**", "/actuator/health").permitAll()
                .requestMatchers(HttpMethod.POST, "/demo/webhooks").permitAll()   // demo receiver; checks the HMAC itself
                // any signed-in user
                .requestMatchers("/", "/index.html", "/portal.html", "/spend.html", "/js/**").authenticated()
                .requestMatchers("/api/v1/me").authenticated()
                .requestMatchers(HttpMethod.GET, "/api/v1/clock").authenticated()
                // customers: only their own data
                .requestMatchers(HttpMethod.GET, "/api/v1/customers/{id}", "/api/v1/customers/{id}/live-spend",
                        "/api/v1/customers/{id}/notifications", "/api/v1/customers/{id}/payments",
                        "/api/v1/customers/{id}/subscriptions").access(rules::ownCustomer)
                .requestMatchers(HttpMethod.PUT, "/api/v1/customers/{id}/budget", "/api/v1/customers/{id}/payment-method")
                .access(rules::ownCustomer)
                .requestMatchers(HttpMethod.GET, "/api/v1/invoices").access(rules::ownInvoiceList)
                .requestMatchers(HttpMethod.GET, "/api/v1/invoices/{id}", "/api/v1/invoices/{id}/html",
                        "/api/v1/invoices/{id}/render", "/api/v1/invoices/{id}/lines/{lineId}/trace").access(rules::ownInvoice)
                // everything else (console, admin API, Swagger, actuator) is for operators
                .anyRequest().hasRole("ADMIN"));

        http.formLogin(f -> f.loginPage("/login.html").loginProcessingUrl("/login")
                .successHandler(successHandler(accounts)).failureUrl("/login.html?error").permitAll());
        http.logout(l -> l.logoutUrl("/logout").logoutSuccessUrl("/login.html?logout").deleteCookies("JSESSIONID"));
        http.httpBasic(b -> b.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)));
        http.exceptionHandling(e -> e.authenticationEntryPoint(entryPoint()));
        http.sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED));
        http.csrf(c -> c.csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler())
                // API clients using HTTP Basic are not browsers; the demo webhook receiver is called server-to-server
                .ignoringRequestMatchers(r -> r.getHeader("Authorization") != null, r -> "/demo/webhooks".equals(r.getRequestURI())));
        http.addFilterAfter(new CsrfCookieFilter(), BasicAuthenticationFilter.class);
        return http.build();
    }

    @Bean
    @ConditionalOnProperty(name = "meterflow.security.enabled", havingValue = "false")
    SecurityFilterChain open(HttpSecurity http) throws Exception {
        http.authorizeHttpRequests(a -> a.anyRequest().permitAll()).csrf(c -> c.disable());
        return http.build();
    }

    /** API calls get 401 (no browser pop-up); pages redirect to the login page. */
    private static AuthenticationEntryPoint entryPoint() {
        var api = new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED);
        var page = new LoginUrlAuthenticationEntryPoint("/login.html");
        return (req, res, ex) -> {
            String uri = req.getRequestURI();
            if (uri.startsWith("/api/") || uri.startsWith("/actuator") || uri.startsWith("/v3/")) api.commence(req, res, ex);
            else page.commence(req, res, ex);
        };
    }

    /** Operators land on the console, customers on their portal. */
    private static AuthenticationSuccessHandler successHandler(AccountService accounts) {
        return (req, res, auth) -> {
            accounts.loggedIn(auth.getName());
            MeterflowUser u = AccessRules.user(auth);
            res.sendRedirect(u != null && u.isAdmin() ? "/" : "/portal.html");
        };
    }

    /** Makes sure the XSRF-TOKEN cookie is written on every response so pages can read it. */
    static final class CsrfCookieFilter extends OncePerRequestFilter {
        @Override
        protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
                throws ServletException, IOException {
            CsrfToken token = (CsrfToken) req.getAttribute(CsrfToken.class.getName());
            if (token != null) token.getToken();
            chain.doFilter(req, res);
        }
    }
}
