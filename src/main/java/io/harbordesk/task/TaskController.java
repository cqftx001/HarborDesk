package io.harbordesk.task;

import io.harbordesk.auth.service.AccountDirectory;
import io.harbordesk.common.security.AuthenticatedAccount;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class TaskController {

  private final TaskRepository tasks;
  private final AccountDirectory accounts;

  public TaskController(TaskRepository tasks, AccountDirectory accounts) {
    this.tasks = tasks;
    this.accounts = accounts;
  }

  @GetMapping("/tasks")
  public List<TaskView> myTasks(@AuthenticationPrincipal AuthenticatedAccount user) {
    return tasks.findOpenByOwner(accounts.usernameOf(user.accountId()));
  }

  /** Manager only; see SecurityConfiguration. */
  @GetMapping("/reports/today")
  public List<OwnerBacklog> teamBacklog() {
    return tasks.backlogByOwner();
  }
}
