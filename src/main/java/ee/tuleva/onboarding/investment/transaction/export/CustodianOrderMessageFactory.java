package ee.tuleva.onboarding.investment.transaction.export;

import static com.microtripit.mandrillapp.lutung.view.MandrillMessage.Recipient.Type.CC;
import static com.microtripit.mandrillapp.lutung.view.MandrillMessage.Recipient.Type.TO;
import static ee.tuleva.onboarding.notification.email.EmailDeliveryFailedEvent.TRADE_ORDER_TAG;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.joining;
import static java.util.stream.Collectors.toCollection;

import com.microtripit.mandrillapp.lutung.view.MandrillMessage;
import com.microtripit.mandrillapp.lutung.view.MandrillMessage.MessageContent;
import com.microtripit.mandrillapp.lutung.view.MandrillMessage.Recipient;
import ee.tuleva.onboarding.investment.transaction.OrderSender;
import ee.tuleva.onboarding.investment.transaction.OrderType;
import ee.tuleva.onboarding.investment.transaction.TransactionBatchRefusedException;
import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import ee.tuleva.onboarding.investment.transaction.export.CustodianOrderEmailProperties.Venue;
import ee.tuleva.onboarding.investment.transaction.export.OrderEmailDraft.Problem;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Base64;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class CustodianOrderMessageFactory {

  private static final DateTimeFormatter EMAIL_DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
  private static final String DATE_PLACEHOLDER = "{date}";
  private static final String TYPE_PLACEHOLDER = "{type}";
  private static final String FORWARD_UNCHANGED = "To forward unchanged: ";
  private static final String FILES_TO_SENDER_TAG = "order-files-to-sender";
  private static final Set<Problem> SUBJECT_LEFT_OUT_FOR =
      EnumSet.of(Problem.NO_SUBJECT, Problem.NOT_ONE_ORDER_TYPE);
  private static final Set<Problem> TEXT_LEFT_OUT_FOR =
      EnumSet.of(Problem.NO_TEXT, Problem.NOT_ONE_ORDER_TYPE);

  private final CustodianOrderEmailProperties properties;

  MandrillMessage create(OrderDay day, OrderEmail email) {
    DraftDay draftDay = DraftDay.of(day);
    var message = new MandrillMessage();
    message.setFromEmail(day.sender().email());
    message.setFromName(day.sender().name());
    message.setSubject(subject(draftDay, email));
    message.setText(textBeforeTheSignature(day, draftDay, email) + signature(day.sender()));
    message.setPreserveRecipients(true);
    message.setTrackOpens(false);
    message.setTrackClicks(false);
    message.setTags(List.of(TRADE_ORDER_TAG, email.tag()));
    message.setTo(recipients(properties.venueOf(email), day.sender()));
    message.setAttachments(List.of(attachment(draftDay, email)));
    return message;
  }

  MandrillMessage createFilesForTheSender(OrderDay day, OrderEmail email) {
    MandrillMessage toForward = create(day, email);
    var message = new MandrillMessage();
    message.setFromEmail(day.sender().email());
    message.setFromName(day.sender().name());
    message.setSubject(FORWARD_UNCHANGED + toForward.getSubject());
    message.setText(forwardingText(email, toForward));
    message.setPreserveRecipients(true);
    message.setTrackOpens(false);
    message.setTrackClicks(false);
    message.setTags(List.of(FILES_TO_SENDER_TAG));
    message.setTo(List.of(recipient(day.sender().email(), TO)));
    message.setAttachments(toForward.getAttachments());
    return message;
  }

  private static String forwardingText(OrderEmail email, MandrillMessage toForward) {
    return """
        Forward this email's attachment unchanged, with funds@ in copy, then mark the %s\
        email sent by hand on the page.

        To: %s
        Cc: %s
        Subject: %s

        %s"""
        .formatted(
            OrderEmailSlackText.prefix(email),
            addresses(toForward, TO),
            addresses(toForward, CC),
            toForward.getSubject(),
            toForward.getText());
  }

  private static String addresses(MandrillMessage message, Recipient.Type type) {
    return message.getTo().stream()
        .filter(recipient -> recipient.getType() == type)
        .map(Recipient::getEmail)
        .collect(joining(", "));
  }

  OrderEmailDraft draft(DraftDay day, OrderEmail email) {
    Venue venue = properties.venueOf(email);
    List<Problem> problems =
        Arrays.stream(Problem.values()).filter(problem -> has(problem, day, email)).toList();
    return new OrderEmailDraft(
        email,
        addressees(venue),
        copies(venue),
        leavesOut(problems, SUBJECT_LEFT_OUT_FOR) ? null : subject(day, email),
        email.file().fileName(day.stamp()),
        leavesOut(problems, TEXT_LEFT_OUT_FOR) ? null : textBeforeTheSignature(day, email),
        problems);
  }

  private boolean has(Problem problem, DraftDay day, OrderEmail email) {
    return switch (problem) {
      case NO_RECIPIENTS -> properties.venueOf(email).to().isEmpty();
      case NO_SUBJECT -> email.takesItsTextFromConfiguration() && properties.lacksSubject(email);
      case NO_TEXT -> email.takesItsTextFromConfiguration() && properties.lacksText(email);
      case NOT_ONE_ORDER_TYPE -> email.namesOneOrderType() && orderTypesOf(day, email).size() != 1;
    };
  }

  private static boolean leavesOut(List<Problem> problems, Set<Problem> leftOutFor) {
    return problems.stream().anyMatch(leftOutFor::contains);
  }

  static void requireOneOrderType(OrderDay day, OrderEmail email) {
    orderTypeOf(DraftDay.of(day), email);
  }

  private static Set<OrderType> orderTypesOf(DraftDay day, OrderEmail email) {
    return day.orders().stream()
        .filter(email::carries)
        .map(TransactionOrder::getOrderType)
        .collect(toCollection(() -> EnumSet.noneOf(OrderType.class)));
  }

  private static OrderType orderTypeOf(DraftDay day, OrderEmail email) {
    Set<OrderType> orderTypes = orderTypesOf(day, email);
    if (orderTypes.size() != 1) {
      throw new TransactionBatchRefusedException(
          "The email gives one order type for all its orders, set every order of it to the same"
              + " type: email="
              + email
              + ", orderTypes="
              + orderTypes);
    }
    return orderTypes.iterator().next();
  }

  private String subject(DraftDay day, OrderEmail email) {
    String date = EMAIL_DATE.format(day.tradeDate());
    return switch (email) {
      case FT -> "Tuleva ETF orders " + date + " – " + orderTypeOf(day, email).name();
      case UUID -> "Tehingukorralduste UUID " + date;
      case SEB_ETF, SEB_FUND -> filledIn(properties.subjectOf(email), day, email, date);
    };
  }

  private String textBeforeTheSignature(OrderDay day, DraftDay draftDay, OrderEmail email) {
    String written = day.dayPackage().emailTexts().get(email);
    return written == null ? textBeforeTheSignature(draftDay, email) : written;
  }

  private String textBeforeTheSignature(DraftDay day, OrderEmail email) {
    String date = EMAIL_DATE.format(day.tradeDate());
    return switch (email) {
      case FT -> ftText(day, date) + "\n";
      case UUID -> "Tere,\n\nLisatud tänaste tehingukorralduste fail (" + date + ").\n\n";
      case SEB_ETF, SEB_FUND ->
          "Hi!\n\n" + filledIn(properties.textOf(email), day, email, date) + "\n\nBest regards,\n";
    };
  }

  private static String signature(OrderSender sender) {
    return sender.name() + "\nTuleva";
  }

  private static String filledIn(String configured, DraftDay day, OrderEmail email, String date) {
    String withDate = configured.replace(DATE_PLACEHOLDER, date);
    return email.namesOneOrderType()
        ? withDate.replace(TYPE_PLACEHOLDER, orderTypeOf(day, email).name())
        : withDate;
  }

  private static String ftText(DraftDay day, String date) {
    return """
        Hello,

        Please find attached our ETF orders for %s: %s.

        Order type: %s for all orders.
        Approximate total: EUR %s.

        Please confirm receipt by replying to all.

        Kind regards,"""
        .formatted(
            date,
            ExportFile.FT_ETF.fileName(day.stamp()),
            wordingOf(orderTypeOf(day, OrderEmail.FT)),
            String.format(Locale.ENGLISH, "%,.2f", BrokerOrders.ftApproximateTotal(day.orders())));
  }

  private static String wordingOf(OrderType orderType) {
    return switch (orderType) {
      case MOC -> "Market on Close (MOC)";
      case NAV -> "NAV";
      case RISK -> "RISK";
    };
  }

  private List<Recipient> recipients(Venue venue, OrderSender sender) {
    return Stream.concat(
            addressees(venue).stream().map(address -> recipient(address, TO)),
            copies(venue, sender).stream().map(address -> recipient(address, CC)))
        .toList();
  }

  private static List<String> addressees(Venue venue) {
    return venue.to().stream().distinct().toList();
  }

  private List<String> copies(Venue venue) {
    return notAddressedTo(venue, Stream.of(properties.cc(), venue.cc()).flatMap(List::stream));
  }

  private List<String> copies(Venue venue, OrderSender sender) {
    return notAddressedTo(venue, Stream.concat(copies(venue).stream(), Stream.of(sender.email())));
  }

  private static List<String> notAddressedTo(Venue venue, Stream<String> addresses) {
    return addresses.filter(address -> !venue.to().contains(address)).distinct().toList();
  }

  private static Recipient recipient(String address, Recipient.Type type) {
    var recipient = new Recipient();
    recipient.setEmail(address);
    recipient.setType(type);
    return recipient;
  }

  private static MessageContent attachment(DraftDay day, OrderEmail email) {
    ExportFile file = email.file();
    var attachment = new MessageContent();
    attachment.setName(file.fileName(day.stamp()));
    attachment.setType(file.mimeType());
    attachment.setContent(
        Base64.getEncoder()
            .encodeToString(
                requireNonNull(
                    day.brokerFiles().get(file), "No file for the order email: email=" + email)));
    return attachment;
  }
}
