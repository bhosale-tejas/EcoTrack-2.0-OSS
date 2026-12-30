package org.ecotrack.identity;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.security.oauth2.server.authorization.client.*;
import org.springframework.transaction.support.TransactionTemplate;

class GrantFixture {

  static Grants create(RegisteredClient client) {
    var ds = new DriverManagerDataSource(
      "jdbc:h2:mem:" +
        UUID.randomUUID() +
        ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
      "sa",
      ""
    );
    var db = new JdbcTemplate(ds);
    db.execute("CREATE TABLE account(id BINARY(16) PRIMARY KEY)");
    new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
      new org.springframework.core.io.ClassPathResource(
        "db/migration/V6__shared_security.sql"
      )
    ).execute(ds);
    return new Grants(
      db,
      new InMemoryRegisteredClientRepository(client),
      new TransactionTemplate(new DataSourceTransactionManager(ds))
    );
  }
}
