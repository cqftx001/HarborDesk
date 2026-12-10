package io.harbordesk.shipment;

import io.harbordesk.auth.service.AccountDirectory;
import io.harbordesk.common.security.AuthenticatedAccount;
import java.time.LocalDate;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/shipments")
public class ShipmentController {

  public record UpdateEtaRequest(LocalDate eta, int revision) {}

  public record HandoffRequest(String owner, String note) {}

  private final ShipmentService shipmentService;
  private final AccountDirectory accounts;

  public ShipmentController(ShipmentService shipmentService, AccountDirectory accounts) {
    this.shipmentService = shipmentService;
    this.accounts = accounts;
  }

  @GetMapping
  public List<ShipmentSummary> search(
    @RequestParam(defaultValue = "") String q,
    @RequestParam(defaultValue = "0") int page,
    @RequestParam(defaultValue = "20") int size
  ) {
    return shipmentService.search(q, page, size);
  }

  @GetMapping("/{id}")
  public ShipmentDetail detail(@PathVariable String id) {
    return shipmentService.detail(id);
  }

  @PutMapping("/{id}/eta")
  public void updateEta(@PathVariable String id, @RequestBody UpdateEtaRequest request) {
    shipmentService.updateEta(id, request.eta(), request.revision());
  }

  @PostMapping("/{id}/handoff")
  public void handoff(
    @PathVariable String id,
    @RequestBody HandoffRequest request,
    @AuthenticationPrincipal AuthenticatedAccount user
  ) {
    shipmentService.handoff(
      id,
      request.owner(),
      request.note(),
      accounts.usernameOf(user.accountId())
    );
  }
}
