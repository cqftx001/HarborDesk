package io.harbordesk.desk;

import io.harbordesk.auth.domain.AuthAccount;
import io.harbordesk.auth.service.AccountDirectory;
import io.harbordesk.common.security.AuthenticatedAccount;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Who is signed in and which integrations are on, for the workbench header. */
@RestController
public class DeskController {

  public record DeskProfile(
    String user,
    String email,
    boolean manager,
    boolean smtp,
    boolean ai
  ) {}

  private final AccountDirectory accounts;
  private final boolean smtpEnabled;
  private final boolean aiEnabled;

  public DeskController(
    AccountDirectory accounts,
    @Value("${desk.smtp}") boolean smtpEnabled,
    @Value("${desk.ai}") boolean aiEnabled
  ) {
    this.accounts = accounts;
    this.smtpEnabled = smtpEnabled;
    this.aiEnabled = aiEnabled;
  }

  @GetMapping("/api/desk")
  public DeskProfile me(@AuthenticationPrincipal AuthenticatedAccount user) {
    AuthAccount account = accounts.get(user.accountId());
    return new DeskProfile(
      account.getUsername(),
      Objects.toString(account.getEmail(), ""),
      user.roles().contains("MANAGER"),
      smtpEnabled,
      aiEnabled
    );
  }
}
