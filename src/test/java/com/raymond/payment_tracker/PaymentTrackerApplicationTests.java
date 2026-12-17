package com.raymond.payment_tracker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.ZoneId;
import java.util.TimeZone;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;

import com.raymond.payment_tracker.config.IntegrationTest;
import org.testcontainers.postgresql.PostgreSQLContainer;

@IntegrationTest
class PaymentTrackerApplicationTests {

	@Autowired
	private DataSource dataSource;

	@Autowired
	private Flyway flyway;

	@Autowired
	private Environment environment;

	@Autowired
	private PostgreSQLContainer postgresContainer;

	@Test
	void applicationContextLoadsWithTestProfileAndPostgresContainer() {
		assertNotNull(dataSource);
		assertTrue(postgresContainer.isRunning());
		assertNotNull(flyway.info());
		assertEquals("true", environment.getProperty("spring.flyway.enabled"));
	}

	@Test
	void datasourceConnectsToTheIsolatedPostgres17Container() throws Exception {
		try (Connection connection = dataSource.getConnection()) {
			DatabaseMetaData metadata = connection.getMetaData();

			assertTrue(connection.isValid(2));
			assertEquals("PostgreSQL", metadata.getDatabaseProductName());
			assertEquals(postgresContainer.getJdbcUrl(), metadata.getURL());
			assertEquals("raymond_test", metadata.getUserName());
			assertFalse(metadata.getURL().contains("localhost:5433"));
			assertEquals("UTC", queryValue(connection, "SHOW TIME ZONE"));
		}
	}

	@Test
	void testJvmUsesUtcWhileBusinessAndAuditZonesRemainExplicit() {
		assertEquals("UTC", System.getProperty("user.timezone"));
		assertEquals("UTC", TimeZone.getDefault().getID());
		assertEquals(ZoneId.of("UTC"), ZoneId.systemDefault());
		assertEquals("Asia/Kolkata", environment.getProperty("app.time.business-zone"));
		assertEquals("UTC", environment.getProperty("app.time.audit-zone"));
	}

	private String queryValue(Connection connection, String sql) throws Exception {
		try (Statement statement = connection.createStatement();
				ResultSet resultSet = statement.executeQuery(sql)) {
			assertTrue(resultSet.next());
			return resultSet.getString(1);
		}
	}
}
