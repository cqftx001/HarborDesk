package io.harbordesk.auth.service;

import io.harbordesk.auth.domain.AuthAccount;
import io.harbordesk.auth.repository.AuthAccountRepository;
import io.harbordesk.common.web.ApiErrors;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Read-only account lookups for the business modules (owner names, handoff targets). */
@Service
public class AccountDirectory {

  private final AuthAccountRepository accounts;

  public AccountDirectory(AuthAccountRepository accounts) {
    this.accounts = accounts;
  }

  public AuthAccount get(UUID accountId) {
    return accounts.findById(accountId).orElseThrow(ApiErrors::notFound);
  }

  public String usernameOf(UUID accountId) {
    return get(accountId).getUsername();
  }

  /** Fails with 404 unless the username belongs to an enabled account. */
  public void requireActive(String username) {
    accounts
      .findByUsername(username)
      .filter(AuthAccount::isEnabled)
      .orElseThrow(ApiErrors::notFound);
  }
}
