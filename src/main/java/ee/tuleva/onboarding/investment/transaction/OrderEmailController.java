package ee.tuleva.onboarding.investment.transaction;

import ee.tuleva.onboarding.admin.StatedOperator;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ContentDisposition;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@RestController
@RequestMapping("/admin/order-emails")
@RequiredArgsConstructor
@Profile("!staging")
@NullMarked
public class OrderEmailController {

  private final SentOrderEmails sentOrderEmails;
  private final AdminTokenAuthenticator authenticator;

  public record DeskConfirmationRequest(@Nullable DeskConfirmation deskConfirmation) {}

  public record MarkSentRequest(@NotBlank @Size(max = 2000) String note) {}

  @PostMapping("/{id}/send-again")
  public OrderEmailResponse sendAgain(
      @RequestAttribute(name = StatedOperator.ATTRIBUTE, required = false)
          @Nullable StatedOperator statedOperator,
      @RequestHeader(name = "X-Admin-Token", required = false) @Nullable String token,
      @PathVariable long id,
      @Valid @RequestBody DeskConfirmationRequest request) {
    var actor = authenticator.resolveOperator(statedOperator, token);
    log.info("Admin asked to send an order email again: id={}, actor={}", id, actor.loggedAs());
    return sentOrderEmails.sendAgain(id, request.deskConfirmation(), actor);
  }

  @PostMapping("/{id}/mark-sent")
  public OrderEmailResponse markSent(
      @RequestAttribute(name = StatedOperator.ATTRIBUTE, required = false)
          @Nullable StatedOperator statedOperator,
      @RequestHeader(name = "X-Admin-Token", required = false) @Nullable String token,
      @PathVariable long id,
      @Valid @RequestBody MarkSentRequest request) {
    var actor = authenticator.resolveOperator(statedOperator, token);
    log.info("Admin marked an order email sent by hand: id={}, actor={}", id, actor.loggedAs());
    return sentOrderEmails.markSentByHand(id, request.note().strip(), actor);
  }

  @PostMapping("/{id}/files-to-sender")
  public FilesToSenderResponse filesToSender(
      @RequestAttribute(name = StatedOperator.ATTRIBUTE, required = false)
          @Nullable StatedOperator statedOperator,
      @RequestHeader(name = "X-Admin-Token", required = false) @Nullable String token,
      @PathVariable long id,
      @Valid @RequestBody DeskConfirmationRequest request) {
    var actor = authenticator.resolveOperator(statedOperator, token);
    log.info(
        "Admin asked for an order email's confirmed files: id={}, actor={}", id, actor.loggedAs());
    return sentOrderEmails.sendFilesToTheSender(id, request.deskConfirmation(), actor);
  }

  @GetMapping("/{id}/uuid-file")
  public ResponseEntity<byte[]> uuidFile(
      @RequestAttribute(name = StatedOperator.ATTRIBUTE, required = false)
          @Nullable StatedOperator statedOperator,
      @RequestHeader(name = "X-Admin-Token", required = false) @Nullable String token,
      @PathVariable long id) {
    var actor = authenticator.resolveOperator(statedOperator, token);
    log.info("Admin downloaded an order email's UUID file: id={}, actor={}", id, actor.loggedAs());
    OrderEmailFile file = sentOrderEmails.uuidFile(id, actor);
    return ResponseEntity.ok()
        .contentType(MediaType.parseMediaType(file.mimeType()))
        .headers(
            headers ->
                headers.setContentDisposition(
                    ContentDisposition.attachment().filename(file.fileName()).build()))
        .body(file.content());
  }
}
