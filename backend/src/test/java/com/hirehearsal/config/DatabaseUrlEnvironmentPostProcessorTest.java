package com.hirehearsal.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.mock.env.MockEnvironment;

class DatabaseUrlEnvironmentPostProcessorTest {

    @Test
    void translatesAManagedPostgresUrl() {
        assertThat(DatabaseUrlEnvironmentPostProcessor.translate(
                "postgresql://hirehearsal:p%40ss%3Aword@dpg-abc123-a.oregon-postgres.render.com/hirehearsal?sslmode=require"))
                .containsExactly(
                        Map.entry("spring.datasource.url",
                                "jdbc:postgresql://dpg-abc123-a.oregon-postgres.render.com:5432/hirehearsal?sslmode=require"),
                        Map.entry("spring.datasource.username", "hirehearsal"),
                        Map.entry("spring.datasource.password", "p@ss:word"));
    }

    @Test
    void keepsAnExplicitPortAndTheShortSchemeWorksToo() {
        assertThat(DatabaseUrlEnvironmentPostProcessor.translate("postgres://u:p@db:6543/app"))
                .containsEntry("spring.datasource.url", "jdbc:postgresql://db:6543/app");
    }

    @Test
    void leavesJdbcUrlsAndMissingValuesAlone() {
        assertThat(DatabaseUrlEnvironmentPostProcessor.translate("jdbc:postgresql://db:5432/app")).isEmpty();
        assertThat(DatabaseUrlEnvironmentPostProcessor.translate(null)).isEmpty();
    }

    @Test
    void overridesTheDatasourceInTheEnvironment() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("DATABASE_URL", "postgresql://u:p@db/app")
                .withProperty("spring.datasource.url", "jdbc:h2:mem:x");
        new DatabaseUrlEnvironmentPostProcessor().postProcessEnvironment(environment, new SpringApplication());
        assertThat(environment.getProperty("spring.datasource.url")).isEqualTo("jdbc:postgresql://db:5432/app");
        assertThat(environment.getProperty("spring.datasource.password")).isEqualTo("p");
    }
}
