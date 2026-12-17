package com.akanksha.ledger;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Starts one real PostgreSQL for the whole test run.
 *
 * Not H2: the concurrency tests depend on row locks and on
 * SELECT ... FOR UPDATE SKIP LOCKED, which H2 does not implement the same way.
 * A test that passes on a database the application does not run on proves
 * nothing about the real thing.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public abstract class PostgresTestBase {

    private static EmbeddedPostgres postgres;

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) throws IOException {
        if (postgres == null) {
            postgres = EmbeddedPostgres.builder().start();
        }
        registry.add("spring.datasource.url", () -> postgres.getJdbcUrl("postgres", "postgres"));
        registry.add("spring.datasource.username", () -> "postgres");
        registry.add("spring.datasource.password", () -> "postgres");
        registry.add("ledger.seed-demo-data", () -> "false");
        registry.add("ledger.settlement.failure-rate", () -> "0");
        registry.add("ledger.settlement.poll-interval-ms", () -> "3600000");
    }
}
