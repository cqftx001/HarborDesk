package io.harbordesk.desk;

import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Creates the operator and manager accounts on startup if they are missing. Demo mode uses a
 * shared demo password; live mode requires real passwords and a JWT secret.
 */
@Configuration
public class DemoAccountInitializer {

  @Bean
  public ApplicationRunner provisionAccounts(
    JdbcTemplate db,
    PasswordEncoder passwords,
    TransactionTemplate tx,
    @Value("${desk.demo}") boolean demo,
    @Value("${OP_PASSWORD:}") String op,
    @Value("${MANAGER_PASSWORD:}") String manager,
    @Value("${JWT_SECRET:}") String secret
  ) {
    return args -> {
      if (
        !demo && (secret.isBlank() || op.isBlank() || manager.isBlank())
      ) throw new IllegalStateException(
        "Set JWT_SECRET, OP_PASSWORD and MANAGER_PASSWORD in live mode"
      );
      tx.executeWithoutResult(s -> {
        create(
          db,
          passwords,
          "operator",
          "USER",
          op.isBlank() ? "HarborDemo123" : op
        );
        if (demo) create(
          db,
          passwords,
          "operator2",
          "USER",
          op.isBlank() ? "HarborDemo123" : op
        );
        create(
          db,
          passwords,
          "manager",
          "MANAGER",
          manager.isBlank() ? "HarborDemo123" : manager
        );
      });
    };
  }

  private void create(
    JdbcTemplate db,
    PasswordEncoder encoder,
    String name,
    String role,
    String password
  ) {
    if (
      db.queryForObject(
        "select count(*) from auth.accounts where username=?",
        Integer.class,
        name
      ) > 0
    ) return;
    UUID id = UUID.randomUUID();
    db.update(
      "insert into auth.accounts(id,username,email,enabled,email_verified_at,created_at,updated_at) values(?,?,?,true,current_timestamp,current_timestamp,current_timestamp)",
      id,
      name,
      name + "@demo.invalid"
    );
    db.update(
      "insert into auth.password_credentials(account_id,password_hash,password_changed_at) values(?,?,current_timestamp)",
      id,
      encoder.encode(password)
    );
    db.update(
      "insert into auth.account_roles(account_id,role_id,assigned_at) select ?,id,current_timestamp from auth.roles where code=?",
      id,
      role
    );
  }
}
