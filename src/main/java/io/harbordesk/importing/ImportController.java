package io.harbordesk.importing;

import io.harbordesk.auth.service.AccountDirectory;
import io.harbordesk.common.security.AuthenticatedAccount;
import java.util.List;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class ImportController {

  public record SubmitBatchRequest(String requestId, List<SheetRow> rows) {}

  private final ImportBatchService importService;
  private final CargoSheet sheet;
  private final SheetSync sheetSync;
  private final AccountDirectory accounts;

  public ImportController(
    ImportBatchService importService,
    CargoSheet sheet,
    SheetSync sheetSync,
    AccountDirectory accounts
  ) {
    this.importService = importService;
    this.sheet = sheet;
    this.sheetSync = sheetSync;
    this.accounts = accounts;
  }

  @GetMapping("/sheet/preview")
  public List<SheetLine> preview() {
    return sheet.read();
  }

  @PostMapping("/sheet/sync")
  public void syncNow() {
    sheetSync.sync();
  }

  @PostMapping("/batches")
  public Map<String, String> submit(
    @RequestBody SubmitBatchRequest request,
    @AuthenticationPrincipal AuthenticatedAccount user
  ) throws Exception {
    String operator = accounts.usernameOf(user.accountId());
    return Map.of("id", importService.submit(request.requestId(), request.rows(), operator));
  }

  @GetMapping("/batches/{id}")
  public List<ImportLine> progress(@PathVariable String id) {
    return importService.progress(id);
  }
}
