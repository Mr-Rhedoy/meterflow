package com.meterflow.shared;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class DatabaseUrlTest {

    @Test
    void convertsRenderStyleUrlToJdbc() {
        var p = DatabaseUrlEnvironmentPostProcessor.toJdbc("postgresql://meter:s%40cret@dpg-abc-a:5432/meterflow");
        assertThat(p.get("spring.datasource.url")).isEqualTo("jdbc:postgresql://dpg-abc-a:5432/meterflow");
        assertThat(p.get("spring.datasource.username")).isEqualTo("meter");
        assertThat(p.get("spring.datasource.password")).isEqualTo("s@cret");
        assertThat(DatabaseUrlEnvironmentPostProcessor.toJdbc("postgres://u:p@h/db").get("spring.datasource.url"))
                .isEqualTo("jdbc:postgresql://h:5432/db");
    }
}
