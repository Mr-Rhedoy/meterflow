package com.meterflow.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.meterflow.shared.CurrencyCode;
import com.meterflow.support.IntegrationTest;
import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.TestPropertySource;

/** Login, roles and ownership: a customer login only reaches its own customer's data. */
@TestPropertySource(properties = "meterflow.security.enabled=true")
class SecurityIT extends IntegrationTest {

    @LocalServerPort int port;
    final HttpClient anon = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();

    @BeforeEach
    void setUp() {
        jdbc.update("delete from app_user where username <> 'admin'");
        standardMetrics();
        var p = plan("p", CurrencyCode.BDT, 0, """
                {"charges":[{"type":"flat_fee","name":"Platform fee","amount":"100"}]}""");
        customerOn("c1", p, day(3, 1), null);
        customerOn("c2", p, day(3, 1), null);
        clock.set(day(3, 10));
    }

    HttpResponse<String> send(HttpClient client, String method, String path, String body, String basic, String... headers) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (body != null) b.header("Content-Type", headers.length > 0 && headers[0].equals("form") ? "application/x-www-form-urlencoded" : "application/json");
        if (basic != null) b.header("Authorization", "Basic " + Base64.getEncoder().encodeToString(basic.getBytes(StandardCharsets.UTF_8)));
        for (int i = headers.length > 0 && headers[0].equals("form") ? 1 : 0; i + 1 < headers.length; i += 2) b.header(headers[i], headers[i + 1]);
        return client.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    int status(String method, String path, String basic) throws Exception {
        return send(anon, method, path, method.equals("GET") ? null : "{}", basic).statusCode();
    }

    @Test
    void anonymousUsersAreSentToTheLoginPageAndApiCallsGet401() throws Exception {
        var page = send(anon, "GET", "/", null, null);
        assertThat(page.statusCode()).isEqualTo(302);
        assertThat(page.headers().firstValue("Location").orElse("")).endsWith("/login.html");
        assertThat(status("GET", "/api/v1/customers", null)).isEqualTo(401);
        assertThat(status("GET", "/api/v1/customers", "admin:wrong")).isEqualTo(401);
        assertThat(status("GET", "/login.html", null)).isEqualTo(200);
        assertThat(status("GET", "/api/v1/auth/plans", null)).isEqualTo(200);
        assertThat(status("GET", "/actuator/health", null)).isEqualTo(200);
    }

    @Test
    void adminSeesEverythingCustomerOnlyItsOwnData() throws Exception {
        assertThat(status("GET", "/api/v1/customers", "admin:admin123")).isEqualTo(200);
        var created = send(anon, "POST", "/api/v1/users",
                "{\"username\":\"c1user\",\"password\":\"secret1\",\"role\":\"CUSTOMER\",\"customerId\":\"c1\"}", "admin:admin123");
        assertThat(created.statusCode()).isEqualTo(201);
        runBilling(day(4, 1));
        String inv1 = invoicesOf("c1").get(0).id().toString(), inv2 = invoicesOf("c2").get(0).id().toString();

        String c1 = "c1user:secret1";
        assertThat(send(anon, "GET", "/api/v1/me", null, c1).body()).contains("\"role\":\"CUSTOMER\"", "\"customerId\":\"c1\"");
        assertThat(status("GET", "/api/v1/customers/c1/live-spend", c1)).isEqualTo(200);
        assertThat(status("GET", "/api/v1/customers/c1/notifications", c1)).isEqualTo(200);
        assertThat(status("GET", "/api/v1/invoices?customerId=c1", c1)).isEqualTo(200);
        assertThat(status("GET", "/api/v1/invoices/" + inv1, c1)).isEqualTo(200);
        assertThat(status("GET", "/api/v1/invoices/" + inv1 + "/html", c1)).isEqualTo(200);
        // someone else's data and operator functions are refused
        assertThat(status("GET", "/api/v1/customers/c2/live-spend", c1)).isEqualTo(403);
        assertThat(status("GET", "/api/v1/invoices?customerId=c2", c1)).isEqualTo(403);
        assertThat(status("GET", "/api/v1/invoices", c1)).isEqualTo(403);
        assertThat(status("GET", "/api/v1/invoices/" + inv2, c1)).isEqualTo(403);
        assertThat(status("GET", "/api/v1/customers", c1)).isEqualTo(403);
        assertThat(status("POST", "/api/v1/billing-runs", c1)).isEqualTo(403);
        assertThat(status("GET", "/api/v1/users", c1)).isEqualTo(403);
        assertThat(status("POST", "/api/v1/clock/advance", c1)).isEqualTo(403);
        // disabled accounts cannot sign in
        assertThat(send(anon, "PUT", "/api/v1/users/c1user/enabled?value=false", "{}", "admin:admin123").statusCode()).isEqualTo(200);
        assertThat(status("GET", "/api/v1/me", c1)).isEqualTo(401);
    }

    @Test
    void signUpCreatesCustomerSubscriptionAndLoginAndNeedsTheCsrfToken() throws Exception {
        var cookies = new CookieManager();
        var browser = HttpClient.newBuilder().cookieHandler(cookies).followRedirects(HttpClient.Redirect.NEVER).build();
        String body = "{\"name\":\"New Co\",\"email\":\"new@example.com\",\"username\":\"newco\",\"password\":\"secret1\",\"planCode\":\"p\"}";
        assertThat(send(browser, "POST", "/api/v1/auth/signup", body, null).statusCode()).isEqualTo(403);   // no CSRF token

        send(browser, "GET", "/signup.html", null, null);                                                // sets XSRF-TOKEN cookie
        String token = cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals("XSRF-TOKEN"))
                .map(HttpCookie::getValue).findFirst().orElseThrow();
        var r = send(browser, "POST", "/api/v1/auth/signup", body, null, "X-XSRF-TOKEN", token);
        assertThat(r.statusCode()).isEqualTo(201);
        assertThat(subscriptions.forCustomer("newco")).hasSize(1);

        // form login lands a customer on the portal
        var login = send(browser, "POST", "/login", "username=newco&password=secret1&_csrf=" + token, null, "form");
        assertThat(login.statusCode()).isEqualTo(302);
        assertThat(login.headers().firstValue("Location").orElse("")).endsWith("/portal.html");
        assertThat(send(browser, "GET", "/api/v1/me", null, null).body()).contains("\"customerId\":\"newco\"");
        assertThat(send(browser, "GET", "/api/v1/customers/newco/live-spend", null, null).statusCode()).isEqualTo(200);
        assertThat(send(browser, "GET", "/api/v1/customers/c1/live-spend", null, null).statusCode()).isEqualTo(403);

        var dup = send(browser, "POST", "/api/v1/auth/signup", body.replace("newco", "c1"), null, "X-XSRF-TOKEN", token);
        assertThat(dup.statusCode()).isIn(403, 409);   // session token rotated after login, or username taken
    }
}
