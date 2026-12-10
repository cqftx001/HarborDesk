package io.harbordesk.reply;

import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ReplyController {

  private final ReplyService replyService;

  public ReplyController(ReplyService replyService) {
    this.replyService = replyService;
  }

  @PostMapping("/api/notices/{noticeId}/replies")
  public Map<String, List<ReplyDecision>> importReply(
    @PathVariable String noticeId,
    @RequestBody IncomingReply reply
  ) {
    return Map.of("decisions", replyService.apply(noticeId, reply));
  }
}
