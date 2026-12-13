package io.harbordesk.importing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.harbordesk.shipment.LookupState;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

/** What the program allows, whatever the model answers. */
class PortLookupTest {

  final ChatModel model = mock(ChatModel.class);
  final BrowserTools browser = mock(BrowserTools.class);
  final CargoSheet sheet = mock(CargoSheet.class);
  final PortLookup ports = new PortLookup(model, browser, sheet, true, "http://x/{terminal}.html");
  final SheetRow row = new SheetRow("S1", "DEMO0000001", "Acme", "a@example.invalid", "W182", null);

  @BeforeEach
  void page() {
    when(browser.open("http://x/w182.html")).thenReturn("a form");
    when(browser.formTools()).thenReturn(List.of());
  }

  @Test
  void writesOnlyTheContainerBeingLookedUp() {
    when(model.call(any(Prompt.class)))
      .thenReturn(fill("DEMO0000002", "2027-01-09")) // another row of the sheet
      .thenReturn(fill("DEMO0000001", "09/01/2027")) // not a date we accept
      .thenReturn(fill("DEMO 0000001", "2027-01-05"));
    var result = ports.lookup(row);
    assertThat(result).isEqualTo(new TrackingResult(LookupState.FOUND, LocalDate.of(2027, 1, 5)));
    verify(sheet, times(1)).write(anyString(), any(), any());
    verify(sheet).write("S1", LocalDate.of(2027, 1, 5), null);
  }

  @Test
  void anAnswerWithoutADateWritesNothing() {
    when(model.call(any(Prompt.class))).thenReturn(say("NOT_FOUND")).thenReturn(say("NO_ETA"));
    assertThat(ports.lookup(row).state()).isEqualTo(LookupState.NOT_FOUND);
    assertThat(ports.lookup(row).state()).isEqualTo(LookupState.NO_ETA);
    verify(sheet, never()).write(any(), any(), any());
  }

  @Test
  void aModelThatNeverFinishesIsStopped() {
    when(model.call(any(Prompt.class))).thenReturn(fill("OTHER", "2027-01-05"));
    assertThat(ports.lookup(row).state()).isEqualTo(LookupState.UNAVAILABLE);
    verify(model, times(8)).call(any(Prompt.class));
    verify(browser).close(); // the next lookup starts with a clean browser
  }

  @Test
  void aFailedSheetWriteIsNotReportedAsFound() {
    org.mockito.Mockito.doThrow(new IllegalStateException("quota")).when(sheet).write(any(), any(), any());
    when(model.call(any(Prompt.class)))
      .thenReturn(fill("DEMO0000001", "2027-01-05"))
      .thenReturn(say("could not save"));
    assertThat(ports.lookup(row).state()).isEqualTo(LookupState.UNAVAILABLE);
  }

  private static ChatResponse fill(String container, String date) {
    var call = new AssistantMessage.ToolCall(
      "1", "function", "fill_eta", "{\"container\":\"%s\",\"date\":\"%s\"}".formatted(container, date));
    return new ChatResponse(
      List.of(new Generation(AssistantMessage.builder().content("").toolCalls(List.of(call)).build())));
  }

  private static ChatResponse say(String text) {
    return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
  }
}
