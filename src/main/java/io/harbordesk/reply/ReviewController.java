package io.harbordesk.reply;

import io.harbordesk.auth.service.AccountDirectory;
import io.harbordesk.common.security.AuthenticatedAccount;
import java.util.List;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/reviews")
public class ReviewController {

  private final ReviewService reviews;
  private final AccountDirectory accounts;

  public ReviewController(ReviewService reviews, AccountDirectory accounts) {
    this.reviews = reviews;
    this.accounts = accounts;
  }

  @GetMapping
  public List<SuggestionRepository.ReviewRow> mine(
    @AuthenticationPrincipal AuthenticatedAccount user
  ) {
    return reviews.open(accounts.usernameOf(user.accountId()));
  }

  @PostMapping("/{id}/accept")
  public Map<String, String> accept(@PathVariable String id) {
    return Map.of("result", reviews.accept(id));
  }

  @PostMapping("/{id}/dismiss")
  public void dismiss(@PathVariable String id) {
    reviews.dismiss(id);
  }
}
