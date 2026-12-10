package com.meterflow.shared;

import java.net.URI;
import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Hosting platforms such as Render hand the app a {@code DATABASE_URL} like
 * {@code postgresql://user:pass@host:5432/db}. Spring needs a JDBC URL, so this turns it into
 * {@code spring.datasource.url / username / password}. Without DATABASE_URL nothing changes.
 */
public class DatabaseUrlEnvironmentPostProcessor implements EnvironmentPostProcessor {

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment env, SpringApplication app) {
        String raw = env.getProperty("DATABASE_URL");
        if (raw == null || raw.isBlank() || raw.startsWith("jdbc:")) return;
        Map<String, Object> props = new HashMap<>(toJdbc(raw));
        env.getPropertySources().addFirst(new MapPropertySource("databaseUrl", props));
    }

    static Map<String, String> toJdbc(String raw) {
        URI u = URI.create(raw.replaceFirst("^postgres(ql)?://", "http://"));
        Map<String, String> out = new HashMap<>();
        int port = u.getPort() == -1 ? 5432 : u.getPort();
        String query = u.getRawQuery() == null ? "" : "?" + u.getRawQuery();
        out.put("spring.datasource.url", "jdbc:postgresql://" + u.getHost() + ":" + port + u.getRawPath() + query);
        if (u.getRawUserInfo() != null) {
            String[] up = u.getRawUserInfo().split(":", 2);
            out.put("spring.datasource.username", java.net.URLDecoder.decode(up[0], java.nio.charset.StandardCharsets.UTF_8));
            if (up.length > 1) out.put("spring.datasource.password", java.net.URLDecoder.decode(up[1], java.nio.charset.StandardCharsets.UTF_8));
        }
        return out;
    }
}
